package opencode.core.shell;

import static effect4j.test.Expect.*;

import java.util.Map;
import opencode.core.shell.Result.Capture;
import opencode.core.shell.Result.ShellResult;
import opencode.schema.Shell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of core/test/shell-result.test.ts. */
class ResultTest {
    static Shell.Info info(String status) {
        return new Shell.Info("sh_result", status, "work", "/tmp", "/bin/sh", "/tmp/sh_result.out", null, null, null,
                Map.of(), new Shell.Time(0, 1));
    }

    @Nested
    class ShellResultInterrupted {
        @Test
        @DisplayName("names the output file and the shell even when the output fits")
        void namesOutputFile() {
            Result.Interrupted r = Result.interrupted(new ShellResult(info("killed"), new Capture("partial\n", false, null)));
            expect(r.output()).toBe("partial");
            expect(r.notice()).toBe("[full output saved to /tmp/sh_result.out]\n\nCommand interrupted by the user (shell ID: sh_result).");
            expect(r.message()).toBe(
                    "partial\n\n[full output saved to /tmp/sh_result.out]\n\nCommand interrupted by the user (shell ID: sh_result).");
        }

        @Test
        @DisplayName("keeps a truncated tail's own notice")
        void keepsTruncatedTail() {
            String output = "tail\n\n[showing lines 9-10 of 10; full output saved to /tmp/sh_result.out]";
            Result.Interrupted r = Result.interrupted(new ShellResult(info("killed"), new Capture(output, true, null)));
            expect(r.output()).toBe(output);
            expect(r.notice()).toBe("Command interrupted by the user (shell ID: sh_result).");
            expect(r.message()).toBe(output + "\n\nCommand interrupted by the user (shell ID: sh_result).");
        }

        @Test
        @DisplayName("says once that there was no output, and that a command still stopping is not done")
        void saysNoOutput() {
            Result.Interrupted r = Result.interrupted(new ShellResult(info("running"), new Capture("", false, null)));
            expect(r.output()).toBe("");
            expect(r.notice()).toBe(
                    "[no output; output file: /tmp/sh_result.out]\n\nCommand interrupted by the user (shell ID: sh_result); it is still being stopped.");
            expect(r.message()).toBe(r.notice());
        }
    }

    @Nested
    class ShellResultOutput {
        @Test
        @DisplayName("reports a command killed without an exit code or signal of its own")
        void reportsKilled() {
            Result.Output lost = Result.output(new ShellResult(info("killed"),
                    new Capture("partial\n", false, "Command was killed: the process daemon stopped")));
            expect(Result.notice(lost)).toBe("Command was killed: the process daemon stopped");
            expect(Result.metadata(lost)).toMatchObject(Map.of("killed", true));
        }

        @Test
        @DisplayName("keeps a removed command's result unchanged")
        void keepsRemoved() {
            Result.Output removed = Result.output(new ShellResult(info("killed"), null));
            expect(removed.output()).toBe(Result.unavailable.output());
            expect(removed.truncated()).toBe(false);
            expect(Result.notice(removed)).toBeUndefined();
        }
    }
}
