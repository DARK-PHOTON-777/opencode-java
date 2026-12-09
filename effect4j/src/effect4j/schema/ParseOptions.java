package effect4j.schema;

/** excess: "ignore" (default) | "error" | "preserve"; allErrors: collect every issue instead of the first. */
public record ParseOptions(String excess, boolean allErrors) {
    public static final ParseOptions DEFAULT = new ParseOptions("ignore", false);
    public static final ParseOptions ALL = new ParseOptions("ignore", true);
    public static final ParseOptions PRESERVE = new ParseOptions("preserve", false);
    public static final ParseOptions ERROR = new ParseOptions("error", false);
}
