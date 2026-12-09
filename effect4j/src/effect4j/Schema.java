package effect4j;

import effect4j.schema.Check;
import effect4j.schema.Issue;
import effect4j.schema.Natives;
import effect4j.schema.Node;
import effect4j.schema.ParseOptions;
import effect4j.schema.Rec;
import effect4j.schema.SchemaError;
import effect4j.schema.TaggedErr;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/*
 * Schema -- port of Effect (v4 beta) `Schema` on plain Java values / Jackson JsonNode.
 *
 * NAMING RULE: upstream `Schema.X` (a value) -> `Schema.x()`; upstream function `Schema.F(...)` -> `Schema.f(...)`
 * (first letter lower-cased, camelCase kept). Java reserved words are the only exceptions:
 *   Boolean -> bool(), Null -> nul(), Int -> integer(), Class -> clazz(), Array -> array() (fine), Record -> record().
 * Instance methods are used where upstream uses `.method(...)`; where upstream has BOTH a pipeable function and a
 * method of the same name, the pipeable form keeps the upstream name and the method is renamed:
 *   Schema.brand("X")  (pipe)  /  .branded("X")      Schema.decodeTo(to, dec, enc) (pipe)  /  .transform(to, dec, enc)
 *   .annotate(map)     (method) /  Schema.annotated(map) (pipe)     .check(c...) / Schema.checked(c...) (pipe)
 *   .toTaggedUnion(key) (pipe) / .asTaggedUnion(key); withDecodingDefault is method-only.
 *   .pipe(f, g, ...) accepts up to 4 functions.
 *
 * DECODED VALUES: string->String, number->Number (Long for JSON ints, Double otherwise), boolean->Boolean,
 *   null->null, Struct/Record/Class/StructWithRest -> Rec (immutable ordered Map with typed getters, `rec.as(Foo::new)`),
 *   Array/Tuple -> immutable List, Union -> whatever the matching member yields, TaggedError -> TaggedErr (RuntimeException+Tagged).
 *   Inputs may be Jackson JsonNode, Map, List, Rec, Java records (Schema.Codec / records are reflected on encode).
 *   Optional keys: absent key = undefined; for encoding Optional/Option values are unwrapped (empty = absent).
 *   `.as(fn)` maps the decoded value (e.g. Rec -> record); encode accepts the mapped type if it is a Map, Schema.Codec or record.
 *
 * API
 *   primitives   string() number() finite() integer() uint() bool() nul() unknown() any() never() json() jsonObject()
 *                nonEmptyString() trim() defect() jsonObject()
 *   constructors literal(v) literals(v...|List) tag("x") struct(Map | k,s,k,s...) fields(k,s,...) taggedStruct(tag, fields)
 *                structWithRest(struct, List<record>) record(key, value) array(s) nonEmptyArray(s) tuple(s...) union(s...)
 *                nullOr(s) suspend(supplier) declare(guard, expected) clazz(id, fields) taggedError(tag, fields[, msgFn])
 *                optionalKey(s) optional(s) (absent allowed) withDecodingDefault(supplier) [method too] fromJsonString(s)
 *   checks       isPattern isMinLength isMaxLength isLengthBetween isNonEmpty isStartingWith isEndingWith isIncludes isGreaterThan
 *                isGreaterThanOrEqualTo isLessThan isLessThanOrEqualTo isBetween isInt isFinite isUniqueItems makeFilter(fn, ann)
 *   methods      annotate(map|k,v) annotations() annotation(k) identifier() description() check(...) refine(pred, ann) branded(n)
 *                as(fn) transform(to, dec, enc) pipe(...) make(map)/of(k,v,...) fields() pick() omit() extend() members() literals()
 *                element() tag() cases() guard(tag) isAnyOf(tags) match(v, handlers) asTaggedUnion(key) withConstructorDefault(s)
 *   pipeables    brand toTaggedUnion(key) annotated checked decodeTo(to[,dec,enc]) catchDecoding(fn) mutable() toCodecJson()
 *   views        toType(s) toEncoded(s) isSchema(o)
 *   decode       decodeUnknownSync decodeUnknownOption decodeUnknownEffect decodeUnknownExit decodeUnknownResult(=Exit)
 *                decodeSync/decodeOption/decodeEffect/decodeExit (aliases). Each: f(schema, input[, ParseOptions]) or curried f(schema).
 *   encode       encodeSync encodeOption encodeEffect encodeExit encodeUnknown* (aliases); encodeJson(schema,v)->JsonNode
 *   guards       is(schema)->Predicate, is(schema, v)
 *   errors       SchemaError (issue(), message "Expected string, got 1\n  at [\"a\"]"), Issue tree, _tag "SchemaError"
 *
 * KNOWN GAPS: SchemaGetter/getters (use plain functions), JsonSchema/StandardSchema generation, TemplateLiteral,
 *   DateTime/Duration schemas, UndefinedOr (undefined has no Java value), Schema.make, annotateKey, withDecodingDefaultKey (= withDecodingDefault).
 */
public interface Schema<A> {

    /** Records implement this (default reflects components) so encode can turn them back into Recs. */
    interface Codec {
        default Rec toRec() {
            return new Rec(this instanceof Record r ? Natives.recordMap(r) : Map.of());
        }
    }

    // ================================================================ instance API

    Schema<A> annotate(Map<String, Object> annotations);

    default Schema<A> annotate(String key, Object value) {
        return annotate(Map.of(key, value));
    }

    Map<String, Object> annotations();

    default Optional<Object> annotation(String key) {
        return Optional.ofNullable(annotations().get(key));
    }

    default Optional<String> identifier() {
        return annotation("identifier").map(Object::toString);
    }

    default Optional<String> description() {
        return annotation("description").map(Object::toString);
    }

    Schema<A> check(Check... checks);

    Schema<A> refine(Predicate<A> predicate, Map<String, Object> annotations);

    Schema<A> branded(String brand);

    List<Object> brands();

    <B> Schema<B> as(Function<A, B> fn);

    <B, I> Schema<B> transform(Schema<B> to, Function<A, I> decode, Function<I, A> encode);

    Schema<A> optionalKey();

    boolean isOptionalKey();

    Schema<A> withDecodingDefault(Supplier<Object> encodedDefault);

    Schema<A> withConstructorDefault(Supplier<Object> value);

    Map<String, Schema<?>> fields();

    Schema<Rec> pick(String... keys);

    Schema<Rec> omit(String... keys);

    Schema<Rec> extend(Map<String, Schema<?>> more);

    List<Schema<?>> members();

    List<Object> literals();

    Schema<?> element();

    /** The `_tag` of a taggedError schema. */
    Optional<String> tag();

    Optional<Object> constructorDefault();

    /** Validating constructor (fills constructor defaults such as {@code tag("x")}); throws SchemaError. */
    A make(Map<String, ?> input);

    default A of(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return make(m);
    }

    Schema<A> asTaggedUnion(String key);

    Map<Object, Schema<?>> cases();

    Predicate<Object> guard(Object tag);

    Predicate<Object> isAnyOf(Collection<?> tags);

    <R> R match(Object value, Map<?, Function<Object, R>> handlers);

    /** Human description used in error messages, e.g. {@code string} or {@code "a" | "b"}. */
    String expected();

    default <B> B pipe(Function<? super Schema<A>, B> f) {
        return f.apply(this);
    }

    default <B, C> C pipe(Function<? super Schema<A>, B> f, Function<? super B, C> g) {
        return g.apply(f.apply(this));
    }

    default <B, C, D> D pipe(Function<? super Schema<A>, B> f, Function<? super B, C> g, Function<? super C, D> h) {
        return h.apply(g.apply(f.apply(this)));
    }

    default <B, C, D, E> E pipe(Function<? super Schema<A>, B> f, Function<? super B, C> g, Function<? super C, D> h, Function<? super D, E> i) {
        return i.apply(h.apply(g.apply(f.apply(this))));
    }

    // ================================================================ primitives

    static Schema<String> string() {
        return Node.string();
    }

    static Schema<Number> number() {
        return Node.number();
    }

    static Schema<Number> finite() {
        return Node.number().check(Check.isFinite());
    }

    /** Upstream {@code Schema.Int}. */
    static Schema<Number> integer() {
        return Node.number().check(Check.isInt());
    }

    static Schema<Number> uint() {
        return integer().check(Check.isGreaterThanOrEqualTo(0));
    }

    /** Upstream {@code Schema.Boolean}. */
    static Schema<Boolean> bool() {
        return Node.bool();
    }

    /** Upstream {@code Schema.Null}. */
    static Schema<Object> nul() {
        return Node.nul();
    }

    static Schema<Object> unknown() {
        return Node.unknown();
    }

    static Schema<Object> any() {
        return Node.any();
    }

    static Schema<Object> never() {
        return Node.never();
    }

    static Schema<Object> json() {
        return Node.json();
    }

    static Schema<Rec> jsonObject() {
        return Node.record(string(), json());
    }

    static Schema<String> nonEmptyString() {
        return string().check(Check.isNonEmpty());
    }

    static Schema<String> trim() {
        return string().transform(string(), String::strip, Function.identity());
    }

    static Schema<Object> defect() {
        return Node.defect();
    }

    // ================================================================ constructors

    static <A> Schema<A> literal(Object value) {
        return Node.literal(value);
    }

    static Schema<Object> literals(Object... values) {
        return Node.literals(List.of(values));
    }

    static Schema<Object> literals(List<?> values) {
        return Node.literals(values);
    }

    /** `Schema.tag("x")`: literal with a constructor default. */
    static <A> Schema<A> tag(String tag) {
        return Node.tag(tag);
    }

    /** Ordered field map builder: fields("a", string(), "b", number()). */
    static Map<String, Schema<?>> fields(Object... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("odd key/schema count");
        }
        Map<String, Schema<?>> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], (Schema<?>) kv[i + 1]);
        }
        return m;
    }

    /** Spread helper: fieldsOf(Foo.fields(), "extra", string()). */
    static Map<String, Schema<?>> fieldsOf(Map<String, Schema<?>> base, Object... kv) {
        Map<String, Schema<?>> m = new LinkedHashMap<>(base);
        m.putAll(fields(kv));
        return m;
    }

    static Schema<Rec> struct(Map<String, Schema<?>> fields) {
        return Node.struct(fields);
    }

    static Schema<Rec> struct(Object... kv) {
        return Node.struct(fields(kv));
    }

    static Schema<Rec> taggedStruct(String tag, Map<String, Schema<?>> fields) {
        Map<String, Schema<?>> all = new LinkedHashMap<>();
        all.put("_tag", tag(tag));
        all.putAll(fields);
        return Node.struct(all);
    }

    static Schema<Rec> structWithRest(Schema<Rec> struct, List<Schema<?>> records) {
        return Node.structWithRest(struct, records);
    }

    static Schema<Rec> record(Schema<?> key, Schema<?> value) {
        return Node.record(key, value);
    }

    static <A> Schema<List<A>> array(Schema<A> element) {
        return Node.array(element);
    }

    static <A> Schema<List<A>> nonEmptyArray(Schema<A> element) {
        return Node.array(element).check(Check.isNonEmpty());
    }

    static Schema<List<Object>> tuple(Schema<?>... elements) {
        return Node.tuple(List.of(elements));
    }

    @SafeVarargs
    static <A> Schema<A> union(Schema<? extends A>... members) {
        return union(List.of(members));
    }

    @SuppressWarnings("unchecked")
    static <A> Schema<A> union(List<? extends Schema<? extends A>> members) {
        return (Schema<A>) Node.union((List<Schema<?>>) (List<?>) members);
    }

    static <A> Schema<A> nullOr(Schema<A> s) {
        return union(s, Node.<A>nul().as(x -> (A) null));
    }

    static <A> Schema<A> suspend(Supplier<Schema<A>> thunk) {
        return Node.suspend(thunk);
    }

    static <A> Schema<A> declare(Predicate<Object> guard, String expected) {
        return Node.declare(guard, expected);
    }

    static <A> Schema<A> optionalKey(Schema<A> s) {
        return s.optionalKey();
    }

    /** Upstream `optional` also admits undefined; Java has no undefined, so this is optionalKey. */
    static <A> Schema<A> optional(Schema<A> s) {
        return s.optionalKey();
    }

    static <A> Schema<A> mutable(Schema<A> s) {
        return s;
    }

    /** Upstream {@code Schema.fromJsonString(schema)}: String (JSON text) <-> value. Type is the inner schema's. */
    @SuppressWarnings("unchecked")
    static <A> Schema<A> fromJsonString(Schema<A> inner) {
        return (Schema<A>) (Schema<?>) Node.fromJsonString(inner);
    }

    /** Upstream {@code Schema.Class<Self>(id)(fields, annotations?)}: struct with identifier annotation. */
    static Schema<Rec> clazz(String identifier, Map<String, Schema<?>> fields) {
        return Node.struct(fields).annotate(Map.of("identifier", identifier));
    }

    /** Upstream {@code Schema.TaggedError<Self>()(tag, fields)}. */
    static Schema<TaggedErr> taggedError(String tag, Map<String, Schema<?>> fields) {
        return Node.taggedError(tag, fields, null);
    }

    /** With a message override hook (upstream: overriding `get message()`). */
    static Schema<TaggedErr> taggedError(String tag, Map<String, Schema<?>> fields, Function<Rec, String> message) {
        return Node.taggedError(tag, fields, message);
    }

    static boolean isSchema(Object o) {
        return o instanceof Schema<?>;
    }

    // ================================================================ checks (use with .check / checked)

    static Check isPattern(Pattern p) {
        return Check.isPattern(p);
    }

    static Check isPattern(String regex) {
        return Check.isPattern(Pattern.compile(regex));
    }

    static Check isMinLength(int n) {
        return Check.isMinLength(n);
    }

    static Check isMaxLength(int n) {
        return Check.isMaxLength(n);
    }

    static Check isLengthBetween(int a, int b) {
        return Check.isLengthBetween(a, b);
    }

    static Check isNonEmpty() {
        return Check.isNonEmpty();
    }

    static Check isStartingWith(String s) {
        return Check.isStartingWith(s);
    }

    static Check isEndingWith(String s) {
        return Check.isEndingWith(s);
    }

    static Check isIncludes(String s) {
        return Check.isIncludes(s);
    }

    static Check isGreaterThan(Number n) {
        return Check.isGreaterThan(n);
    }

    static Check isGreaterThanOrEqualTo(Number n) {
        return Check.isGreaterThanOrEqualTo(n);
    }

    static Check isLessThan(Number n) {
        return Check.isLessThan(n);
    }

    static Check isLessThanOrEqualTo(Number n) {
        return Check.isLessThanOrEqualTo(n);
    }

    static Check isBetween(Number min, Number max) {
        return Check.isBetween(min, max);
    }

    static Check isInt() {
        return Check.isInt();
    }

    static Check isFinite() {
        return Check.isFinite();
    }

    static Check isUniqueItems() {
        return Check.isUniqueItems();
    }

    static Check makeFilter(Function<Object, Object> fn, Map<String, Object> annotations) {
        return Check.makeFilter(fn, annotations);
    }

    static Check makeFilter(Function<Object, Object> fn) {
        return Check.makeFilter(fn, Map.of());
    }

    // ================================================================ pipeables

    static <A> UnaryOperator<Schema<A>> brand(String name) {
        return s -> s.branded(name);
    }

    static <A> UnaryOperator<Schema<A>> annotated(Map<String, Object> annotations) {
        return s -> s.annotate(annotations);
    }

    static <A> UnaryOperator<Schema<A>> checked(Check... checks) {
        return s -> s.check(checks);
    }

    /** Pipeable: {@code from.pipe(Schema.decodeTo(to, dec, enc))}. */
    static <A, B, I> Function<Schema<A>, Schema<B>> decodeTo(Schema<B> to, Function<A, I> decode, Function<I, A> encode) {
        return from -> from.transform(to, decode, encode);
    }

    /** Pass-through decodeTo: output of `from` is fed to `to`. */
    static <A, B> Function<Schema<A>, Schema<B>> decodeTo(Schema<B> to) {
        return from -> from.transform(to, x -> x, x -> x);
    }

    static <A> UnaryOperator<Schema<A>> toTaggedUnion(String key) {
        return s -> s.asTaggedUnion(key);
    }

    static <A> UnaryOperator<Schema<A>> catchDecoding(Function<Issue, Option<A>> fn) {
        return s -> Node.of(s).withCatch(fn);
    }

    static <A> Schema<A> toCodecJson(Schema<A> s) {
        return s;
    }

    static <A> Schema<A> toType(Schema<A> s) {
        return Node.of(s).toType();
    }

    static Schema<Object> toEncoded(Schema<?> s) {
        return Node.of(s).toEncoded();
    }

    // ================================================================ run: decode

    private static <A> Node.Res runDecode(Schema<A> s, Object in, ParseOptions o) {
        return Node.of(s).parse(in, o);
    }

    @SuppressWarnings("unchecked")
    private static <A> A ok(Node.Res r) {
        if (!r.ok()) {
            throw new SchemaError(r.issue());
        }
        return (A) r.value();
    }

    static <A> A decodeUnknownSync(Schema<A> s, Object in) {
        return ok(runDecode(s, in, ParseOptions.DEFAULT));
    }

    static <A> A decodeUnknownSync(Schema<A> s, Object in, ParseOptions o) {
        return ok(runDecode(s, in, o));
    }

    static <A> Function<Object, A> decodeUnknownSync(Schema<A> s) {
        return in -> decodeUnknownSync(s, in);
    }

    static <A> A decodeSync(Schema<A> s, Object in) {
        return decodeUnknownSync(s, in);
    }

    static <A> Option<A> decodeUnknownOption(Schema<A> s, Object in) {
        Node.Res r = runDecode(s, in, ParseOptions.DEFAULT);
        return r.ok() ? Option.fromNullable(Schema.<A>cast(r.value())) : Option.none();
    }

    static <A> Function<Object, Option<A>> decodeUnknownOption(Schema<A> s) {
        return in -> decodeUnknownOption(s, in);
    }

    static <A> Option<A> decodeOption(Schema<A> s, Object in) {
        return decodeUnknownOption(s, in);
    }

    static <A> Exit<A, SchemaError> decodeUnknownExit(Schema<A> s, Object in, ParseOptions o) {
        Node.Res r = runDecode(s, in, o);
        return r.ok() ? Exit.succeed(Schema.<A>cast(r.value())) : Exit.fail(new SchemaError(r.issue()));
    }

    static <A> Exit<A, SchemaError> decodeUnknownExit(Schema<A> s, Object in) {
        return decodeUnknownExit(s, in, ParseOptions.DEFAULT);
    }

    static <A> Exit<A, SchemaError> decodeUnknownResult(Schema<A> s, Object in) {
        return decodeUnknownExit(s, in);
    }

    static <A> Exit<A, SchemaError> decodeExit(Schema<A> s, Object in) {
        return decodeUnknownExit(s, in);
    }

    static <A> Effect<A, SchemaError> decodeUnknownEffect(Schema<A> s, Object in) {
        return ctx -> decodeUnknownExit(s, in);
    }

    static <A> Effect<A, SchemaError> decodeUnknownEffect(Schema<A> s, Object in, ParseOptions o) {
        return ctx -> decodeUnknownExit(s, in, o);
    }

    static <A> Function<Object, Effect<A, SchemaError>> decodeUnknownEffect(Schema<A> s) {
        return in -> decodeUnknownEffect(s, in);
    }

    static <A> Effect<A, SchemaError> decodeEffect(Schema<A> s, Object in) {
        return decodeUnknownEffect(s, in);
    }

    // ================================================================ run: encode

    private static Node.Res runEncode(Schema<?> s, Object v, ParseOptions o) {
        return Node.of(s).unparse(v, o);
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }

    /** Encodes to plain Java values (Map/List/String/Number/Boolean/null). */
    static Object encodeSync(Schema<?> s, Object v) {
        return ok(runEncode(s, v, ParseOptions.DEFAULT));
    }

    static Object encodeUnknownSync(Schema<?> s, Object v) {
        return encodeSync(s, v);
    }

    static Function<Object, Object> encodeSync(Schema<?> s) {
        return v -> encodeSync(s, v);
    }

    static Option<Object> encodeOption(Schema<?> s, Object v) {
        Node.Res r = runEncode(s, v, ParseOptions.DEFAULT);
        return r.ok() ? Option.fromNullable(r.value()) : Option.none();
    }

    static Exit<Object, SchemaError> encodeExit(Schema<?> s, Object v) {
        Node.Res r = runEncode(s, v, ParseOptions.DEFAULT);
        return r.ok() ? Exit.succeed(r.value()) : Exit.fail(new SchemaError(r.issue()));
    }

    static Effect<Object, SchemaError> encodeEffect(Schema<?> s, Object v) {
        return ctx -> encodeExit(s, v);
    }

    static Effect<Object, SchemaError> encodeUnknownEffect(Schema<?> s, Object v) {
        return encodeEffect(s, v);
    }

    /** Encode then convert to a Jackson tree. */
    static com.fasterxml.jackson.databind.JsonNode encodeJson(Schema<?> s, Object v) {
        return Natives.toJson(encodeSync(s, v));
    }

    // ================================================================ is

    static Predicate<Object> is(Schema<?> s) {
        return v -> runEncode(s, v, ParseOptions.DEFAULT).ok();
    }

    static boolean is(Schema<?> s, Object v) {
        return is(s).test(v);
    }
}
