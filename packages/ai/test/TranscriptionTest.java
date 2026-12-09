package opencode.ai;

// Port of ai/test/transcription.test.ts. Case-for-case titles; bodies still need translating (see port/status/m10-ai-05.md).

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

class TranscriptionTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("rejects what a route cannot honor before sending anything")
    void case001() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("ignores unknown OpenAI stream events and fails on an error event with the frame")
    void case002() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("streams whisper-1 as a single finish from a plain request")
    void case003() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("streams diarized segments and finishes with the accumulated segments")
    void case004() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("requests whisper-1 segment timestamps as verbose_json")
    void case005() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("fails an OpenAI stream that ends without transcript.text.done as incomplete")
    void case006() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("takes audio as an asset or plain bytes, URLs and data URLs, sending what the asset would")
    void case007() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("sends a Deepgram URL source as a JSON body and repeats array query parameters")
    void case008() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("transcribes an AssemblyAI URL source without uploading it first")
    void case009() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("uploads inline audio to AssemblyAI, reads the job by ID, and surfaces failed transcripts")
    void case010() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("enables AssemblyAI speaker labels when only an expected speaker count is given")
    void case011() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("rejects ElevenLabs prompts, webhooks, per-channel transcripts, and untimed diarization")
    void case012() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("sends ElevenLabs URL audio as source_url and groups diarized words into speaker turns")
    void case013() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("fails cancel as unsupported without sending a request, since AssemblyAI has no cancel endpoint")
    void case014() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/{assemblyai,deepgram,elevenlabs,google,openai}.ts, test/lib/http.ts")
    @DisplayName("rejects reading an AssemblyAI result before the transcript finishes")
    void case015() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

}
