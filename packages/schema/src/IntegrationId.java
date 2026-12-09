package opencode.schema;

import effect4j.Schema;

/** Upstream {@code schema/src/integration-id.ts} (no namespace export). */
public final class IntegrationId {
    private IntegrationId() {}

    public static final Schema<String> IntegrationID =
        Schema.string().branded("Integration.ID").annotate("identifier", "Integration.ID");

    public static final Schema<String> IntegrationMethodID =
        Schema.string().branded("Integration.MethodID").annotate("identifier", "Integration.MethodID");
}
