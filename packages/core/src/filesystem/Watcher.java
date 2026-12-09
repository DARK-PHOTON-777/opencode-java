package opencode.core.filesystem;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Layer;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

/**
 * Port of filesystem/watcher.ts (namespace {@code Watcher}). Subscribes to file, named-entry and recursive-directory
 * watches, sharing one native subscription between equivalent watches.
 *
 * <p>Native backend: the upstream {@code @parcel/watcher} binding is a stub ({@link WatcherBinding}); this port uses
 * {@link WatchService} (inotify on Linux) for every target, walking directories for recursive watches and skipping
 * {@code ignore} entries. {@code subscribe} returns a {@link Subscription} queue instead of an Effect {@code Stream}.
 */
public final class Watcher {
    private Watcher() {}

    public static final long SUBSCRIBE_TIMEOUT_MS = 10_000;

    /** Upstream {@code Update} (ParcelWatcher.Event): {@code type} is create, update or delete. */
    public record Update(String path, String type) {}

    /** Upstream {@code WatchInput}. */
    public sealed interface WatchInput permits FileInput, EntriesInput, DirectoryInput {
        String path();
    }

    public record FileInput(String path) implements WatchInput {}

    public record EntriesInput(String path, List<String> names) implements WatchInput {}

    public record DirectoryInput(String path, List<String> ignore) implements WatchInput {}

    /** Upstream {@code Options}. */
    public record Options(boolean enabled) {
        public Options() {
            this(true);
        }
    }

    /** One consumer's view of a shared watch. {@link #take} returns null once the watch has ended. */
    public static final class Subscription implements AutoCloseable {
        private static final Update END = new Update("", "end");
        private final BlockingQueue<Update> queue = new LinkedBlockingQueue<>();
        private final Runnable onClose;
        private boolean closed;

        Subscription(Runnable onClose) {
            this.onClose = onClose;
        }

        void publish(Update update) {
            queue.add(update);
        }

        void end() {
            queue.add(END);
        }

        /** Next update, or null when the watch ended. Blocks. */
        public Update take() throws InterruptedException {
            Update u = queue.take();
            return u == END ? null : u;
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            onClose.run();
        }
    }

    /** Upstream {@code Interface}. {@code onReady} runs after acquisition, before the subscription is handed back. */
    public interface Interface {
        Effect<Subscription, Object> subscribe(WatchInput input, Effect<Void, Object> onReady);
    }

    /** Upstream {@code Service} tag (id {@code @opencode/Watcher}). */
    public static final Context.Service<Interface> Service = Context.Service.of("@opencode/Watcher", Interface.class);

    /** The key shared by equivalent watches (type, resolved target, sorted ignores or names). */
    record Target(String type, String target, List<String> ignore, List<String> names) {}

    /** A live native watch. {@code close} releases it. */
    interface NativeSubscription extends AutoCloseable {
        @Override
        void close();
    }

    /** Upstream {@code Native} service: starts one native watch for a target, publishing updates; null if unsupported. */
    interface Native {
        NativeSubscription subscribe(Target target, Consumer<Update> publish);
    }

    private static final class Shared {
        final Target target;
        final List<Subscription> subscribers = new ArrayList<>();
        NativeSubscription native_;
        Shared(Target target) {
            this.target = target;
        }
    }

    /** Native watcher on the JDK WatchService. */
    static final class JdkNative implements Native {
        @Override
        public NativeSubscription subscribe(Target t, Consumer<Update> publish) {
            try {
                WatchService ws = FileSystems.getDefault().newWatchService();
                Path root = Path.of(t.target());
                if (t.type().equals("entries") || t.type().equals("file")) {
                    Path dir = t.type().equals("file") ? root.getParent() : root;
                    if (dir == null || !Files.isDirectory(dir)) {
                        ws.close();
                        return null;
                    }
                    Set<String> names = new TreeSet<>(t.type().equals("file") ? List.of(root.getFileName().toString()) : t.names());
                    dir.register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY,
                            StandardWatchEventKinds.ENTRY_DELETE);
                    return pump(ws, Map.of(dir, dir), (dirPath, name) -> {
                        if (!names.contains(name)) return;
                        publish.accept(new Update(dirPath.resolve(name).toString(), "update"));
                    });
                }
                if (!Files.isDirectory(root)) {
                    ws.close();
                    return null;
                }
                Map<Path, Path> keys = new HashMap<>();
                List<Path> ignored = t.ignore().stream().map(root::resolve).toList();
                registerTree(ws, root, ignored, keys);
                return pump(ws, keys, (dirPath, name) -> publish.accept(new Update(dirPath.resolve(name).toString(), "update")));
            } catch (IOException e) {
                return null;
            }
        }

        private static void registerTree(WatchService ws, Path root, List<Path> ignored, Map<Path, Path> keys) throws IOException {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    if (!dir.equals(root) && ignored.stream().anyMatch(dir::startsWith)) return FileVisitResult.SKIP_SUBTREE;
                    WatchKey key = dir.register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY,
                            StandardWatchEventKinds.ENTRY_DELETE);
                    keys.put(dir, dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        }

        private static NativeSubscription pump(WatchService ws, Map<Path, Path> keys, java.util.function.BiConsumer<Path, String> sink) {
            Thread thread = Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        WatchKey key = ws.take();
                        Path dir = (Path) key.watchable();
                        for (WatchEvent<?> ev : key.pollEvents()) {
                            if (ev.kind() == StandardWatchEventKinds.OVERFLOW) continue;
                            sink.accept(dir, ev.context().toString());
                        }
                        key.reset();
                    }
                } catch (InterruptedException | ClosedWatchServiceException e) {
                    // closed
                }
            });
            return new NativeSubscription() {
                @Override
                public void close() {
                    thread.interrupt();
                    try {
                        ws.close();
                    } catch (IOException ignored) {
                        // already closed
                    }
                }
            };
        }
    }

    /** Upstream {@code layer(options)}: shares one native watch per equivalent target. */
    public static Layer<Interface> layer(Options options, Native nativeBackend) {
        if (!options.enabled()) {
            return Layer.succeed(Service, new Interface() {
                @Override
                public Effect<Subscription, Object> subscribe(WatchInput input, Effect<Void, Object> onReady) {
                    return Effect.sync(() -> {
                        Subscription s = new Subscription(() -> { });
                        s.end();
                        return s;
                    });
                }
            });
        }
        return Layer.succeed(Service, new Live(nativeBackend));
    }

    static final class Live implements Interface {
        private final Native nativeBackend;
        private final Map<Target, Shared> watchers = new LinkedHashMap<>();

        Live(Native nativeBackend) {
            this.nativeBackend = nativeBackend;
        }

        @Override
        public Effect<Subscription, Object> subscribe(WatchInput input, Effect<Void, Object> onReady) {
            return Effect.sync(() -> {
                Path resolved = Path.of(input.path()).toAbsolutePath().normalize();
                String target = resolved.toString();
                List<String> ignore = input instanceof DirectoryInput d ? new TreeSet<>(d.ignore()).stream().toList() : List.of();
                List<String> names = input instanceof EntriesInput e ? new TreeSet<>(e.names()).stream().toList() : List.of();
                String type = switch (input) {
                    case FileInput f -> "file";
                    case EntriesInput e -> "entries";
                    case DirectoryInput d -> "directory";
                };
                return acquire(new Target(type, target, ignore, names));
            });
        }

        private synchronized Subscription acquire(Target key) {
            Shared shared = watchers.computeIfAbsent(key, Shared::new);
            Subscription[] self = new Subscription[1];
            self[0] = new Subscription(() -> release(key, self[0]));
            shared.subscribers.add(self[0]);
            if (shared.native_ == null) {
                shared.native_ = nativeBackend.subscribe(key, u -> {
                    synchronized (this) {
                        for (Subscription s : List.copyOf(shared.subscribers)) s.publish(u);
                    }
                });
                if (shared.native_ == null) {
                    // Unsupported backend: end subscriber streams instead of hanging them.
                    self[0].end();
                }
            }
            return self[0];
        }

        private synchronized void release(Target key, Subscription sub) {
            Shared shared = watchers.get(key);
            if (shared == null) return;
            shared.subscribers.remove(sub);
            if (shared.subscribers.isEmpty()) {
                watchers.remove(key);
                if (shared.native_ != null) shared.native_.close();
            }
        }
    }
}
