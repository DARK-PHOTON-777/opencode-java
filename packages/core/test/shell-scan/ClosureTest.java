package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/closure.test.ts. */
class ClosureTest {
    static final List<String> opaque = List.of("printf \"unterminated");
    static final List<UnaryOperator<String>> contexts = List.of(
        source -> source,
        source -> source + "; printf visible",
        source -> "printf visible; " + source,
        source -> source + " && printf visible",
        source -> "printf visible || " + source,
        source -> "printf \"$(" + source + ")\"",
        source -> "X=$(" + source + ") printf visible",
        source -> "printf visible >$(" + source + ")");

    @Nested
    @DisplayName("ShellScan recursive structural opacity")
    class RecursiveStructuralOpacity {
        @TestFactory
        Stream<DynamicTest> recursiveStructuralOpacity() {
            List<DynamicTest> tests = new ArrayList<>();
            for (String seed : opaque)
                for (UnaryOperator<String> outer : contexts)
                    for (UnaryOperator<String> inner : contexts.subList(0, 5)) {
                        String source = outer.apply(inner.apply(seed));
                        tests.add(DynamicTest.dynamicTest(source, () -> expect(Scan.scan(source).kind()).toBe("opaque")));
                    }
            return tests.stream();
        }
    }

    @Nested
    @DisplayName("ShellScan quote suppression")
    class QuoteSuppression {
        static Stream<String> opaqueSeeds() {
            return opaque.stream();
        }

        @ParameterizedTest(name = "single quotes suppress active syntax: {0}")
        @MethodSource("opaqueSeeds")
        void singleQuotesSuppressActiveSyntax(String source) {
            expect(Scan.scan("printf '%s' '" + source.replace("'", "") + "'").kind()).toBe("scanned");
        }
    }

    @Nested
    @DisplayName("ShellScan recursive parameter expansion coverage")
    class RecursiveParameterExpansionCoverage {
        @TestFactory
        Stream<DynamicTest> recursiveParameterExpansionCoverage() {
            List<DynamicTest> tests = new ArrayList<>();
            for (String seed : List.of("${COMMAND:-hidden}", "$(printf ${value:-command}) hidden"))
                for (UnaryOperator<String> outer : contexts)
                    for (UnaryOperator<String> inner : contexts.subList(0, 5)) {
                        String source = outer.apply(inner.apply(seed));
                        tests.add(DynamicTest.dynamicTest(source, () -> {
                            Scan.Result result = Scan.scan(source);
                            expect(result.kind()).toBe("scanned");
                            if (result instanceof Scan.Opaque o) throw new IllegalStateException(o.reason());
                            expect(commands(result).stream().anyMatch(command -> seed.equals(command.resource))).toBe(true);
                        }));
                    }
            return tests.stream();
        }
    }
}
