package opencode.core.pty;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/pty/protocol.test.ts (describe "pty protocol"). */
class ProtocolTest {
    @Test
    @DisplayName("drops invalid binary input frames and decodes valid ones")
    void decodesInput() {
        assertThat(Protocol.decodeInput("ready")).isEqualTo("ready");
        assertThat(Protocol.decodeInput(new byte[] {(byte) 0xff, (byte) 0xfe, (byte) 0xfd})).isNull();
        byte[] hello = "hello".getBytes(StandardCharsets.UTF_8);
        assertThat(Protocol.decodeInput(hello)).isEqualTo("hello");
        assertThat(Protocol.decodeInput(ByteBuffer.wrap(hello))).isEqualTo("hello");
    }

    @Test
    @DisplayName("encodes the cursor as a 0x00-prefixed JSON control frame")
    void metaFrame() throws Exception {
        byte[] frame = Protocol.metaFrame(42);
        assertThat(frame[0]).isEqualTo((byte) 0);
        Object parsed = new ObjectMapper().readValue(Arrays.copyOfRange(frame, 1, frame.length), Map.class);
        assertThat(parsed).isEqualTo(Map.of("cursor", 42));
    }

    @Test
    @DisplayName("splits replay into bounded frames")
    void chunks() {
        assertThat(Protocol.chunks("")).isEqualTo(List.of());
        assertThat(Protocol.chunks("abc")).isEqualTo(List.of("abc"));
        String big = "x".repeat(Protocol.REPLAY_CHUNK + 1);
        List<String> frames = Protocol.chunks(big);
        assertThat(frames).hasSize(2);
        assertThat(frames.get(0)).hasSize(Protocol.REPLAY_CHUNK);
        assertThat(String.join("", frames)).isEqualTo(big);
    }
}
