package opencode.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GlobTest {
    @Test
    @DisplayName("a compiled matcher agrees with match")
    void compiledMatcherAgrees() {
        var paths = List.of("a.ts", "src/b.ts", ".hidden/c.ts", "src/.d.ts", "e.js", "#notes", "src/nested/f.tsx");
        for (var pattern : List.of("**/*.ts", "*.{ts,js}", "src/**", ".*/*", "#notes", "**/*.ts?(x)", "!(*.ts)"))
            for (Boolean dot : new Boolean[] {null, true, false}) {
                var matches = Glob.matcher(pattern, dot);
                assertEquals(
                    paths.stream().map(matches::test).toList(),
                    paths.stream().map(p -> Glob.match(pattern, p, dot)).toList(),
                    pattern + " dot=" + dot);
            }
    }
}
