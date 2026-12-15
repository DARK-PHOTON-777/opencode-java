package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import opencode.core.permission.Policy;
import opencode.core.permission.Saved;
import opencode.schema.Permission.Rule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/permission.test.ts. Cases that need the machine connect lifecycle, the managed policy layer (config
 * policy statements), or the shell scanner are {@code @Disabled} with the reason.
 */
final class PermissionTest {
    static final String SESSION = "ses_test";

    Permission.MemorySessions sessions;
    Permission.MemoryAgents agents;
    Saved.Memory saved;
    Permission.Engine engine;

    @BeforeEach
    void setup() {
        sessions = new Permission.MemorySessions().put(SESSION, "test", List.of());
        agents = new Permission.MemoryAgents().put("test", List.of());
        saved = new Saved.Memory();
        engine = new Permission.Engine("global", sessions, agents, saved, null, null, null, null);
        // Queued asks need an Asker; this one defers, so asks wait in the pending list for reply().
        engine.setAsker(deferring(new ArrayList<>()));
    }

    @Test
    @DisplayName("denies an ask made with no Asker, and queues nothing")
    void noAskerDenies() {
        Permission.Engine bare = new Permission.Engine("global", sessions, agents, saved, null, null, null, null);
        expect(T.run(bare.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "deny"));
        expect(bare.list()).toEqual(List.of());
        Object error = T.fail(bare.assertPermission(assertion()));
        expect(error).toBeInstanceOf(Permission.BlockedError.class);
        expect(bare.list()).toEqual(List.of());
    }

    void setRules(List<Rule> rules) {
        agents.put("test", rules);
    }

    static Rule rule(String action, String resource, String effect) {
        return new Rule(action, resource, effect);
    }

    static Permission.AssertInput assertion(String id, String action, List<String> resources) {
        return new Permission.AssertInput(SESSION, null, action, resources, null, null, null, null, id);
    }

    static Permission.AssertInput assertion() {
        return assertion("per_test", "read", List.of("src/index.ts"));
    }

    static Permission.AssertInput withSource(String id, String sessionID, String call, String message,
            String action, List<String> resources, String agent) {
        return new Permission.AssertInput(sessionID, call, action, resources, null, null, message, agent, id);
    }

    /** Runs an assert in another thread, so it can wait for a deferred reply. */
    static CompletableFuture<Exit<Void, Object>> asyncAssert(Effect<Void, Object> effect) {
        return CompletableFuture.supplyAsync(() -> T.exit(effect));
    }

    /** Polls until {@code check} holds, failing after a few seconds. */
    static void waitUntil(java.util.function.BooleanSupplier check) throws InterruptedException {
        for (int i = 0; i < 1000 && !check.getAsBoolean(); i++) Thread.sleep(5);
        expect(check.getAsBoolean()).toBeTrue();
    }

    /** Asker that defers every ask: the reply comes later through {@code reply}. */
    static Permission.Asker deferring(List<opencode.schema.Permission.Request> asked) {
        return request -> {
            asked.add(request);
            return null;
        };
    }

    // ------------------------------------------------------------------ top-level pure cases

    @Test
    @DisplayName("Permission.site saves a web URL's site as written, and only the URL itself when its site isn't plain")
    void site() {
        expect(Permission.site("https://opencode.ai/docs/x?y#z")).toEqual(List.of("https://opencode.ai", "https://opencode.ai/*"));
        expect(Permission.site("HTTPS://OpenCode.ai:8443")).toEqual(List.of("HTTPS://OpenCode.ai:8443", "HTTPS://OpenCode.ai:8443/*"));
        // URL parsers end the site at a backslash, so this goes to evil.com.
        expect(Permission.site("https://evil.com\\@opencode.ai/x")).toEqual(List.of("https://evil.com", "https://evil.com/*"));
        for (String url : List.of("https://opencode.ai@evil.com/x", "https://opencode.ai\t.evil.com/", "ftp://opencode.ai/x"))
            expect(Permission.site(url)).toEqual(List.of(url));
        for (String url : List.of("https://*/x", "https://*.com/x", "https://opencode.ai@evil.com/x?y"))
            expect(Permission.site(url)).toEqual(List.of());
    }

    @Test
    @DisplayName("grants artifact_publish only through an allow that names it")
    void artifactPublishGrant() {
        Rule all = rule("*", "*", "allow");
        Rule named = rule("artifact_publish", "console:*", "allow");
        java.util.function.Function<List<Rule>, String> publish =
                rules -> Permission.evaluate("artifact_publish", "console:org_1:private", rules).effect();
        expect(publish.apply(List.of(all))).toBe("ask");
        expect(publish.apply(List.of(all, named))).toBe("allow");
        expect(publish.apply(List.of(named, rule("*", "*", "deny")))).toBe("deny");
        expect(publish.apply(List.of(named, rule("artifact_*", "*", "ask")))).toBe("ask");
        expect(Permission.evaluate("read", "src/index.ts", List.of(all)).effect()).toBe("allow");
    }

    @Test
    @DisplayName("leaves artifact_publish out of the rules a blanket allow scopes")
    void artifactPublishScoped() {
        Policy.Value policy = Policy.fromRules(List.of(rule("*", "console:*", "allow")));
        expect(Policy.scopedRules(policy, "artifact_publish")).toEqual(List.of());
        expect(Policy.relevant(policy, "artifact_publish")).toEqual(List.of());
        expect(Policy.scopedRules(policy, "read")).toHaveLength(1);
    }

    @Test
    @DisplayName("never reports an action as denied when evaluate leaves a resource reachable")
    void neverDeniedWhenReachable() {
        record Case(String action, String witness, List<List<Rule>> rulesets) {}
        List<Case> cases = List.of(
                new Case("skill", "any", List.of(List.of())),
                new Case("bash", "abc", List.of(List.of(rule("bash", "?", "deny")))),
                new Case("skill", "browser", List.of(List.of(rule("skill", "*", "deny"), rule("skill", "browser", "ask")))),
                new Case("bash", "abcde", List.of(List.of(rule("bash", "*", "deny"), rule("bash", "ab*", "allow"), rule("bash", "ab?", "deny")))),
                new Case("skill", "browser", List.of(
                        List.of(rule("skill", "*", "deny"), rule("skill", "browser", "deny")),
                        List.of(rule("skill", "browser", "allow")))));
        for (Case item : cases) {
            @SuppressWarnings("unchecked")
            List<Rule>[] sets = item.rulesets().toArray(new List[0]);
            expect(Permission.evaluate(item.action(), item.witness(), sets).effect()).not.toBe("deny");
            expect(Permission.isActionDenied(item.action(), sets)).toBeFalse();
        }
    }

    @Test
    @DisplayName("reports an action as denied when a blanket deny is only followed by narrow denies")
    void deniedWhenBlanketThenNarrow() {
        expect(Permission.isActionDenied("skill", List.of(rule("skill", "*", "deny"), rule("browser", "*", "deny"),
                rule("skill", "browser", "deny")))).toBeTrue();
        expect(Permission.isActionDenied("shell", List.of(rule("*", "*", "deny"), rule("shell", "git *", "deny")))).toBeTrue();
        expect(Permission.isActionDenied("skill", List.of(rule("skill", "browser", "allow"), rule("skill", "*", "deny")))).toBeTrue();
    }

    @Test
    @DisplayName("composes override and fallback with sound algebraic laws")
    void composesOverrideAndFallback() {
        Policy.Value base = Policy.fromRules(List.of(
                rule("read", "*", "ask"),
                rule("read", ".env", "deny"),
                rule("read", "README.md", "allow")));
        Policy.Value withSaved = Policy.fallback(base, Policy.fromRules(List.of(rule("read", "*", "allow"))));

        // fallback settles ask, never overrides deny or allow
        expect(Policy.evaluate(withSaved, "read", "src/index.ts", null).effect()).toBe("allow");
        expect(Policy.evaluate(withSaved, "read", ".env", null).effect()).toBe("deny");
        expect(Policy.evaluate(withSaved, "read", "README.md", null).effect()).toBe("allow");

        // evaluateAll follows the deny > ask > allow lattice
        expect(Policy.evaluateAll(base, "read", List.of("README.md", "src/index.ts"), null)).toBe("ask");
        expect(Policy.evaluateAll(base, "read", List.of("README.md", ".env"), null)).toBe("deny");
        expect(Policy.evaluateAll(withSaved, "read", List.of("README.md", "src/index.ts"), null)).toBe("allow");

        // fallback left/right identity & secondary denial reachability
        Policy.Value denyAll = Policy.fromRules(List.of(rule("*", "*", "deny")));
        expect(Policy.isActionDenied(Policy.fallback(Policy.empty, denyAll), "execute")).toBeTrue();
        expect(Policy.isActionDenied(
                Policy.fallback(Policy.fromRules(List.of(rule("read", ".env", "deny"))), denyAll), "read")).toBeTrue();

        // universal wildcards (**, * *) behave like *
        expect(Policy.isUniversalPattern("*")).toBeTrue();
        expect(Policy.isUniversalPattern("**")).toBeTrue();
        expect(Policy.isUniversalPattern("* *")).toBeTrue();
        expect(Policy.isUniversalPattern(" *")).toBeFalse();
        expect(Policy.isUniversalPattern("* **")).toBeFalse();
        expect(Policy.scopedRules(Policy.fromRules(List.of(rule("read", "**", "ask"))), "read")).toEqual(List.of());

        // hasDeny ignores overridden denies and unreachable fallback branches
        expect(Policy.hasDeny(Policy.fromRules(List.of(rule("*", "*", "deny"), rule("shell", "*", "allow"))), "shell")).toBeFalse();
        expect(Policy.hasDeny(Policy.fallback(
                Policy.fromRules(List.of(rule("shell", "*", "allow"))),
                Policy.fromRules(List.of(rule("shell", "*", "deny")))), "shell")).toBeFalse();

        // relevant does not put fallback.secondary after base, and scopedRules drops dead overridden scoped rules
        Policy.Value fallbackWithDeny = Policy.fallback(
                Policy.fromRules(List.of(rule("read", ".env", "deny"))),
                Policy.fromRules(List.of(rule("read", "*", "allow"))));
        expect(Permission.evaluate("read", ".env", Policy.relevant(fallbackWithDeny, "read")).effect()).toBe("deny");
        expect(Policy.scopedRules(Policy.fromRules(List.of(rule("read", ".env", "deny"), rule("read", "*", "ask"))), "read"))
                .toEqual(List.of());
    }

    @Test
    @DisplayName("matches Windows rule resources against slash-normalized file access resources")
    void windowsRuleResources() {
        List<Rule> rules = List.of(rule("external_directory", "C:\\Users\\x\\proj\\*", "allow"));
        expect(Permission.evaluate("external_directory", "C:/Users/x/proj/src/*", rules).effect()).toBe("allow");
        expect(Permission.evaluate("external_directory", "C:/Users/x/other/*", rules).effect()).toBe("ask");
    }

    @Test
    @DisplayName("matches machine paths with the same rules as local paths")
    void machinePaths() {
        expect(Permission.evaluate("read", "gpu:/work/a", allowRead("*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "gpu:/work/a", allowRead("**/work/*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "gpu:/work/a", allowRead("gpu:/work/*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "gpu:/work/a", allowRead("gpu:*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "cpu:/work/a", allowRead("gpu:/work/*")).effect()).toBe("ask");
        expect(Permission.evaluate("read", "/work/a", allowRead("gpu:/work/*")).effect()).toBe("ask");
        // The machine's name follows the same letter-case rule as the rest of a file rule.
        expect(Permission.evaluate("read", "gpu:/work/a", allowRead("GPU:/work/*")).effect())
                .toBe(isDarwinOrWindows() ? "allow" : "ask");
        // A bare deny still reaches every machine.
        expect(Permission.evaluate("edit", "gpu:/work/a", List.of(rule("*", "*", "deny"))).effect()).toBe("deny");
        // Local paths, drive letters included, match as before, and resources that are not files are untouched.
        expect(Permission.evaluate("read", "/work/a", allowRead("*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "C:/work/a", allowRead("*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "C:\\work\\a", allowRead("C:/work/*")).effect()).toBe("allow");
        expect(Permission.evaluate("read", "C:/work/a", allowRead("**/work/*")).effect()).toBe("allow");
        expect(Permission.evaluate("shell", "gpu:/bin/x", List.of(rule("shell", "*", "allow"))).effect()).toBe("allow");
    }

    static List<Rule> allowRead(String resource) {
        return List.of(rule("read", resource, "allow"));
    }

    @Test
    @DisplayName("matches file rules without case where file systems ignore it by default")
    void caseInsensitiveFileRules() {
        List<Rule> rules = List.of(
                rule("*", "*", "allow"),
                rule("edit", ".opencode/*", "ask"),
                rule("read", "*.env", "deny"),
                rule("shell", "git push*", "ask"));
        boolean files = isDarwinOrWindows();
        expect(Permission.evaluate("edit", ".OPENCODE/plugins/guard.ts", rules).effect()).toBe(files ? "ask" : "allow");
        expect(Permission.evaluate("read", "Secrets.ENV", rules).effect()).toBe(files ? "deny" : "allow");
        // Commands and other resources keep their case outside Windows.
        expect(Permission.evaluate("shell", "GIT PUSH origin dev", rules).effect()).toBe(
                isWindows() ? "ask" : "allow");
        expect(opencode.core.util.Wildcard.match(".OPENCODE/x", ".opencode/*", true)).toBeTrue();
        expect(opencode.core.util.Wildcard.match(".OPENCODE/x", ".opencode/*", false)).toBeFalse();
        expect(opencode.core.util.Wildcard.match(".OPENCODE/x", ".opencode/*")).toBe(isWindows());
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    static boolean isDarwinOrWindows() {
        String os = System.getProperty("os.name", "").toLowerCase();
        return os.startsWith("mac") || os.startsWith("windows");
    }

    @Test
    @DisplayName("matches a Windows machine's file rules without case on any server")
    void windowsMachineRules() {
        List<Rule> rules = List.of(
                rule("*", "*", "allow"),
                rule("read", "win:C:/Windows/*", "deny"),
                rule("read", "win://server/share/*", "deny"),
                rule("read", "gpu:/work/*", "deny"));
        expect(Permission.evaluate("read", "win:c:/windows/win.ini", rules).effect()).toBe("deny");
        expect(Permission.evaluate("read", "win://SERVER/Share/x", rules).effect()).toBe("deny");
        expect(Permission.evaluate("read", "win:\\\\SERVER\\Share\\x", rules).effect()).toBe("deny");
        // Local Windows paths match case-insensitively on any server platform.
        List<Rule> localWinRules = List.of(
                rule("*", "*", "allow"),
                rule("read", "C:/Users/Alice/*", "deny"),
                rule("read", "//server/share/*", "deny"));
        expect(Permission.evaluate("read", "c:/users/alice/secret.txt", localWinRules).effect()).toBe("deny");
        expect(Permission.evaluate("read", "C:\\USERS\\ALICE\\secret.txt", localWinRules).effect()).toBe("deny");
        expect(Permission.evaluate("read", "//SERVER/Share/x", localWinRules).effect()).toBe("deny");
        expect(Permission.evaluate("read", "\\\\SERVER\\Share\\x", localWinRules).effect()).toBe("deny");
        // A POSIX machine's paths keep their case where this server's files do.
        expect(Permission.evaluate("read", "gpu:/WORK/a", rules).effect())
                .toBe(isDarwinOrWindows() ? "deny" : "allow");
        // POSIX workspace sandboxes stay case-sensitive on every host; Windows sandboxes ignore case.
        for (String action : List.of("read", "edit", "external_directory")) {
            List<Rule> sandboxAllow = List.of(rule(action, "wrk_abc:/workspace/secret/*", "allow"));
            expect(Permission.evaluate(action, "wrk_abc:/workspace/secret/file", sandboxAllow).effect()).toBe("allow");
            expect(Permission.evaluate(action, "wrk_abc:/workspace/Secret/file", sandboxAllow).effect()).toBe("ask");
        }
        expect(Permission.evaluate("read", "wrk_abc:c:/windows/win.ini",
                List.of(rule("read", "wrk_abc:C:/Windows/*", "deny"))).effect()).toBe("deny");

        Policy.Value unprefixed = Policy.fromRules(List.of(rule("read", "src/secret.ts", "deny")));
        expect(List.of(
                Policy.evaluate(unprefixed, "read", "src/SECRET.ts", new Policy.EvaluateOptions(false, null)).effect(),
                Policy.evaluate(unprefixed, "read", "src/SECRET.ts", new Policy.EvaluateOptions(true, null)).effect()))
                .toEqual(List.of("ask", "deny"));

        Policy.Value machineRules = Policy.fromRules(List.of(
                rule("read", "mac:/Users/x/.ssh/*", "deny"),
                rule("read", "box:/work/src/*", "deny"),
                rule("read", "box:/work/src/public/*", "allow"),
                rule("read", "mac:v2/public/*", "allow")));
        Policy.EvaluateOptions machineOptions = new Policy.EvaluateOptions(false,
                machine -> "mac".equals(machine) ? Boolean.TRUE : "box".equals(machine) ? Boolean.FALSE : null);
        expect(List.of(
                Policy.evaluate(machineRules, "read", "mac:/Users/x/.SSH/id_rsa", machineOptions).effect(),
                Policy.evaluate(machineRules, "read", "box:/work/src/PUBLIC/secret.md", machineOptions).effect(),
                Policy.evaluate(machineRules, "read", "mac:v2/PUBLIC/secret.ts", machineOptions).effect()))
                .toEqual(List.of("deny", "deny", "ask"));
        expect(List.of(
                Policy.ignoresCase("read", "mac:*", machineOptions),
                Policy.ignoresCase("read", "box:*", machineOptions),
                Policy.ignoresCase("read", "unknown:/work/a", machineOptions)))
                .toEqual(List.of(true, false, false));
    }

    @Test
    @Disabled("needs: Machines.Service (machine add, connect, cut) with the machine-worker fixture, and Environment.workspace options; the rule half is Permission.MemoryMachines/evaluateOptions")
    @DisplayName("uses each paired machine's reported OS case-sensitivity across connects and transient disconnects")
    void machineCaseSensitivity() {}

    @Test
    @DisplayName("asks for machine-specific read rules")
    void askMachineRead() throws Exception {
        askMachine("read");
    }

    @Test
    @DisplayName("asks for machine-specific edit rules")
    void askMachineEdit() throws Exception {
        askMachine("edit");
    }

    @Test
    @DisplayName("asks for machine-specific external_directory rules")
    void askMachineExternal() throws Exception {
        askMachine("external_directory");
    }

    @Test
    @DisplayName("refuses machine-specific read rules")
    void refuseMachineRead() {
        refuseMachine("read");
    }

    @Test
    @DisplayName("refuses machine-specific edit rules")
    void refuseMachineEdit() {
        refuseMachine("edit");
    }

    @Test
    @DisplayName("refuses machine-specific external_directory rules")
    void refuseMachineExternal() {
        refuseMachine("external_directory");
    }

    /** Upstream {@code asks for machine-specific ${action} rules}. */
    void askMachine(String action) throws Exception {
        setRules(withDefaults(rule(action, "gpu:*", "ask")));
        CompletableFuture<Exit<Void, Object>> fiber = asyncAssert(engine.assertPermission(assertion("per_test", action, List.of("gpu:/work/a"))));
        waitUntil(() -> engine.list().size() == 1);
        opencode.schema.Permission.Request request = engine.list().get(0);
        expect(request.resources()).toEqual(List.of("gpu:/work/a"));
        expect(engine.list().size()).toBe(1);
        engine.replyNow(request.id(), "once", null);
        expect(fiber.get(5, TimeUnit.SECONDS)).toBeInstanceOf(Exit.Success.class);
    }

    /** Upstream {@code refuses machine-specific ${action} rules}. */
    void refuseMachine(String action) {
        setRules(withDefaults(rule(action, "gpu:*", "deny")));
        expect(T.fail(engine.assertPermission(assertion("per_test", action, List.of("gpu:/work/a")))))
                .toBeInstanceOf(Permission.BlockedError.class);
        expect(engine.list()).toEqual(List.of());
    }

    /** The default agent rules followed by {@code extra}, as upstream's {@code ...Agent.Info.default(...).permissions}. */
    static List<Rule> withDefaults(Rule... extra) {
        List<Rule> out = new ArrayList<>(AgentInfo.defaultFor("test").permissions());
        out.addAll(List.of(extra));
        return out;
    }

    @Test
    @DisplayName("applies default environment-file exceptions equally to local and machine paths")
    void defaultEnvironmentExceptions() {
        setRules(AgentInfo.defaultFor("test").permissions());
        for (String prefix : List.of("", "gpu:/work/")) {
            expect(T.run(engine.ask(assertion("per_test", "read", List.of(prefix + ".env.production")))))
                    .toEqual(new Permission.AskResult("per_test", "ask"));
            engine.replyNow("per_test", "once", null);
            expect(T.run(engine.ask(assertion("per_test", "read", List.of(prefix + ".env.example")))))
                    .toEqual(new Permission.AskResult("per_test", "allow"));
        }
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @DisplayName("preserves global edit asks and denies")
    void preserveGlobalEdit() throws Exception {
        preserveGlobal("edit", "gpu:/work/a");
    }

    @Test
    @DisplayName("preserves global shell asks and denies")
    void preserveGlobalShell() throws Exception {
        preserveGlobal("shell", "pwd");
    }

    /** Upstream {@code preserves global ${action} asks and denies}. */
    void preserveGlobal(String action, String resource) throws Exception {
        setRules(withDefaults(rule(action, "*", "ask")));
        CompletableFuture<Exit<Void, Object>> fiber = asyncAssert(engine.assertPermission(assertion("per_test", action, List.of(resource))));
        waitUntil(() -> engine.list().size() == 1);
        opencode.schema.Permission.Request request = engine.list().get(0);
        expect(request.action()).toBe(action);
        engine.replyNow(request.id(), "once", null);
        expect(fiber.get(5, TimeUnit.SECONDS)).toBeInstanceOf(Exit.Success.class);
        setRules(List.of(rule(action, "*", "deny")));
        expect(T.fail(engine.assertPermission(assertion("per_test", action, List.of(resource)))))
                .toBeInstanceOf(Permission.BlockedError.class);
    }

    @Test
    @DisplayName("applies saved broad approvals to machine paths with normal configured deny precedence")
    void savedMachineApprovals() {
        setRules(List.of(rule("read", "gpu:*", "ask")));
        saved.add("global", "read", List.of("*"));
        expect(T.run(engine.ask(assertion("per_test", "read", List.of("gpu:/work/a")))))
                .toEqual(new Permission.AskResult("per_test", "allow"));
        setRules(List.of(rule("read", "gpu:*", "deny")));
        expect(T.run(engine.ask(assertion("per_test", "read", List.of("gpu:/work/a")))))
                .toEqual(new Permission.AskResult("per_test", "deny"));
        expect(engine.list()).toEqual(List.of());
    }

    // ------------------------------------------------------------------ Permission service

    @Test
    @DisplayName("allows managed output reads without granting external directory access")
    void managedOutputReads() {
        setRules(List.of(rule("*", "*", "deny"), rule("read", "*", "allow")));
        expect(T.run(engine.ask(assertion("per_test", "read", List.of("tool_123"))))).toEqual(
                new Permission.AskResult("per_test", "allow"));
        expect(T.run(engine.ask(assertion("per_test", "external_directory", List.of("/tmp/tool-output/*"))))).toEqual(
                new Permission.AskResult("per_test", "deny"));
    }

    @Test
    @DisplayName("uses build permissions when the Session agent is omitted")
    void buildFallback() {
        sessions.put(SESSION, null, List.of());
        agents.put(AgentInfo.DEFAULT_ID, List.of(rule("custom", "*", "allow")));
        expect(T.run(engine.ask(assertion("per_test", "custom", List.of("*")))))
                .toEqual(new Permission.AskResult("per_test", "allow"));
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @DisplayName("denies omitted-agent permissions when no primary default agent exists")
    void deniesOmittedAgent() {
        sessions.put(SESSION, null, List.of());
        agents.remove("test");
        expect(T.run(engine.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "deny"));
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @DisplayName("returns the evaluated effect and only queues prompts")
    void returnsEvaluatedEffect() {
        setRules(List.of(rule("read", "*", "allow")));
        expect(T.run(engine.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "allow"));
        expect(engine.list()).toEqual(List.of());
        setRules(List.of(rule("read", "*", "deny")));
        expect(T.run(engine.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "deny"));
        expect(engine.list()).toEqual(List.of());
        setRules(List.of());
        expect(T.run(engine.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "ask"));
        expect(engine.get("per_test")).toBeDefined();
    }

    @Test
    @DisplayName("denies when Unattended is empty and an evaluate hook downgrades allow to ask")
    void unattendedDenies() {
        setRules(List.of(rule("read", "*", "allow")));
        Permission.Engine unattended = new Permission.Engine("global", sessions, agents, saved, null,
                event -> {
                    event.effect = "ask";
                    return event;
                }, () -> List.of(), null);
        Object error = T.fail(unattended.assertPermission(assertion()));
        expect(error).toBeInstanceOf(Permission.BlockedError.class);
    }

    @Test
    @DisplayName("evaluates against an explicit agent")
    void explicitAgent() {
        setRules(List.of(rule("read", "*", "allow")));
        agents.put("reviewer", List.of(rule("read", "*", "deny")));
        expect(T.run(engine.ask(assertion()))).toEqual(new Permission.AskResult("per_test", "allow"));
        expect(T.run(engine.ask(withSource("per_test", SESSION, null, null, "read", List.of("src/index.ts"), "reviewer"))))
                .toEqual(new Permission.AskResult("per_test", "deny"));
        agents.put("reviewer", List.of());
        expect(T.run(engine.ask(withSource("per_test", SESSION, null, null, "read", List.of("src/index.ts"), "reviewer"))))
                .toEqual(new Permission.AskResult("per_test", "ask"));
    }

    @Test
    @DisplayName("allows and denies from explicit rules without asking")
    void allowsAndDeniesWithoutAsking() {
        setRules(List.of(rule("read", "*", "allow")));
        T.run(engine.assertPermission(assertion()));
        setRules(List.of(rule("read", "*", "deny")));
        Object blocked = T.fail(engine.assertPermission(assertion()));
        expect(blocked).toBeInstanceOf(Permission.BlockedError.class);
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @DisplayName("checks for a deny without asking")
    void checksForDeny() {
        T.run(engine.assertNotDenied(assertion()));
        expect(engine.list()).toEqual(List.of());
        setRules(List.of(rule("read", "*", "deny")));
        expect(T.fail(engine.assertNotDenied(assertion()))).toBeInstanceOf(Permission.BlockedError.class);
    }

    @Test
    @DisplayName("reports whether a request is already allowed without asking")
    void reportsAllowed() {
        expect(T.run(engine.allows(assertion()))).toBeFalse();
        expect(engine.list()).toEqual(List.of());
        setRules(List.of(rule("read", "*", "allow")));
        expect(T.run(engine.allows(assertion()))).toBeTrue();
        setRules(List.of(rule("read", "*", "deny")));
        expect(T.run(engine.allows(assertion()))).toBeFalse();
    }

    @Test
    @DisplayName("lets an Allow always grant artifact_publish where a blanket allow doesn't")
    void artifactPublishAlways() {
        setRules(List.of(rule("*", "*", "allow")));
        Permission.AssertInput publish = assertion("per_test", "artifact_publish", List.of("console:org_1:private"));
        expect(T.run(engine.allows(publish))).toBeFalse();
        saved.add("global", "artifact_publish", List.of("console:org_1:private"));
        expect(T.run(engine.allows(publish))).toBeTrue();
    }

    @Test
    @DisplayName("evaluates bash with the normal configured-rule semantics")
    void bashSemantics() {
        setRules(List.of(rule("*", "*", "allow")));
        Permission.AssertInput bash = assertion("per_test", "bash", List.of("pwd"));
        expect(T.run(engine.ask(bash))).toEqual(new Permission.AskResult("per_test", "allow"));
        setRules(List.of());
        expect(T.run(engine.ask(bash))).toEqual(new Permission.AskResult("per_test", "ask"));
        expect(engine.get("per_test")).toBeDefined();
    }

    @Test
    @DisplayName("merges session rules after agent rules and before saved approvals")
    void mergesSessionRules() {
        setRules(List.of(rule("*", "*", "allow")));
        sessions.put(SESSION, "test", List.of(rule("edit", "/original/**", "deny")));
        expect(T.run(engine.ask(assertion("per_test", "edit", List.of("/original/src/index.ts")))))
                .toEqual(new Permission.AskResult("per_test", "deny"));

        setRules(List.of());
        saved.add("global", "bash", List.of("pwd"));
        sessions.put(SESSION, "test", List.of(rule("bash", "*", "deny")));
        expect(T.run(engine.ask(assertion("per_test", "bash", List.of("pwd")))))
                .toEqual(new Permission.AskResult("per_test", "deny"));
        sessions.put(SESSION, "test", List.of(rule("bash", "*", "ask")));
        expect(T.run(engine.ask(assertion("per_test", "bash", List.of("pwd")))))
                .toEqual(new Permission.AskResult("per_test", "allow"));
    }

    @Test
    @DisplayName("uses saved bash approvals while preserving configured deny precedence")
    void savedBashApprovals() {
        saved.add("global", "bash", List.of("pwd"));
        expect(T.run(engine.ask(assertion("per_test", "bash", List.of("pwd")))))
                .toEqual(new Permission.AskResult("per_test", "allow"));
        expect(engine.list()).toEqual(List.of());
        setRules(List.of(rule("bash", "*", "deny")));
        expect(T.run(engine.ask(assertion("per_test", "bash", List.of("pwd")))))
                .toEqual(new Permission.AskResult("per_test", "deny"));
    }

    @Test
    @DisplayName("resolves an asked permission once")
    void resolvesOnce() throws Exception {
        List<opencode.schema.Permission.Request> asked = new ArrayList<>();
        engine.setAsker(deferring(asked));
        CompletableFuture<Exit<Void, Object>> fiber = asyncAssert(engine.assertPermission(assertion()));
        waitUntil(() -> engine.list().size() == 1);
        opencode.schema.Permission.Request request = engine.list().get(0);
        expect(engine.list()).toEqual(List.of(request));
        expect(engine.forSession(SESSION)).toEqual(List.of(request));
        expect(engine.forSession("ses_other")).toEqual(List.of());
        expect(engine.get(request.id())).toEqual(request);
        engine.replyNow(request.id(), "once", null);
        expect(fiber.get(5, TimeUnit.SECONDS)).toBeInstanceOf(Exit.Success.class);
        expect(engine.list()).toEqual(List.of());
        expect(engine.get(request.id())).toBeNull();
    }

    @Test
    @DisplayName("shows a nested call's request on its parent's row until the scope closes")
    void nestedRows() throws Exception {
        Map<String, Object> source = Map.of("type", "tool", "messageID", "msg_test", "id", "call_child");
        try (AutoCloseable scope = engine.nested("call_child", "call_parent")) {
            engine.askQueued(withSource("per_nested", SESSION, "call_child", "msg_test", "read", List.of("src/index.ts"), null));
        }
        engine.askQueued(withSource("per_after", SESSION, "call_child", "msg_test", "read", List.of("src/index.ts"), null));
        expect(engine.get("per_nested").source()).toEqual(Map.of("type", "tool", "messageID", "msg_test", "id", "call_parent"));
        expect(engine.get("per_after").source()).toEqual(source);
    }

    @Test
    @DisplayName("shows a call nested two deep on the outermost call's row")
    void nestedTwoDeep() throws Exception {
        try (AutoCloseable outer = engine.nested("call_child", "call_parent");
                AutoCloseable inner = engine.nested("call_grandchild", "call_child")) {
            engine.askQueued(withSource("per_deep", SESSION, "call_grandchild", "msg_test", "read",
                    List.of("src/index.ts"), null));
        }
        expect(engine.get("per_deep").source()).toEqual(
                Map.of("type", "tool", "messageID", "msg_test", "id", "call_parent"));
    }

    @Test
    @DisplayName("drops undefined metadata values so pending requests encode as JSON")
    void dropsUndefinedMetadata() {
        Map<String, Object> trigger = new java.util.LinkedHashMap<>();
        trigger.put("type", "at");
        trigger.put("at", "2026-11-25T12:00:00.000Z");
        trigger.put("tz", null);
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put("root", "/project");
        metadata.put("path", null);
        metadata.put("hidden", null);
        metadata.put("limit", null);
        metadata.put("trigger", trigger);
        Permission.AssertInput input = new Permission.AssertInput(SESSION, "call", "glob", List.of("/project"),
                null, metadata, null, null, "per_test");
        T.run(engine.ask(input));
        opencode.schema.Permission.Request request = engine.get("per_test");
        expect(request.metadata()).toEqual(Map.of("root", "/project",
                "trigger", Map.of("type", "at", "at", "2026-11-25T12:00:00.000Z")));
        expect(engine.forSession(SESSION)).toEqual(List.of(request));
    }

    @Test
    @DisplayName("rejects a duplicate pending request ID without replacing the original")
    void rejectsDuplicate() {
        expect(T.run(engine.ask(assertion("per_duplicate", "read", List.of("src/index.ts")))))
                .toEqual(new Permission.AskResult("per_duplicate", "ask"));
        Object duplicate = T.fail(engine.ask(assertion("per_duplicate", "read", List.of("src/index.ts"))));
        expect(duplicate).toBeInstanceOf(Permission.AlreadyExistsError.class);
        expect(((Permission.AlreadyExistsError) duplicate).requestID()).toBe("per_duplicate");
        expect(engine.list().stream().map(r -> r.id()).toList()).toEqual(List.of("per_duplicate"));
        expect(engine.get("per_duplicate").id()).toBe("per_duplicate");
    }

    @Test
    @DisplayName("defects when an asked permission is declined")
    void defectsWhenDeclined() throws Exception {
        List<opencode.schema.Permission.Request> asked = new ArrayList<>();
        engine.setAsker(deferring(asked));
        CompletableFuture<Exit<Void, Object>> fiber = asyncAssert(engine.assertPermission(assertion()));
        waitUntil(() -> engine.list().size() == 1);
        engine.replyNow(engine.list().get(0).id(), "reject", null);
        Exit<Void, Object> exit = fiber.get(5, TimeUnit.SECONDS);
        expect(exit).toBeInstanceOf(Exit.Die.class);
        expect(((Exit.Die<Void, Object>) exit).defect()).toBeInstanceOf(Permission.DeclinedError.class);
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @DisplayName("rejects sibling requests in the same step and leaves another step's request pending")
    void rejectsSiblings() {
        Permission.AskResult first = T.run(engine.ask(withSource("per_first", SESSION, "call_first", "msg_one",
                "read", List.of("src/index.ts"), null)));
        T.run(engine.ask(withSource("per_sibling", SESSION, "call_sibling", "msg_one", "read", List.of("src/index.ts"), null)));
        Permission.AskResult other = T.run(engine.ask(withSource("per_other", SESSION, "call_other", "msg_two",
                "read", List.of("src/index.ts"), null)));
        T.run(engine.reply(first.id(), "reject", null));
        expect(engine.list().stream().map(r -> r.id()).toList()).toEqual(List.of(other.id()));
    }

    @Test
    @DisplayName("stores and removes saved resources for a project")
    void storesAndRemovesSaved() throws Exception {
        List<opencode.schema.Permission.Request> asked = new ArrayList<>();
        engine.setAsker(deferring(asked));
        CompletableFuture<Exit<Void, Object>> fiber = asyncAssert(engine.assertPermission(
                new Permission.AssertInput(SESSION, null, "read", List.of("src/index.ts"), List.of("src/*"), null,
                        null, null, "per_test")));
        waitUntil(() -> engine.list().size() == 1);
        engine.replyNow(engine.list().get(0).id(), "always", null);
        expect(fiber.get(5, TimeUnit.SECONDS)).toBeDefined();

        expect(saved.list("global")).toHaveLength(1);
        Saved.Info row = saved.list("global").get(0);
        expect(row.action()).toBe("read");
        expect(row.resource()).toBe("src/*");
        expect(row.projectID()).toBe("global");
        // The saved approval now allows the next request.
        expect(T.run(engine.ask(assertion("per_next", "read", List.of("src/next.ts"))))).toEqual(
                new Permission.AskResult("per_next", "allow"));
        saved.remove(row.id());
        expect(saved.list("global")).toEqual(List.of());
    }

    @Test
    @DisplayName("edits saved approvals and enforces the edited rule")
    void editsSaved() {
        saved.add("global", "read", List.of("src/*", "docs/*"));
        Saved.Info src = saved.list("global").stream().filter(item -> item.resource().equals("src/*")).findFirst().orElseThrow();

        Saved.Info edited = saved.update(src.id(), null, "src/allowed.ts");
        expect(edited).toEqual(new Saved.Info(src.id(), "global", "read", "src/allowed.ts"));
        expect(T.run(engine.ask(assertion("per_allowed", "read", List.of("src/allowed.ts"))))).toEqual(
                new Permission.AskResult("per_allowed", "allow"));
        expect(T.run(engine.ask(assertion("per_other", "read", List.of("src/other.ts"))))).toEqual(
                new Permission.AskResult("per_other", "ask"));

        Saved.UpdateError conflict = errorOf(() -> saved.update(src.id(), null, "docs/*"));
        expect(conflict._tag()).toBe("PermissionSaved.ConflictError");
        Saved.UpdateError missing = errorOf(() -> saved.update("psv_missing", "edit", null));
        expect(missing._tag()).toBe("PermissionSaved.NotFoundError");
    }

    /** The typed error a store call throws; fails the test if the call succeeds. */
    static Saved.UpdateError errorOf(Runnable call) {
        try {
            call.run();
        } catch (Saved.UpdateError error) {
            return error;
        }
        throw new AssertionError("expected a saved-permission error");
    }

    @Test
    @DisplayName("skips pending auto-approval after always for configured deny")
    void skipsAutoApprovalConfiguredDeny() {
        skipsAutoApproval("configured deny");
    }

    @Test
    @DisplayName("skips pending auto-approval after always for missing Session")
    void skipsAutoApprovalMissingSession() {
        skipsAutoApproval("missing Session");
    }

    private void skipsAutoApproval(String guard) {
        sessions.put(SESSION, "test", List.of());
        sessions.put("ses_other", "reviewer", List.of());
        agents.put("reviewer", List.of());
        // The selected request asks with a save pattern, so `always` on it saves a rule.
        engine.askQueued(new Permission.AssertInput(SESSION, null, "read", List.of("src/index.ts"), List.of("src/*"),
                null, null, null, "per_test"));
        engine.askQueued(withSource("per_other", "ses_other", null, null, "read", List.of("src/index.ts"), "reviewer"));
        if (guard.equals("configured deny")) agents.put("reviewer", List.of(rule("read", "*", "deny")));
        if (guard.equals("missing Session")) sessions.remove("ses_other");
        expect(engine.get("per_test")).toBeDefined();
        engine.replyNow("per_test", "always", null);
        expect(engine.list().stream().map(r -> r.id()).toList()).toEqual(List.of("per_other"));
        engine.replyNow("per_other", "reject", null);
        expect(engine.list()).toEqual(List.of());
    }

    @Test
    @Disabled("needs: shell scanner permission impact (shell parse and bash/shell command resources), owned by the shell port")
    @DisplayName("shell scanner permission impact")
    void shellScannerImpact() {}

    @Test
    @Disabled("needs: config policy statements (tool.use, experimental.tool.auto via setPolicies/ManagedPolicy), not ported; the hook seam is Permission.ToolAutoHook")
    @DisplayName("experimental.tool.auto deny requires a fresh decision and cannot be saved or auto-settled")
    void experimentalToolAuto() {}

    @Test
    @Disabled("needs: config policy statements (experimental.permission.save via setPolicies/ManagedPolicy), not ported; the hook seam is Permission.SaveHook")
    @DisplayName("experimental.permission.save deny blocks saving and saved replays without prompting allowed tools")
    void experimentalPermissionSave() {}
}
