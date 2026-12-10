# m11-media status

Batch: ai/src/protocols media files (openai-embeddings, openai-images, openai-speech, openai-transcription, system-one, utils/image-sizing, utils/media-input, utils/speech-stream). Compiled with explicit file lists against the committed effect4j, schema, util and ai sources; JAVAC_EXIT=0 with zero errors.

## Source files

ai/src/protocols/openai-embeddings.ts | packages/ai/src/protocols/OpenAIEmbeddings.java | done | Text-only body; response read with Jackson (sort by index, base64 float32 little-endian decoding, usage and metadata under the metadata key). Schema-struct validation is hand-written, not Schema-driven.
ai/src/protocols/openai-images.ts | packages/ai/src/protocols/OpenAIImages.java | done | pixelSize, streamOptions, nativeOptions, fromRequest (references / multipart edits / JSON edits), SSE and document parsing, finish, variant. Image.ImageFinish native map is a LinkedHashMap because settings can hold nulls. Path is passed as a Function<ImageRequest,String> (Api.MediaInput.path is Object).
ai/src/protocols/openai-speech.ts | packages/ai/src/protocols/OpenAISpeech.java | done | SSE vs raw-body frames, unknown event types ignored, incomplete-stream failure, PCM at 24 kHz. Event fields are read with Jackson; a malformed known event type fails as a frame error but without every Schema check.
ai/src/protocols/openai-transcription.ts | packages/ai/src/protocols/OpenAITranscription.java | done | capabilities table, validation, multipart upload named by extension, SSE vs document framing, error events via ProviderError.classifyProviderFailure, usage (tokens or duration). Field checks are partial (text, segment start/end/text, word text/start/end).
ai/src/protocols/system-one.ts | packages/ai/src/protocols/SystemOne.java | done | encodeBody, encodeQuestions (noul/score/choice; duplicate choice keys fail), placeMedia (state, state.messages, root, assets), toResponse, toAnswer (refusal, noul, choice ordered by rank, score ordered by value). Answer and Response Schema structs are replaced by Jackson checks. Score probability keys are parsed with Integer.parseInt; upstream Number(key) would yield NaN instead of throwing. No upstream test file of its own (covered by test/provider/decision.recorded.test.ts, owned by the decision batch).
ai/src/protocols/utils/image-sizing.ts | packages/ai/src/protocols/utils/ImageSizing.java | done | fit, nearest, exact, tier, isRequested, Limits/Size/Shape records; toFixed and JS Math.round semantics reproduced.
ai/src/protocols/utils/media-input.ts | packages/ai/src/protocols/utils/MediaInput.java | done | inlineBytes, blob, query, refID, decodedAsset, imageOutput, appendFields. FormData is modelled by MediaInput.Form (text and blob parts). No dedicated upstream test; test/media-input.test.ts covers Media.make and belongs to the media batch (existing MediaInputTest.java, not touched).
ai/src/protocols/utils/speech-stream.ts | packages/ai/src/protocols/utils/SpeechStream.java | done | delta, step, timestamps, voiceID, container, pcm, sampleRate, finish, headerUsage. No dedicated upstream test.

## Helper added (not upstream)

packages/ai/src/protocols/utils/MediaUsage.java | new | Builds the typed schema Usage record (image and audio meters, experimental fields). Upstream ProviderShared.tokenFlow returns an untyped map, which the Java Usage record cannot take.

## Tests

test/image-sizing.test.ts | packages/ai/test/protocols/utils/ImageSizingTest.java | done (3/3 pass; upstream has 3 test() cases)
test/provider/openai-images.recorded.test.ts | packages/ai/test/protocols/OpenAIImagesRecordedTest.java | partial(3 disabled) | needs the HTTP recorder (test/recorded-test.ts)
test/provider/openai-speech.recorded.test.ts | packages/ai/test/protocols/OpenAISpeechRecordedTest.java | partial(2 disabled) | needs the HTTP recorder
test/provider/openai-transcription.recorded.test.ts | packages/ai/test/protocols/OpenAITranscriptionRecordedTest.java | partial(4 disabled) | needs the HTTP recorder
test/provider/embedding.recorded.test.ts (only "embeds text with requested dimensions", the OpenAI case; the cohere and vertex cases are not this batch) | packages/ai/test/protocols/OpenAIEmbeddingsRecordedTest.java | partial(1 disabled) | needs the HTTP recorder

Count check: upstream test cases in these files = 3 + 3 + 2 + 4 + 1 = 13; Java test methods = 3 + 3 + 2 + 4 + 1 = 13. Run result: ImageSizingTest 3 passed; the four recorded classes 10 skipped.

## Gaps and shim notes

- Nothing is registered in the Api or provider tables yet. The provider files (providers/*) and the Api wiring are owned by other agents.
- Api.MediaInput and Api.DecisionInput take path and protocol as Object; the Java side has no typed path-function convention, so OpenAIImages passes a Function.
- Usage and Options.mergeJsonRecords are used as they exist. Null values are treated as TS undefined (dropped by appendFields and body building).
- No shim gaps in effect4j were found; no shared file was edited.
