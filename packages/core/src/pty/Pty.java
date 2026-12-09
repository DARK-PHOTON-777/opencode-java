package opencode.core.pty;

import java.util.Map;
import java.util.function.Consumer;

/** Port of pty/pty.ts (types only). */
public final class Pty {
    private Pty() {}

    public interface Disp {
        void dispose();
    }

    /** signal is a number or string upstream (nullable). */
    public record Exit(int exitCode, Object signal) {}

    /** cols/rows/cwd/env nullable. */
    public record Opts(String name, Integer cols, Integer rows, String cwd, Map<String, String> env) {}

    public interface Proc {
        int pid();

        Disp onData(Consumer<String> listener);

        Disp onExit(Consumer<Exit> listener);

        void write(String data);

        void resize(int cols, int rows);

        /** signal may be null. */
        void kill(String signal);
    }
}
