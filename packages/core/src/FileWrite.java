package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import java.util.List;
import java.util.Map;
import opencode.core.tool.plugin.FileDiff;
import opencode.util.Bom;

/**
 * Port of core/src/file-write.ts (namespace {@code FileWrite}). Resolve a file to write, obtain approval (external
 * directory, then edit with the preview), write approved text keeping its BOM, then format the file.
 */
public final class FileWrite {
    private FileWrite() {}

    /** Upstream {@code WriteInput}. */
    public record WriteInput(String path, String content) {}

    /** Upstream {@code Written}: a text write result plus the text after a formatter ran (null when none did). */
    public record Written(String operation, String target, String resource, boolean existed, boolean bom,
            String formatted) {}

    /** Narrow upstream {@code FileWrite.Interface}. */
    public interface Service {
        /** Resolve a file to write and obtain external-directory approval. */
        Effect<FileAccess.Target, Object> target(String file, FileAccess.Invocation context);

        /** Request edit approval for a resolved target, showing the change when it is known (null preview = none). */
        Effect<Void, Object> authorize(FileAccess.Target target, FileAccess.Invocation context,
                opencode.schema.FileDiff.Info preview);

        /** Write approved text, keeping an existing UTF-8 BOM, then format the file. */
        Effect<Written, Object> commit(FileAccess.Target target, String content);

        /** Resolve, approve, write and format a whole file. */
        Effect<Written, Object> write(WriteInput input, FileAccess.Invocation context);
    }

    /** The live service over the stand-ins for file access, mutation, formatting and permission. */
    public static final class Live implements Service {
        private final FileAccess.Service access;
        private final FileMutation.Service fileMutation;
        private final Formatter.Service formatter;
        private final Permission.Service permission;

        public Live(FileAccess.Service access, FileMutation.Service fileMutation, Formatter.Service formatter,
                Permission.Service permission) {
            this.access = access;
            this.fileMutation = fileMutation;
            this.formatter = formatter;
            this.permission = permission;
        }

        @Override
        public Effect<FileAccess.Target, Object> target(String file, FileAccess.Invocation context) {
            return Eff.gen(() -> {
                FileAccess.Target target = Eff.await(access.resolve(file, "file"));
                Eff.await(access.authorizeExternal(List.of(target), context));
                return target;
            });
        }

        @Override
        public Effect<Void, Object> authorize(FileAccess.Target target, FileAccess.Invocation context,
                opencode.schema.FileDiff.Info preview) {
            return Eff.gen(() -> {
                Eff.await(permission.assertPermission(Permission.request(context, "edit",
                        List.of(target.resource()), List.of(FileAccess.always(target)),
                        preview == null ? null : Map.of("files", List.of(preview)))));
                return null;
            });
        }

        @Override
        public Effect<Written, Object> commit(FileAccess.Target target, String content) {
            return Eff.gen(() -> {
                FileMutation.TextWriteResult written = Eff.await(
                        fileMutation.writeTextPreservingBom(new FileMutation.TextWriteInput(target, content)));
                if (!Eff.await(formatter.file(target))) {
                    return new Written(written.operation(), written.target(), written.resource(), written.existed(),
                            written.bom(), null);
                }
                String formatted = Eff.await(FileMutation.syncTextBom(target.environment().files(),
                        target.absolute(), written.bom()));
                return new Written(written.operation(), written.target(), written.resource(), written.existed(),
                        written.bom(), formatted);
            });
        }

        @Override
        public Effect<Written, Object> write(WriteInput input, FileAccess.Invocation context) {
            return Eff.gen(() -> {
                FileAccess.Target resolved = Eff.await(target(input.path(), context));
                return Eff.await(fileMutation.withLock(List.<Object>of(resolved)).apply(Eff.gen(() -> {
                    Bom.Split current = Eff.await(FileMutation.readOptionalText(
                            resolved.environment().files(), resolved.absolute()));
                    Eff.await(authorize(resolved, context, FileDiff.fileDiff(resolved.resource(),
                            current == null ? "" : current.text(),
                            Bom.split(input.content()).text(),
                            current != null ? "modified" : "added")));
                    return Eff.await(commit(resolved, input.content()));
                })));
            });
        }
    }
}
