package opencode.core.pty;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Port of pty/protocol.ts (namespace PtyProtocol). Wire protocol for PTY websocket transports.
 * Outbound frames are raw UTF-8 terminal chunks. One control frame - a 0x00 byte followed by UTF-8 JSON - carries
 * the absolute output cursor after replay so clients can resume later.
 */
public final class Protocol {
    private Protocol() {}

    // Replay can be megabytes; send it in bounded frames.
    public static final int REPLAY_CHUNK = 64 * 1024;

    public static byte[] metaFrame(long cursor) {
        byte[] bytes = ("{\"cursor\":" + cursor + "}").getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bytes.length + 1];
        out[0] = 0;
        System.arraycopy(bytes, 0, out, 1, bytes.length);
        return out;
    }

    public static List<String> chunks(String data) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < data.length(); i += REPLAY_CHUNK) out.add(data.substring(i, Math.min(data.length(), i + REPLAY_CHUNK)));
        return out;
    }

    /** Inbound client frames are UTF-8 text or binary (byte[] / ByteBuffer); invalid UTF-8 input yields null (dropped). */
    public static String decodeInput(Object message) {
        if (message instanceof String s) return s;
        ByteBuffer buf = message instanceof byte[] b ? ByteBuffer.wrap(b) : ((ByteBuffer) message).duplicate();
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(buf)
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
