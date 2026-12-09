package effect4j.schema;

import effect4j.Tagged;

/** Thrown by the *Sync decoders / carried in the E channel of the *Effect ones. */
public final class SchemaError extends RuntimeException implements Tagged {
    private final Issue issue;

    public SchemaError(Issue issue) {
        super(Issue.format(issue));
        this.issue = issue;
    }

    public Issue issue() {
        return issue;
    }

    @Override
    public String _tag() {
        return "SchemaError";
    }
}
