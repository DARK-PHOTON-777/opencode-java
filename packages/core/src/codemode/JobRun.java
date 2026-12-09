package opencode.core.codemode;

import effect4j.Context;

/** Upstream namespace {@code CodeModeJobRun}. */
public final class JobRun {
    private JobRun() {}

    /**
     * The run a Code Mode job owns. Its script uses this instead of a fresh {@code cmr_} ID, so a handoff's snapshot
     * is found again by the job's ID. Only the job provides it. Default is null (upstream {@code undefined}).
     */
    public static final Context.Reference<String> RunID =
            Context.Reference.of("@opencode/CodeModeJob/RunID", String.class, () -> null);
}
