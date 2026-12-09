package opencode.ai.protocols.utils;

/*
 * Adapted from partial-json by the Promplate Dev Team (MIT License).
 * Bit flags controlling which JSON types may be partially parsed.
 */
public final class PartialJsonOptions {
    private PartialJsonOptions() {}

    /** allow partial strings like {@code "hello u12 (backslash-u escape)} to be parsed as {@code "hello } */
    public static final int STR = 0b000000001;
    /** allow partial numbers like {@code 123.} to be parsed as {@code 123} */
    public static final int NUM = 0b000000010;
    /** allow partial arrays like {@code [1, 2,} to be parsed as {@code [1, 2]} */
    public static final int ARR = 0b000000100;
    /** allow partial objects like {@code {"a": 1, "b":} to be parsed as {@code {"a": 1}} */
    public static final int OBJ = 0b000001000;
    /** allow {@code nu} to be parsed as {@code null} */
    public static final int NULL = 0b000010000;
    /** allow {@code tr} / {@code fa} to be parsed as true / false */
    public static final int BOOL = 0b000100000;
    /** allow {@code Na} to be parsed as NaN */
    public static final int NAN = 0b001000000;
    /** allow {@code Inf} to be parsed as Infinity */
    public static final int INFINITY = 0b010000000;
    /** allow {@code -Inf} to be parsed as -Infinity */
    public static final int _INFINITY = 0b100000000;

    public static final int INF = INFINITY | _INFINITY;
    public static final int SPECIAL = NULL | BOOL | INF | NAN;
    public static final int ATOM = STR | NUM | SPECIAL;
    public static final int COLLECTION = ARR | OBJ;
    public static final int ALL = ATOM | COLLECTION;

    /** Upstream {@code Allow} object. */
    public static final class Allow {
        private Allow() {}

        public static final int STR = PartialJsonOptions.STR;
        public static final int NUM = PartialJsonOptions.NUM;
        public static final int ARR = PartialJsonOptions.ARR;
        public static final int OBJ = PartialJsonOptions.OBJ;
        public static final int NULL = PartialJsonOptions.NULL;
        public static final int BOOL = PartialJsonOptions.BOOL;
        public static final int NAN = PartialJsonOptions.NAN;
        public static final int INFINITY = PartialJsonOptions.INFINITY;
        public static final int _INFINITY = PartialJsonOptions._INFINITY;
        public static final int INF = PartialJsonOptions.INF;
        public static final int SPECIAL = PartialJsonOptions.SPECIAL;
        public static final int ATOM = PartialJsonOptions.ATOM;
        public static final int COLLECTION = PartialJsonOptions.COLLECTION;
        public static final int ALL = PartialJsonOptions.ALL;
    }
}
