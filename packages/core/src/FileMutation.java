package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import opencode.core.effect.KeyedMutex;
import opencode.core.environment.Files;
import opencode.util.Bom;

/**
 * Port of core/src/file-mutation.ts (namespace {@code FileMutation}). Read/prepare/write transactions are serialized
 * per file: a process-wide lock keyed by file for {@code withLock}, and a per-service lock for each text write.
 *
 * <p>Conventions: {@code Files.Files_.read(path, null)} reads the whole file (upstream {@code files.read(target)}
 * without a range); a non-null range is upstream {@code { offset, length }}.
 */
public final class FileMutation {
    private FileMutation() {}

    /** Upstream {@code WriteResult}. */
    public record WriteResult(String operation, String target, String resource, boolean existed) {}

    /** Upstream {@code TextWriteResult}: a write result with whether the file has a BOM. */
    public record TextWriteResult(String operation, String target, String resource, boolean existed, boolean bom) {}

    /** Upstream {@code WriteInput}; the content is bytes (upstream {@code string | Uint8Array}, encoded by the caller). */
    public record WriteInput(FileAccess.Target target, byte[] content) {}

    /** Upstream {@code TextWriteInput}. */
    public record TextWriteInput(FileAccess.Target target, String content) {}

    /** Upstream {@code FileMutation.InvalidUtf8Error} (a tagged error whose message is overridden). */
    public record InvalidUtf8Error(String path) implements Tagged {
        @Override
        public String _tag() {
            return "FileMutation.InvalidUtf8Error";
        }

        public String message() {
            return "file is not valid UTF-8. It was left unchanged because rewriting it as text would replace every byte"
                    + " that is not UTF-8 with U+FFFD; change it with a tool that preserves its bytes, or convert it to"
                    + " UTF-8 first";
        }
    }

    /** Upstream {@code withLock(targets)} returned as a function over an effect. */
    public interface Lock {
        <A, E> Effect<A, E> apply(Effect<A, E> effect);
    }

    /** Narrow upstream {@code FileMutation.Service}. */
    public interface Service {
        /** Upstream {@code withLock(targets)(effect)}; targets are resolved places or typed path strings. */
        Lock withLock(List<Object> targets);

        Effect<WriteResult, Object> write(WriteInput input);

        /** Add bytes to the end of a file, creating it when missing. */
        Effect<WriteResult, Object> append(WriteInput input);

        /** Write text while retaining an existing UTF-8 BOM and emitting at most one BOM. */
        Effect<TextWriteResult, Object> writeTextPreservingBom(TextWriteInput input);
    }

    /** Upstream {@code readText}: the decoded text and its BOM. */
    public static Effect<Bom.Split, Object> readText(Files.Files_ files, String target) {
        return Eff.gen(() -> Bom.decodeBytes(Eff.await(files.read(target, null)).bytes()));
    }

    /** Read text that will be rewritten. Decoding replaces invalid bytes with U+FFFD, so such files are refused. */
    public static Effect<Bom.Split, Object> readEditableText(Files.Files_ files, String target) {
        return Eff.gen(() -> {
            byte[] bytes = Eff.await(files.read(target, null)).bytes();
            if (!isUtf8(bytes)) throw new Eff.Failed(new InvalidUtf8Error(target));
            return Bom.decodeBytes(bytes);
        });
    }

    /** Upstream {@code readOptionalText}: null (undefined) when the file is missing. */
    public static Effect<Bom.Split, Object> readOptionalText(Files.Files_ files, String target) {
        return Eff.gen(() -> {
            try {
                return Bom.decodeBytes(Eff.await(files.read(target, null)).bytes());
            } catch (Eff.Failed failed) {
                if (Tagged.isTagged(failed.error(), "Environment.NotFound")) return null;
                throw failed;
            }
        });
    }

    /** Upstream {@code syncTextBom}: rewrites the file only when its BOM differs; returns the text without BOM. */
    public static Effect<String, Object> syncTextBom(Files.Files_ files, String target, boolean bom) {
        return Eff.gen(() -> {
            Bom.Sync synced = Bom.syncBytes(Eff.await(files.read(target, null)).bytes(), bom);
            if (synced.bytes() != null) Eff.await(files.write(target, synced.bytes()));
            return synced.text();
        });
    }

    private static boolean isUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** Upstream {@code TransactionLocks}: one lock table shared by every Location on this host. */
    private static final KeyedMutex.Mutex<String> TRANSACTION_LOCKS = KeyedMutex.makeUnsafe();

    /**
     * The live service over a file-access stand-in. Mutation locking is host-local and serializes cooperating
     * OpenCode changes; external writes can still race.
     */
    public static final class Live implements Service {
        private final FileAccess.Service access;
        private final KeyedMutex.Mutex<String> locks = KeyedMutex.makeUnsafe();

        public Live(FileAccess.Service access) {
            this.access = access;
        }

        @Override
        public Lock withLock(List<Object> targets) {
            return new Lock() {
                @Override
                public <A, E> Effect<A, E> apply(Effect<A, E> effect) {
                    return Eff.gen(() -> {
                        List<FileAccess.Target> places = new ArrayList<>();
                        for (Object target : targets) {
                            places.add(target instanceof String path
                                    ? Eff.await(access.locate(path))
                                    : (FileAccess.Target) target);
                        }
                        TreeSet<String> keys = new TreeSet<>();
                        for (FileAccess.Target place : places) keys.add(FileAccess.key(place));
                        List<String> sorted = new ArrayList<>(keys);
                        Effect<A, E> result = effect;
                        // reduceRight: the first key ends up outermost.
                        for (int i = sorted.size() - 1; i >= 0; i--) {
                            result = TRANSACTION_LOCKS.withLock(sorted.get(i)).apply(result);
                        }
                        return Eff.await(result);
                    });
                }
            };
        }

        private <A, E> Effect<A, E> withTargetLock(FileAccess.Target target, Effect<A, E> effect) {
            return locks.withLock(FileAccess.key(target)).apply(Effect.uninterruptible(effect));
        }

        private WriteResult writeResult(FileAccess.Target target, boolean existed) {
            return new WriteResult("write", target.absolute(), target.resource(), existed);
        }

        private Effect<WriteResult, Object> put(WriteInput input, boolean append) {
            FileAccess.Target target = input.target();
            Files.Files_ files = target.environment().files();
            return withTargetLock(target, Eff.gen(() -> {
                boolean existed;
                try {
                    Eff.await(files.stat(target.absolute()));
                    existed = true;
                } catch (Eff.Failed failed) {
                    if (!Tagged.isTagged(failed.error(), "Environment.NotFound")) throw failed;
                    existed = false;
                }
                if (append) Eff.await(files.append(target.absolute(), input.content()));
                else Eff.await(files.write(target.absolute(), input.content()));
                return writeResult(target, existed);
            }));
        }

        @Override
        public Effect<WriteResult, Object> write(WriteInput input) {
            return put(input, false);
        }

        @Override
        public Effect<WriteResult, Object> append(WriteInput input) {
            return put(input, true);
        }

        @Override
        public Effect<TextWriteResult, Object> writeTextPreservingBom(TextWriteInput input) {
            FileAccess.Target target = input.target();
            Files.Files_ files = target.environment().files();
            return withTargetLock(target, Eff.gen(() -> {
                Bom.Split next = Bom.split(input.content());
                byte[] current;
                try {
                    current = Eff.await(files.read(target.absolute(), new Files.Range(0, 3))).bytes();
                } catch (Eff.Failed failed) {
                    if (!Tagged.isTagged(failed.error(), "Environment.NotFound")) throw failed;
                    current = null;
                }
                boolean bom = (current != null && Bom.has(current)) || next.bom();
                Eff.await(files.write(target.absolute(), Bom.encodeUtf8(Bom.join(next.text(), bom))));
                WriteResult written = writeResult(target, current != null);
                return new TextWriteResult(written.operation(), written.target(), written.resource(),
                        written.existed(), bom);
            }));
        }
    }
}
