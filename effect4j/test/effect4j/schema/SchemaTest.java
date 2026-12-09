package effect4j.schema;

import static effect4j.Schema.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Option;
import effect4j.Schema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SchemaTest {

    static final ObjectMapper M = new ObjectMapper();

    static JsonNode j(String s) {
        try {
            return M.readTree(s);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ---------------------------------------------------------------- primitives

    @Test
    void stringDecodesAndRejects() {
        assertThat(decodeUnknownSync(string(), "hi")).isEqualTo("hi");
        assertThatThrownBy(() -> decodeUnknownSync(string(), 1))
                .isInstanceOf(SchemaError.class)
                .hasMessageContaining("Expected string");
    }

    @Test
    void numberAndFinite() {
        assertThat(decodeUnknownSync(number(), 1.5).doubleValue()).isEqualTo(1.5);
        assertThat(decodeUnknownSync(finite(), j("3")).intValue()).isEqualTo(3);
        assertThat(decodeUnknownOption(finite(), Double.POSITIVE_INFINITY).isSome()).isFalse();
        assertThat(decodeUnknownOption(number(), "1").isSome()).isFalse();
    }

    @Test
    void integerRejectsFractions() {
        assertThat(decodeUnknownOption(integer(), 3).isSome()).isTrue();
        assertThat(decodeUnknownOption(integer(), 3.5).isSome()).isFalse();
    }

    @Test
    void booleanAndNull() {
        assertThat(decodeUnknownSync(bool(), true)).isTrue();
        assertThat(decodeUnknownOption(bool(), "true").isSome()).isFalse();
        assertThat(Schema.<Object>is(nul(), null)).isTrue();
        assertThat(is(nul(), 0)).isFalse();
    }

    @Test
    void unknownAcceptsAnything() {
        assertThat(decodeUnknownSync(unknown(), "x")).isEqualTo("x");
        assertThat(decodeUnknownSync(any(), 5)).isEqualTo(5);
        assertThat(decodeUnknownOption(never(), "x").isSome()).isFalse();
    }

    // ---------------------------------------------------------------- literals

    @Test
    void literalMatchesExactly() {
        Schema<Object> s = literal("a");
        assertThat(decodeUnknownSync(s, "a")).isEqualTo("a");
        assertThat(decodeUnknownOption(s, "b").isSome()).isFalse();
    }

    @Test
    void literalsEnum() {
        Schema<Object> s = literals("low", "high");
        assertThat(decodeUnknownSync(s, "high")).isEqualTo("high");
        assertThatThrownBy(() -> decodeUnknownSync(s, "mid")).isInstanceOf(SchemaError.class);
        assertThat(s.literals()).containsExactly("low", "high");
    }

    // ---------------------------------------------------------------- struct

    static Schema<Rec> person() {
        return struct("name", string(), "age", integer());
    }

    @Test
    void structDecodesFromJsonNodeMapAndRec() {
        Rec r = decodeUnknownSync(person(), j("{\"name\":\"a\",\"age\":3}"));
        assertThat(r.str("name")).isEqualTo("a");
        assertThat(r.intVal("age")).isEqualTo(3);
        assertThat(decodeUnknownSync(person(), Map.of("name", "b", "age", 4)).str("name")).isEqualTo("b");
        assertThat(decodeUnknownSync(person(), Rec.of("name", "c", "age", 5)).intVal("age")).isEqualTo(5);
    }

    @Test
    void structMissingRequiredKeyFailsWithPath() {
        assertThatThrownBy(() -> decodeUnknownSync(person(), j("{\"name\":\"a\"}")))
                .isInstanceOf(SchemaError.class)
                .hasMessageContaining("age");
    }

    @Test
    void structWrongTypeReportsPath() {
        assertThatThrownBy(() -> decodeUnknownSync(person(), j("{\"name\":1,\"age\":3}")))
                .isInstanceOf(SchemaError.class)
                .hasMessageContaining("name");
    }

    @Test
    void structIgnoresExcessByDefaultAndErrorsWhenAsked() {
        JsonNode in = j("{\"name\":\"a\",\"age\":3,\"extra\":1}");
        Rec r = decodeUnknownSync(person(), in);
        assertThat(r.has("extra")).isFalse();
        assertThat(decodeUnknownSync(person(), in, ParseOptions.PRESERVE).has("extra")).isTrue();
        assertThatThrownBy(() -> decodeUnknownSync(person(), in, ParseOptions.ERROR)).isInstanceOf(SchemaError.class);
    }

    @Test
    void structNonObjectInputFails() {
        assertThat(decodeUnknownOption(person(), "x").isSome()).isFalse();
        assertThat(decodeUnknownOption(person(), j("[1]")).isSome()).isFalse();
        assertThat(decodeUnknownOption(person(), j("null")).isSome()).isFalse();
    }

    @Test
    void allErrorsCollectsEveryIssue() {
        Exit<Rec, SchemaError> ex = decodeUnknownExit(person(), j("{\"name\":1,\"age\":\"x\"}"), ParseOptions.ALL);
        assertThat(ex.isFailure()).isTrue();
        Exit<Rec, SchemaError> first = decodeUnknownExit(person(), j("{\"name\":1,\"age\":\"x\"}"));
        assertThat(first.isFailure()).isTrue();
    }

    @Test
    void nestedStructAndArray() {
        Schema<Rec> s = struct("items", array(person()));
        Rec r = decodeUnknownSync(s, j("{\"items\":[{\"name\":\"a\",\"age\":1},{\"name\":\"b\",\"age\":2}]}"));
        assertThat(r.recs("items")).hasSize(2);
        assertThat(r.recs("items").get(1).str("name")).isEqualTo("b");
        assertThatThrownBy(() -> decodeUnknownSync(s, j("{\"items\":[{\"name\":\"a\",\"age\":1},{\"name\":\"b\"}]}")))
                .isInstanceOf(SchemaError.class)
                .hasMessageContaining("1");
    }

    // ---------------------------------------------------------------- optional

    @Test
    void optionalKeyAllowsAbsenceButNotWrongType() {
        Schema<Rec> s = struct("a", string(), "b", optionalKey(number()));
        Rec r = decodeUnknownSync(s, j("{\"a\":\"x\"}"));
        assertThat(r.has("b")).isFalse();
        assertThat(decodeUnknownSync(s, j("{\"a\":\"x\",\"b\":2}")).intVal("b")).isEqualTo(2);
        assertThat(decodeUnknownOption(s, j("{\"a\":\"x\",\"b\":\"no\"}")).isSome()).isFalse();
    }

    @Test
    void optionalBehavesAsAbsentAllowed() {
        Schema<Rec> s = struct("b", optional(string()));
        assertThat(decodeUnknownSync(s, j("{}")).has("b")).isFalse();
        assertThat(decodeUnknownSync(s, j("{\"b\":\"q\"}")).str("b")).isEqualTo("q");
    }

    @Test
    void optionalKeyEncodeUnwrapsOptionAndOmitsEmpty() {
        Schema<Rec> s = struct("a", string(), "b", optionalKey(number()));
        Object out = encodeSync(s, Rec.of("a", "x", "b", Option.some(2)));
        assertThat(out).isEqualTo(Map.of("a", "x", "b", 2));
        Object out2 = encodeSync(s, Rec.of("a", "x", "b", Option.none()));
        assertThat(((Map<?, ?>) out2).containsKey("b")).isFalse();
    }

    @Test
    void withDecodingDefaultFillsMissingKey() {
        Schema<Rec> s = struct("n", optionalKey(number()).withDecodingDefault(() -> 7));
        assertThat(decodeUnknownSync(s, j("{}")).intVal("n")).isEqualTo(7);
        assertThat(decodeUnknownSync(s, j("{\"n\":1}")).intVal("n")).isEqualTo(1);
    }

    @Test
    void nullOrAcceptsNullAndInner() {
        Schema<Rec> s = struct("v", nullOr(string()));
        assertThat(decodeUnknownSync(s, j("{\"v\":null}")).get("v")).isNull();
        assertThat(decodeUnknownSync(s, j("{\"v\":\"x\"}")).str("v")).isEqualTo("x");
        assertThat(decodeUnknownOption(s, j("{\"v\":1}")).isSome()).isFalse();
        assertThat(decodeUnknownOption(s, j("{}")).isSome()).isFalse();
    }

    // ---------------------------------------------------------------- unions / tags

    static Schema<Object> shape() {
        return union(
                        taggedStruct("circle", fields("r", number())),
                        taggedStruct("rect", fields("w", number(), "h", number())));
    }

    @Test
    void taggedUnionPicksMember() {
        Object v = decodeUnknownSync(shape(), j("{\"_tag\":\"rect\",\"w\":1,\"h\":2}"));
        assertThat(((Rec) v).tag()).isEqualTo("rect");
        assertThat(((Rec) v).intVal("h")).isEqualTo(2);
    }

    @Test
    void taggedUnionRejectsUnknownTagAndBadMember() {
        assertThat(decodeUnknownOption(shape(), j("{\"_tag\":\"tri\"}")).isSome()).isFalse();
        assertThat(decodeUnknownOption(shape(), j("{\"_tag\":\"circle\"}")).isSome()).isFalse();
    }

    @Test
    void tagLiteralMustMatch() {
        Schema<Rec> s = struct("type", tag("a"), "x", string());
        assertThat(decodeUnknownSync(s, j("{\"type\":\"a\",\"x\":\"1\"}")).str("type")).isEqualTo("a");
        assertThat(decodeUnknownOption(s, j("{\"type\":\"b\",\"x\":\"1\"}")).isSome()).isFalse();
    }

    @Test
    void tagConstructorDefaultFilledByMake() {
        Schema<Rec> s = struct("type", tag("a"), "x", string());
        Rec r = s.make(Map.of("x", "q"));
        assertThat(r.str("type")).isEqualTo("a");
    }

    @Test
    void toTaggedUnionGuardsAndMatch() {
        Schema<Object> u = shape().pipe(toTaggedUnion("_tag"));
        assertThat(u.guard("circle").test(Rec.of("_tag", "circle", "r", 1))).isTrue();
        assertThat(u.guard("circle").test(Rec.of("_tag", "rect"))).isFalse();
        assertThat(u.isAnyOf(List.of("circle", "rect")).test(Rec.of("_tag", "rect"))).isTrue();
        assertThat(u.cases().keySet()).containsExactlyInAnyOrder("circle", "rect");
        String s = u.match(Rec.of("_tag", "circle", "r", 2), Map.of(
                "circle", x -> "c",
                "rect", x -> "r"));
        assertThat(s).isEqualTo("c");
    }

    @Test
    void plainUnionTriesInOrder() {
        Schema<Object> s = union(string(), number());
        assertThat(decodeUnknownSync(s, "a")).isEqualTo("a");
        assertThat(((Number) decodeUnknownSync(s, 4)).intValue()).isEqualTo(4);
        assertThat(decodeUnknownOption(s, true).isSome()).isFalse();
    }

    // ---------------------------------------------------------------- record / array / tuple

    @Test
    void recordOfStringToNumber() {
        Schema<Rec> s = record(string(), number());
        Rec r = decodeUnknownSync(s, j("{\"a\":1,\"b\":2}"));
        assertThat(r.keySet()).containsExactly("a", "b");
        assertThat(decodeUnknownOption(s, j("{\"a\":\"x\"}")).isSome()).isFalse();
    }

    @Test
    void arrayAndNonEmptyArray() {
        assertThat(decodeUnknownSync(array(string()), j("[\"a\",\"b\"]"))).containsExactly("a", "b");
        assertThat(decodeUnknownOption(array(string()), j("[\"a\",1]")).isSome()).isFalse();
        assertThat(decodeUnknownOption(nonEmptyArray(string()), j("[]")).isSome()).isFalse();
        assertThat(decodeUnknownOption(nonEmptyArray(string()), j("[\"a\"]")).isSome()).isTrue();
    }

    @Test
    void tupleChecksLengthAndTypes() {
        Schema<List<Object>> t = tuple(string(), number());
        assertThat(decodeUnknownSync(t, j("[\"a\",1]"))).hasSize(2);
        assertThat(decodeUnknownOption(t, j("[\"a\"]")).isSome()).isFalse();
        assertThat(decodeUnknownOption(t, j("[1,1]")).isSome()).isFalse();
    }

    // ---------------------------------------------------------------- checks & brand

    @Test
    void isPatternCheck() {
        Schema<String> s = string().check(isPattern("^ses_[a-z]+$"));
        assertThat(decodeUnknownSync(s, "ses_abc")).isEqualTo("ses_abc");
        assertThat(decodeUnknownOption(s, "xses_abc").isSome()).isFalse();
    }

    @Test
    void stringLengthAndAffixChecks() {
        assertThat(is(string().check(isMinLength(2)), "a")).isFalse();
        assertThat(is(string().check(isMinLength(2)), "ab")).isTrue();
        assertThat(is(string().check(isMaxLength(2)), "abc")).isFalse();
        assertThat(is(string().check(isStartingWith("pre_")), "pre_x")).isTrue();
        assertThat(is(string().check(isStartingWith("pre_")), "x")).isFalse();
        assertThat(is(nonEmptyString(), "")).isFalse();
    }

    @Test
    void numericChecks() {
        Schema<Number> pos = integer().check(isGreaterThan(0));
        assertThat(is(pos, 1)).isTrue();
        assertThat(is(pos, 0)).isFalse();
        assertThat(is(integer().check(isGreaterThanOrEqualTo(0)), 0)).isTrue();
        assertThat(is(number().check(isBetween(1, 3)), 3)).isTrue();
        assertThat(is(number().check(isBetween(1, 3)), 4)).isFalse();
        assertThat(is(uint(), -1)).isFalse();
    }

    @Test
    void checkFailureMessageNamesTheValue() {
        Schema<Number> pos = integer().check(isGreaterThan(0));
        assertThatThrownBy(() -> decodeUnknownSync(pos, -5)).isInstanceOf(SchemaError.class).hasMessageContaining("-5");
    }

    @Test
    void brandKeepsValueAndRecordsBrand() {
        Schema<String> s = string().pipe(brand("RelativePath"));
        assertThat(decodeUnknownSync(s, "a/b")).isEqualTo("a/b");
        assertThat(s.brands()).contains("RelativePath");
        assertThat(decodeUnknownOption(s, 1).isSome()).isFalse();
    }

    @Test
    void annotateIdentifierAndDescription() {
        Schema<String> s = string().annotate(Map.of("identifier", "Id", "description", "an id"));
        assertThat(s.identifier()).contains("Id");
        assertThat(s.description()).contains("an id");
        assertThat(string().identifier()).isEmpty();
    }

    // ---------------------------------------------------------------- errors

    @Test
    void taggedErrorMessageOverrideAndTag() {
        Schema<TaggedErr> s = taggedError("NotFound", fields("id", string()), r -> "no such " + r.str("id"));
        TaggedErr e = decodeUnknownSync(s, j("{\"_tag\":\"NotFound\",\"id\":\"x1\"}"));
        assertThat(e._tag()).isEqualTo("NotFound");
        assertThat(e.getMessage()).isEqualTo("no such x1");
        assertThat(e.get("id")).isEqualTo("x1");
    }

    @Test
    void taggedErrorDefaultMessageUsesMessageFieldOrTag() {
        Schema<TaggedErr> s = taggedError("Boom", fields("message", string()));
        TaggedErr e = s.make(Map.of("message", "kaboom"));
        assertThat(e.getMessage()).isEqualTo("kaboom");
        Schema<TaggedErr> t = taggedError("Plain", fields());
        assertThat(t.make(Map.of()).getMessage()).isEqualTo("Plain");
    }

    @Test
    void taggedErrorEncodesBackToTagAndFields() {
        Schema<TaggedErr> s = taggedError("NotFound", fields("id", string()));
        TaggedErr e = s.make(Map.of("id", "q"));
        Map<?, ?> out = (Map<?, ?>) encodeSync(s, e);
        assertThat(out.get("_tag")).isEqualTo("NotFound");
        assertThat(out.get("id")).isEqualTo("q");
    }

    @Test
    void decodeFailureExitAndEffect() {
        Exit<String, SchemaError> ex = decodeUnknownExit(string(), 1);
        assertThat(ex.isFailure()).isTrue();
        assertThat(Effect.runSync(decodeUnknownEffect(string(), "ok"))).isEqualTo("ok");
        assertThat(Option.isSome(decodeUnknownOption(string(), "ok"))).isTrue();
    }

    @Test
    void schemaErrorIsTagged() {
        SchemaError e = catchThrowableOfType(SchemaError.class, () -> decodeUnknownSync(string(), 1));
        assertThat(e._tag()).isEqualTo("SchemaError");
        assertThat(e.issue()).isNotNull();
    }

    // ---------------------------------------------------------------- json / encode / is

    @Test
    void fromJsonStringRoundTrip() {
        Schema<Rec> s = fromJsonString(person());
        Rec r = decodeUnknownSync(s, "{\"name\":\"a\",\"age\":3}");
        assertThat(r.str("name")).isEqualTo("a");
        Object enc = encodeSync(s, r);
        assertThat(enc).isInstanceOf(String.class);
        assertThat(j((String) enc)).isEqualTo(j("{\"name\":\"a\",\"age\":3}"));
    }

    @Test
    void fromJsonStringRejectsBadJsonAndBadShape() {
        Schema<Rec> s = fromJsonString(person());
        assertThat(decodeUnknownOption(s, "{not json").isSome()).isFalse();
        assertThat(decodeUnknownOption(s, "{\"name\":1}").isSome()).isFalse();
    }

    @Test
    void encodeStructRoundTrip() {
        Schema<Rec> s = struct("name", string(), "tags", array(string()), "n", optionalKey(integer()));
        JsonNode in = j("{\"name\":\"a\",\"tags\":[\"x\",\"y\"],\"n\":2}");
        Rec r = decodeUnknownSync(s, in);
        assertThat(encodeJson(s, r).toString()).isEqualTo(in.toString());
    }

    @Test
    void encodeRejectsInvalidValue() {
        assertThatThrownBy(() -> encodeSync(person(), Rec.of("name", 1, "age", 2))).isInstanceOf(SchemaError.class);
        assertThat(encodeOption(string(), 3).isSome()).isFalse();
    }

    @Test
    void isGuardOnDecodedValues() {
        assertThat(is(person()).test(Rec.of("name", "a", "age", 1))).isTrue();
        assertThat(is(person()).test(Rec.of("name", "a"))).isFalse();
        assertThat(is(array(string())).test(List.of("a"))).isTrue();
    }

    @Test
    void decodeToTransformsBothWays() {
        Schema<Integer> s = string().pipe(decodeTo(number().as(Number::intValue), (String x) -> (Object) Integer.parseInt(x), (Object n) -> String.valueOf(n)));
        assertThat(decodeUnknownSync(s, "42")).isEqualTo(42);
        assertThat(encodeSync(s, 42)).isEqualTo("42");
    }

    @Test
    void structPickOmitExtend() {
        Schema<Rec> s = person();
        assertThat(s.pick("name").fields().keySet()).containsExactly("name");
        assertThat(s.omit("name").fields().keySet()).containsExactly("age");
        assertThat(s.extend(fields("z", bool())).fields().keySet()).containsExactly("name", "age", "z");
    }

    @Test
    void recMapsToRecord() {
        record P(String name, int age) {}
        P p = decodeUnknownSync(person(), j("{\"name\":\"a\",\"age\":3}")).as(r -> new P(r.str("name"), r.intVal("age")));
        assertThat(p).isEqualTo(new P("a", 3));
    }
}
