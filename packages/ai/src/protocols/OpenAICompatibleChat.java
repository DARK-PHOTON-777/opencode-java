package opencode.ai.protocols;

import opencode.ai.Api;

/**
 * Port of opencode/packages/ai/src/protocols/openai-compatible-chat.ts (`export * as OpenAICompatibleChat`).
 *
 * Chat Completions as non-OpenAI hosts serve it; each host binds its own base URL, auth and diagnostic id.
 */
public final class OpenAICompatibleChat {
    private OpenAICompatibleChat() {}

    /** Upstream `api = Api.http({ name: "chat-completions", kind: "language", protocol, path, framing })`. */
    public static final Api.Http api = Api.http(new Api.HttpInput(
            "chat-completions",
            OpenAIChat.protocol,
            OpenAIChat.PATH,
            null, null, null, null, null,
            OpenAIChat.framing));
}
