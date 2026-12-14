package opencode.core.shell;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

/**
 * Port of the local part of shell/capture.ts ({@code export * as ShellCapture}): the output file of a command run on
 * this machine, with its byte and newline counts. The remote-environment parts (remote storage paths, the remote output
 * sweep, the retrying file store over a remote {@code Environment.Files}) are not ported; see port/status/m13-shell.md.
 */
public final class Capture {
    private Capture() {}

    /** Upstream {@code OUTPUT_FILE_PATTERN}. */
    public static final Pattern OUTPUT_FILE_PATTERN = Pattern.compile("^sh_[0-9a-f]{12}.*\\.out$");

    /** Upstream {@code MAX_RESULT_BYTES}: 64 MiB. */
    public static final long MAX_RESULT_BYTES = 64L * 1024 * 1024;

    /** Upstream {@code OutputStore} (the local subset): size, read and slice of the captured file. */
    public interface Store {
        /** Bytes captured so far, read from the file itself. */
        long size();

        /** Bytes {@code [start, start+length)} of the file (fewer at the end). */
        byte[] read(long start, long length);

        /** Newline count when the writer counted it, or null. */
        Long newlines();

        /** The write error that stopped capture, or null. */
        String error();

        /** Deletes the output file. */
        void removeFile();
    }

    /** Upstream {@code createLocalCapture}: a writer that streams a command's output to its file while counting it. */
    public static final class LocalCapture implements Store {
        private final Path path;
        private OutputStream stream;
        private long size;
        private long newlines;
        private String outputError;
        private boolean closed;

        public LocalCapture(Path path) {
            this.path = path;
            try {
                this.stream = Files.newOutputStream(path, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE);
            } catch (IOException e) {
                this.outputError = e.getMessage();
            }
        }

        /** Upstream {@code write(chunk)}: appends and counts; ignored once a write has failed. */
        public synchronized void write(byte[] chunk, int length) {
            if (outputError != null || stream == null) return;
            try {
                stream.write(chunk, 0, length);
            } catch (IOException e) {
                outputError = e.getMessage();
                return;
            }
            for (int i = 0; i < length; i++) if (chunk[i] == '\n') newlines++;
            size += length;
        }

        /** Upstream {@code dispose()}: closes the file so readers see all of it. */
        public synchronized void dispose() {
            if (closed || stream == null) return;
            closed = true;
            try {
                stream.close();
            } catch (IOException e) {
                outputError = outputError != null ? outputError : e.getMessage();
            }
        }

        @Override
        public synchronized long size() {
            return size;
        }

        @Override
        public byte[] read(long start, long length) {
            return readRange(path, start, length);
        }

        @Override
        public synchronized Long newlines() {
            return outputError == null ? newlines : null;
        }

        @Override
        public synchronized String error() {
            return outputError;
        }

        @Override
        public void removeFile() {
            dispose();
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                // Upstream ignores a failed removal.
            }
        }

        public Path path() {
            return path;
        }
    }

    /** Reads {@code [start, start+length)} of a file; empty when the file is missing or the range is past its end. */
    public static byte[] readRange(Path path, long start, long length) {
        if (length <= 0) return new byte[0];
        try (var channel = java.nio.channels.FileChannel.open(path, StandardOpenOption.READ)) {
            long size = channel.size();
            if (start >= size) return new byte[0];
            int n = (int) Math.min(length, size - start);
            byte[] out = new byte[n];
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(out);
            long pos = start;
            while (buf.hasRemaining()) {
                int r = channel.read(buf, pos);
                if (r < 0) break;
                pos += r;
            }
            return buf.position() == n ? out : java.util.Arrays.copyOf(out, buf.position());
        } catch (IOException e) {
            return new byte[0];
        }
    }
}
