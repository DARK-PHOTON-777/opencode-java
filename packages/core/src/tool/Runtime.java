package opencode.core.tool;

import java.nio.file.Path;
import java.util.List;
import opencode.ai.Tool;

/// Port of core/src/tool/runtime.ts (MVP): the built-in tool set rooted at a working directory.
public final class Runtime {
    private Runtime() {}

    public static List<Tool> builtins(Path root) {
        return List.of(
                ReadFilesystem.tool(root),
                WriteTool.tool(root),
                EditTool.tool(root),
                SearchTool.grep(root),
                SearchTool.glob(root),
                ShellTool.tool(root));
    }
}
