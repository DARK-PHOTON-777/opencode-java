package effect4j.stream;

import java.io.IOException;
import java.io.InputStream;

/// java.io.InputStream view over a Pull of byte[] chunks (the Java spelling of toReadableStream*).
public final class PullInputStream<E> extends InputStream {
    private final Pull<byte[], E> pull;
    private byte[] cur = new byte[0];
    private int pos;
    private boolean done;
    private boolean closed;

    public PullInputStream(Pull<byte[], E> pull) {
        this.pull = pull;
    }

    private boolean fill() throws IOException {
        while (pos >= cur.length) {
            if (done) return false;
            if (closed) throw new IOException("Stream closed");
            Step<byte[], E> s = pull.pull();
            switch (s) {
                case Step.Emit<byte[], E> e -> {
                    cur = e.value();
                    pos = 0;
                }
                case Step.End<byte[], E> e -> {
                    done = true;
                    return false;
                }
                case Step.Fail<byte[], E> f -> {
                    done = true;
                    Object err = f.error();
                    throw err instanceof Throwable t ? new IOException(t.getMessage(), t) : new IOException(String.valueOf(err));
                }
                case Step.Die<byte[], E> d -> {
                    done = true;
                    throw new IOException(d.defect());
                }
            }
        }
        return true;
    }

    @Override
    public int read() throws IOException {
        return fill() ? cur[pos++] & 0xff : -1;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (!fill()) return -1;
        int n = Math.min(len, cur.length - pos);
        System.arraycopy(cur, pos, b, off, n);
        pos += n;
        return n;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        pull.close();
    }
}
