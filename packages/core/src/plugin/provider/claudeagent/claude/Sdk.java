package opencode.core.plugin.provider.claudeagent.claude;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Port of claude-agent/claude/sdk.ts (namespace ClaudeSDK). stub:@anthropic-ai/claude-agent-sdk (no JVM SDK). */
public final class Sdk {
    private Sdk() {}

    /** Upstream: const importSdk = () => import("#claude-agent-sdk"). Replaceable for tests / a JVM SDK. */
    static volatile Supplier<Object> importSdk = () -> {
        throw new UnsupportedOperationException("runtime: claude-agent-sdk is not available on the JVM");
    };

    // Loaded on first use, so opencode starts without loading the SDK.
    private static CompletableFuture<Object> sdk;

    public static synchronized void setImporter(Supplier<Object> importer) {
        importSdk = importer;
    }

    public static synchronized CompletableFuture<Object> load() {
        if (sdk == null) {
            CompletableFuture<Object> f = new CompletableFuture<>();
            try {
                f.complete(importSdk.get());
            } catch (Throwable cause) {
                // Let the next request try again, for example after the SDK is installed.
                sdk = null;
                f.completeExceptionally(new RuntimeException(
                        "Claude Agent SDK isn't installed. Install @anthropic-ai/claude-agent-sdk to use Claude Agent.", cause));
                return f;
            }
            sdk = f;
        }
        return sdk;
    }
}
