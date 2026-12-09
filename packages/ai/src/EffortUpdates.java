package opencode.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.EffortPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;

/**
 * Upstream {@code effort-updates.ts}.
 *
 * <p>Changing the top-level reasoning effort invalidates the provider prompt cache. Protocols with a native per-message
 * update keep it frozen and lower {@code Message.effort(...)} markers instead; other routes strip them.
 */
public final class EffortUpdates {
    private EffortUpdates() {}

    /** The result of {@link #resolveEffortUpdates}: the request to send and the effort it runs with. */
    public record Resolved(LLMRequest request, String effort) {}

    /** The effort marker a system message carries, when it is exactly one effort part (upstream {@code effortUpdate}). */
    public static EffortPart effortUpdate(Message message) {
        if (!"system".equals(message.role()) || message.content().size() != 1) return null;
        ContentPart part = message.content().get(0);
        return part instanceof EffortPart effort ? effort : null;
    }

    /** The request without its effort markers; the same request when it has none (upstream {@code stripEffortUpdates}). */
    public static LLMRequest stripEffortUpdates(LLMRequest request) {
        List<Message> messages = new ArrayList<>();
        for (Message message : request.messages()) {
            if (effortUpdate(message) == null) messages.add(message);
        }
        return messages.size() == request.messages().size()
                ? request
                : CachePolicy.withParts(request, request.tools(), request.system(), messages);
    }

    /**
     * Keeps markers for protocols with a native per-message update, strips them otherwise (upstream
     * {@code applyEffortUpdates}). A protocol that does not declare the capability strips them.
     */
    public static LLMRequest applyEffortUpdates(LLMRequest request) {
        Api.Any api = ApiInternal.internal(((Model) request.model()).fields().get("api"));
        if (api instanceof Api.Http http && http.protocol() != null
                && http.protocol().supportsEffortUpdates() != null
                && http.protocol().supportsEffortUpdates().test(request)) {
            return request;
        }
        return stripEffortUpdates(request);
    }

    /** Reverted or forked history can leave the last marker disagreeing with the requested effort (upstream {@code resolveEffortUpdates}). */
    public static Resolved resolveEffortUpdates(LLMRequest request, String current) {
        List<EffortPart> updates = new ArrayList<>();
        for (Message message : request.messages()) {
            EffortPart update = effortUpdate(message);
            if (update != null) updates.add(update);
        }
        if (updates.isEmpty()) return new Resolved(request, current);
        if (!Objects.equals(updates.get(updates.size() - 1).effort(), current)) {
            return new Resolved(stripEffortUpdates(request), current);
        }
        return new Resolved(request, updates.get(0).previous());
    }
}
