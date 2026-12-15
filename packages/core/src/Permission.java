package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.core.permission.Policy;
import opencode.core.permission.Saved;
import opencode.schema.Permission.Rule;

/**
 * Port of core/src/permission.ts (namespace {@code Permission}).
 *
 * <p>Upstream reaches into sessions, agents, saved approvals, the bus, plugin hooks, managed policy and the
 * Location/machine services. Those are narrow interfaces here ({@link SessionRules}, {@link AgentRules},
 * {@link Saved.Store}, {@link Listener}, {@link Evaluator}; managed policy is absent), with in-memory implementations.
 * An "ask" goes to the {@link Asker}: an answer settles it (once / always / reject), a {@code null} answer defers it to
 * a later {@link Engine#reply} call, and with no Asker an "ask" denies.
 *
 * <p>The existing stand-in surface (the {@link Service} methods tools call, {@link AssertInput}, {@link BlockedError},
 * {@link #request}) is kept with the same signatures.
 */
public final class Permission {
    private Permission() {}

    // ------------------------------------------------------------------ schema-level names

    /** Upstream {@code Permission.Reply} literals. */
    public static final String ONCE = "once";
    public static final String ALWAYS = "always";
    public static final String REJECT = "reject";

    /** Upstream {@code Permission.Event} type names. */
    public static final String ASKED = "permission.asked";
    public static final String REPLIED = "permission.replied";

    /** Upstream {@code Permission.ID.create()}: a new {@code per_} request ID. */
    public static String newID() {
        return "per_" + UUID.randomUUID().toString().replace("-", "");
    }

    // ------------------------------------------------------------------ inputs and errors

    /**
     * Upstream {@code Permission.AssertInput}. {@code callID} is the tool call's ID (the source's {@code id});
     * {@code messageID}, {@code agent} and {@code id} are optional (null = undefined). The 6-argument constructor is the
     * stand-in shape the tools use.
     */
    public record AssertInput(String sessionID, String callID, String action, List<String> resources,
            List<String> save, Map<String, Object> metadata, String messageID, String agent, String id) {
        public AssertInput(String sessionID, String callID, String action, List<String> resources,
                List<String> save, Map<String, Object> metadata) {
            this(sessionID, callID, action, resources, save, metadata, null, null, null);
        }
    }

    /**
     * Upstream {@code Permission.BlockedError}: a denied request. {@code reason} is the policy's own text (null when the
     * stand-in is built without one); the message is the reason when present, else the generic upstream text.
     */
    public record BlockedError(List<Object> rules, String permission, List<String> resources, String reason)
            implements Tagged {
        public BlockedError(List<Object> rules, String permission, List<String> resources) {
            this(rules, permission, resources, null);
        }

        @Override
        public String _tag() {
            return "Permission.BlockedError";
        }

        public String message() {
            return reason != null ? reason : "Permission denied: " + permission;
        }
    }

    /** Upstream {@code Permission.DeclinedError}: the user declined; a defect (not a typed failure). */
    public static final class DeclinedError extends RuntimeException implements Tagged {
        public DeclinedError() {
            super("Permission declined");
        }

        @Override
        public String _tag() {
            return "Permission.DeclinedError";
        }
    }

    /** Upstream {@code Permission.CorrectedError}: declined with feedback; a typed failure the model can read. */
    public static final class CorrectedError extends RuntimeException implements Tagged {
        public final String feedback;

        public CorrectedError(String feedback) {
            super(feedback);
            this.feedback = feedback;
        }

        @Override
        public String _tag() {
            return "Permission.CorrectedError";
        }

        @Override
        public String getMessage() {
            return feedback;
        }
    }

    /** Upstream {@code Permission.NotFoundError}. */
    public record NotFoundError(String requestID) implements Tagged {
        @Override
        public String _tag() {
            return "Permission.NotFoundError";
        }
    }

    /** Upstream {@code Permission.AlreadyExistsError}. */
    public record AlreadyExistsError(String requestID) implements Tagged {
        @Override
        public String _tag() {
            return "Permission.AlreadyExistsError";
        }

        public String message() {
            return "Permission request already pending: " + requestID;
        }
    }

    /** Upstream {@code Permission.Error} is {@link BlockedError} or {@link CorrectedError}; carried as {@code Object}. */

    // ------------------------------------------------------------------ narrow dependency interfaces

    /** A session as the permission check reads it: its agent and its own rules. */
    public record SessionEntry(String agent, List<Rule> permissions) {}

    /** The session lookup upstream gets from the session store. Returns null when the session does not exist. */
    public interface SessionRules {
        SessionEntry get(String sessionID);
    }

    /** The agent lookup upstream gets from the agent service. Returns null when the agent is unknown or has no rules. */
    public interface AgentRules {
        List<Rule> permissions(String agentID);
    }

    /** One answer to an asked permission: once, always or reject, with optional feedback on reject. */
    public record Answer(String reply, String message) {}

    /**
     * The pluggable asker the CLI supplies. It is called once per "ask". It returns the answer, or {@code null} to
     * defer: the reply then arrives later through {@link Engine#reply}.
     */
    @FunctionalInterface
    public interface Asker {
        Answer ask(opencode.schema.Permission.Request request);
    }

    /** Receives the permission events (upstream {@code Bus.publish}): the event type name and its data. */
    @FunctionalInterface
    public interface Listener {
        void publish(String type, Object data);
    }

    /** The mutable event a {@link Evaluator} sees (upstream {@code permission.evaluate} hook payload). */
    public static final class EvaluateEvent {
        public String sessionID;
        public String agent;
        public String action;
        public List<String> resources;
        public Map<String, Object> metadata;
        public Map<String, Object> source;
        public String effect;
        public String message;
    }

    /** The upstream plugin {@code permission.evaluate} hook; the default is the identity. */
    @FunctionalInterface
    public interface Evaluator {
        EvaluateEvent evaluate(EvaluateEvent event);

        Evaluator NONE = event -> event;
    }

    /**
     * Upstream {@code Machines.Service.caseInsensitive}: whether a paired machine's file paths ignore case, as its
     * worker reported it. Returns null when the machine is unknown (upstream {@code undefined}).
     */
    @FunctionalInterface
    public interface Machines {
        Boolean caseInsensitive(String machine);
    }

    /**
     * In-memory {@link Machines}: each machine's reported OS case-sensitivity. A report is kept across disconnects, as
     * upstream keeps the value of a machine that drops its connection.
     */
    public static final class MemoryMachines implements Machines {
        private final Map<String, Boolean> rows = new HashMap<>();

        public synchronized MemoryMachines report(String machine, boolean caseInsensitive) {
            rows.put(machine, caseInsensitive);
            return this;
        }

        @Override
        public synchronized Boolean caseInsensitive(String machine) {
            return rows.get(machine);
        }
    }

    /**
     * Upstream {@code Permission.evaluateOptions}, narrowed: the Location's local case rule and the paired machines'
     * rule. Null when both are unset (upstream {@code undefined}).
     */
    public static Policy.EvaluateOptions evaluateOptions(Boolean caseInsensitive, Machines machines) {
        if (caseInsensitive == null && machines == null) return null;
        return new Policy.EvaluateOptions(caseInsensitive, machines == null ? null : machines::caseInsensitive);
    }

    /**
     * Upstream {@code experimental.tool.auto} plugin hook (a managed-policy statement in upstream): a request it returns
     * true for needs a fresh decision every time. It is asked, never saved, and never settled by saved approvals.
     */
    @FunctionalInterface
    public interface ToolAutoHook {
        boolean requiresFreshDecision(AssertInput input);
    }

    /**
     * Upstream {@code experimental.permission.save} plugin hook: a request it returns true for is not saved by "Allow
     * always", and saved approvals are not replayed for it.
     */
    @FunctionalInterface
    public interface SaveHook {
        boolean saveDenied(AssertInput input);
    }

    /** The result of {@link Service#ask}. */
    public record AskResult(String id, String effect) {}

    // ------------------------------------------------------------------ pure rule helpers

    private static final Pattern SITE = Pattern.compile("^https?://[^/\\\\?#@\\s*]+(?=[/\\\\?#]|\\z)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    /**
     * Upstream {@code Permission.site}: what "Allow always" saves for a web URL. The site ends where URL parsing ends it,
     * including at {@code \}. A URL with credentials or whitespace in its site saves only itself; a site with {@code *}
     * or {@code ?} gets no pattern.
     */
    public static List<String> site(String url) {
        Matcher m = SITE.matcher(url);
        if (m.find()) {
            String origin = m.group();
            return List.of(origin, origin + "/*");
        }
        return url.indexOf('*') >= 0 || url.indexOf('?') >= 0 ? List.of() : List.of(url);
    }

    /** Upstream {@code Permission.evaluate}: the rule that decides one resource across the given rulesets. */
    public static Rule evaluate(String action, String resource, List<Rule>... rulesets) {
        return Policy.evaluate(Policy.fromRules(rulesets), action, resource, null);
    }

    /** Upstream {@code Permission.isActionDenied}. */
    public static boolean isActionDenied(String action, List<Rule>... rulesets) {
        return Policy.isActionDenied(Policy.fromRules(rulesets), action);
    }

    // ------------------------------------------------------------------ service

    /** Narrow upstream {@code Permission.Service}. Tools use only {@link #assertPermission} and {@link #allows}. */
    public interface Service {
        /** Upstream {@code permission.assert(input)}: fails with {@link BlockedError} when denied. */
        Effect<Void, Object> assertPermission(AssertInput input);

        /** Upstream {@code permission.allows(input)}. */
        Effect<Boolean, Object> allows(AssertInput input);

        /** Upstream {@code permission.assertNotDenied(input)}. Default: not implemented by this Service. */
        default Effect<Void, Object> assertNotDenied(AssertInput input) {
            throw new UnsupportedOperationException("assertNotDenied: not implemented by this Permission.Service");
        }

        /** Upstream {@code permission.ask(input)}: evaluates and queues an ask without waiting. */
        default Effect<AskResult, Object> ask(AssertInput input) {
            throw new UnsupportedOperationException("ask: not implemented by this Permission.Service");
        }

        /** Upstream {@code permission.reply({ requestID, reply, message })}. */
        default Effect<Void, Object> reply(String requestID, String reply, String message) {
            throw new UnsupportedOperationException("reply: not implemented by this Permission.Service");
        }
    }

    /** Upstream {@code Permission.invocation(context)} plus the request fields, as a stand-in {@link AssertInput}. */
    public static AssertInput request(FileAccess.Invocation context, String action, List<String> resources,
            List<String> save, Map<String, Object> metadata) {
        return new AssertInput(context.sessionID(), context.callID(), action, resources, save, metadata,
                context.messageID(), context.agent(), null);
    }

    /** The "nobody is present to give it" message for an ask that cannot be answered. */
    static String unanswerable(String action) {
        return "Permission " + action + " needs approval, and nobody is present to give it";
    }

    /**
     * The permission engine: upstream {@code Permission.layer}, with the narrow dependencies above. Construct it with
     * the in-memory stores or your own; set the Asker with {@link #setAsker}.
     */
    public static final class Engine implements Service {
        private final String projectID;
        private final SessionRules sessions;
        private final AgentRules agents;
        private final Saved.Store saved;
        private final Listener events;
        private final Evaluator hooks;
        private final Supplier<List<Rule>> unattended;
        private volatile Asker asker;
        private volatile Policy.EvaluateOptions options;
        private volatile ToolAutoHook toolAuto;
        private volatile SaveHook saveHook;
        private final Map<String, Pending> pending = new LinkedHashMap<>();
        private final Map<String, String> parents = new HashMap<>();
        private boolean closed;

        /** A pending request: the request, its agent, and the future the reply completes. */
        private static final class Pending {
            final opencode.schema.Permission.Request request;
            final String agent;
            final CompletableFuture<Void> deferred = new CompletableFuture<>();

            Pending(opencode.schema.Permission.Request request, String agent) {
                this.request = request;
                this.agent = agent;
            }
        }

        public Engine(String projectID, SessionRules sessions, AgentRules agents, Saved.Store saved, Listener events,
                Evaluator hooks, Supplier<List<Rule>> unattended, Asker asker) {
            this.projectID = projectID;
            this.sessions = sessions;
            this.agents = agents;
            this.saved = saved;
            this.events = events == null ? (type, data) -> {} : events;
            this.hooks = hooks == null ? Evaluator.NONE : hooks;
            this.unattended = unattended == null ? () -> null : unattended;
            this.asker = asker;
        }

        /** Engine over the in-memory stores, with no Asker (every ask denies) and no hooks. */
        public static Engine inMemory(String projectID, MemorySessions sessions, MemoryAgents agents) {
            return new Engine(projectID, sessions, agents, new Saved.Memory(), null, null, null, null);
        }

        public void setAsker(Asker asker) {
            this.asker = asker;
        }

        /** Case options for every evaluation (see {@link #evaluateOptions}); null keeps the host-OS defaults. */
        public void setEvaluateOptions(Policy.EvaluateOptions options) {
            this.options = options;
        }

        /** The optional {@code experimental.tool.auto} hook; null = none. */
        public void setToolAutoHook(ToolAutoHook hook) {
            this.toolAuto = hook;
        }

        /** The optional {@code experimental.permission.save} hook; null = none. */
        public void setSaveHook(SaveHook hook) {
            this.saveHook = hook;
        }

        /** Upstream {@code close}: rejects every pending request with {@link DeclinedError}. */
        public synchronized void close() {
            closed = true;
            for (Pending item : new ArrayList<>(pending.values())) {
                events.publish(REPLIED, new Replied(item.request.sessionID(), item.request.id(), REJECT));
                item.deferred.completeExceptionally(new DeclinedError());
            }
            pending.clear();
        }

        /** Upstream {@code Permission.Replied} payload. */
        public record Replied(String sessionID, String requestID, String reply) {}

        /** Upstream {@code nested(call, parent)}: until the returned scope closes, requests from {@code call} show on {@code parent}. */
        public AutoCloseable nested(String call, String parent) {
            synchronized (this) {
                parents.put(call, parents.getOrDefault(parent, parent));
            }
            return () -> {
                synchronized (this) {
                    parents.remove(call);
                }
            };
        }

        private Map<String, Object> row(Map<String, Object> source) {
            if (source == null) return null;
            Object id = source.get("id");
            String parent = id instanceof String s ? parents.get(s) : null;
            if (parent == null) return source;
            Map<String, Object> copy = new LinkedHashMap<>(source);
            copy.put("id", parent);
            return copy;
        }

        private static Map<String, Object> sourceOf(AssertInput input) {
            if (input.messageID() == null && input.callID() == null) return null;
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("type", "tool");
            source.put("messageID", input.messageID());
            source.put("id", input.callID());
            return source;
        }

        /**
         * Upstream {@code evaluateInput}: the decision for an input, with the policy that produced it. {@code required}
         * marks an ask that must be answered by a person: it is never saved or auto-settled (upstream metadata
         * {@code required: true}).
         */
        private record Evaluation(String effect, String message, Policy.Value policy, List<String> save, boolean required) {
            Evaluation(String effect, String message, Policy.Value policy, List<String> save) {
                this(effect, message, policy, save, false);
            }
        }

        private Policy.Value configured(String sessionID, String agentID) {
            SessionEntry session = sessions.get(sessionID);
            if (session == null) throw new Eff.Failed(new SessionNotFound(sessionID));
            // A Session without an agent uses the primary default agent (upstream resolve(undefined)).
            String agent = agentID != null ? agentID : session.agent() != null ? session.agent() : AgentInfo.DEFAULT_ID;
            List<Rule> agentRules = agent == null ? null : agents.permissions(agent);
            List<Rule> base = agentRules != null ? agentRules : List.of(new Rule("*", "*", "deny"));
            List<Rule> own = session.permissions() != null ? session.permissions() : List.of();
            return Policy.fromRules(base, own);
        }

        private Policy.Value savedPolicy() {
            List<Rule> rules = new ArrayList<>();
            for (Saved.Info item : saved.list(projectID)) rules.add(new Rule(item.action(), item.resource(), "allow"));
            return Policy.fromRules(rules);
        }

        /** Thrown inside the engine for a missing Session; callers that tolerate it catch this. */
        public static final class SessionNotFound extends RuntimeException implements Tagged {
            public final String sessionID;

            SessionNotFound(String sessionID) {
                super("Session not found: " + sessionID);
                this.sessionID = sessionID;
            }

            @Override
            public String _tag() {
                return "Session.NotFoundError";
            }
        }

        private Evaluation evaluateInput(AssertInput input) {
            Policy.EvaluateOptions opts = options;
            Policy.Value base = configured(input.sessionID(), input.agent());
            List<String> resources = input.resources();
            if (Policy.evaluateAll(base, input.action(), resources, opts).equals("deny"))
                return new Evaluation("deny", null, base, null);
            // experimental.tool.auto: the request needs a fresh decision; it is asked and never saved or settled by saved approvals.
            boolean autoAsk = toolAuto != null && toolAuto.requiresFreshDecision(input);
            // experimental.permission.save: no saving, and no saved approvals replayed for this request.
            boolean saveDenied = saveHook != null && saveHook.saveDenied(input);
            Policy.Value effective = saveDenied ? base : Policy.fallback(base, savedPolicy());
            String effect = Policy.evaluateAll(effective, input.action(), resources, opts);
            EvaluateEvent event = new EvaluateEvent();
            event.sessionID = input.sessionID();
            event.agent = input.agent();
            event.action = input.action();
            event.resources = resources;
            event.metadata = input.metadata();
            event.source = row(sourceOf(input));
            event.effect = effect;
            event = hooks.evaluate(event);
            List<String> save = saveDenied ? null : input.save();
            List<Rule> unattendedRules = unattended.get();
            if (autoAsk && !"deny".equals(event.effect)) {
                if (unattendedRules == null) return new Evaluation("ask", event.message, effective, null, true);
                return new Evaluation("deny", unanswerable(input.action()), effective, null);
            }
            if (!"ask".equals(event.effect) || unattendedRules == null) {
                return new Evaluation(event.effect, event.message, effective, save);
            }
            // An evaluate hook downgraded allow to ask: unattended rules must explicitly allow the request.
            Policy.Value settled = "ask".equals(effect)
                    ? Policy.override(effective, unattendedRules)
                    : Policy.fromRules(unattendedRules);
            if (("ask".equals(effect) || !resources.isEmpty())
                    && Policy.evaluateAll(settled, input.action(), resources, opts).equals("allow"))
                return new Evaluation("allow", null, effective, null);
            return new Evaluation("deny", unanswerable(input.action()), effective, null);
        }

        private static BlockedError blocked(AssertInput input, Evaluation result) {
            return new BlockedError(new ArrayList<>(Policy.relevant(result.policy(), input.action())),
                    input.action(), input.resources(), result.message());
        }

        private static Map<String, Object> withoutNulls(Map<String, Object> record) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : record.entrySet()) {
                Object value = entry.getValue();
                if (value == null) continue;
                out.put(entry.getKey(), value instanceof Map<?, ?> nested
                        ? withoutNulls(castMap(nested)) : value);
            }
            return out;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> castMap(Map<?, ?> map) {
            return (Map<String, Object>) map;
        }

        private opencode.schema.Permission.Request request(AssertInput input, Evaluation result) {
            Map<String, Object> base = input.metadata() == null ? null : withoutNulls(input.metadata());
            if (result.required()) {
                // Upstream: a required ask carries metadata.required = true.
                base = new LinkedHashMap<>(base == null ? Map.of() : base);
                base.put("required", true);
            }
            return new opencode.schema.Permission.Request(
                    input.id() != null ? input.id() : newID(),
                    input.sessionID(),
                    input.action(),
                    input.resources(),
                    result.save(),
                    base,
                    sourceRow(input),
                    result.message());
        }

        private Rec sourceRow(AssertInput input) {
            Map<String, Object> source = row(sourceOf(input));
            if (source == null) return null;
            return new Rec(source);
        }

        private synchronized Pending create(opencode.schema.Permission.Request request, String agent) {
            Pending item = new Pending(request, agent);
            if (closed) {
                item.deferred.completeExceptionally(new DeclinedError());
                return item;
            }
            if (pending.containsKey(request.id())) throw new Eff.Failed(new AlreadyExistsError(request.id()));
            pending.put(request.id(), item);
            events.publish(ASKED, request);
            return item;
        }

        /** Upstream {@code ask}: evaluates; an ask is queued (see {@link #reply}) and reported with effect "ask". */
        public synchronized AskResult askQueued(AssertInput input) {
            String id = input.id() != null ? input.id() : newID();
            if (closed) return new AskResult(id, "deny");
            Evaluation result = evaluateInput(input);
            // With no Asker an ask cannot be answered, so it denies and nothing is queued.
            if ("ask".equals(result.effect()) && asker == null) return new AskResult(id, "deny");
            opencode.schema.Permission.Request value = request(withId(input, id), result);
            if ("ask".equals(result.effect())) create(value, input.agent());
            return new AskResult(value.id(), result.effect());
        }

        private static AssertInput withId(AssertInput input, String id) {
            return new AssertInput(input.sessionID(), input.callID(), input.action(), input.resources(), input.save(),
                    input.metadata(), input.messageID(), input.agent(), id);
        }

        @Override
        public Effect<AskResult, Object> ask(AssertInput input) {
            return Eff.fn(() -> askQueued(input));
        }

        @Override
        public Effect<Void, Object> assertPermission(AssertInput input) {
            return Eff.fn(() -> {
                assertNow(input);
                return null;
            });
        }

        private void assertNow(AssertInput input) {
            if (closed) throw new DeclinedError();
            Evaluation result = evaluateInput(input);
            if ("deny".equals(result.effect())) throw new Eff.Failed(blocked(input, result));
            if ("allow".equals(result.effect())) return;
            String id = input.id() != null ? input.id() : newID();
            AssertInput withId = withId(input, id);
            Pending item = create(request(withId, result), input.agent());
            Asker current = asker;
            if (current == null) {
                // No Asker: an ask cannot be answered, so it denies.
                synchronized (this) {
                    pending.remove(id);
                }
                item.deferred.complete(null);
                throw new Eff.Failed(new BlockedError(new ArrayList<>(Policy.relevant(result.policy(), input.action())),
                        input.action(), input.resources(), unanswerable(input.action())));
            }
            Answer answer = current.ask(item.request);
            if (answer != null) {
                try {
                    replyNow(id, answer.reply(), answer.message());
                } catch (NotFound ignored) {
                    // Already settled by a concurrent reply.
                }
            }
            try {
                item.deferred.get();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof DeclinedError declined) throw declined;
                if (cause instanceof CorrectedError corrected) throw new Eff.Failed(corrected);
                throw new IllegalStateException(cause);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } finally {
                synchronized (this) {
                    pending.remove(id);
                }
            }
        }

        /** Thrown by {@link #replyNow} for an unknown request. */
        public static final class NotFound extends RuntimeException {
            NotFound(String id) {
                super("Permission request not found: " + id);
            }
        }

        @Override
        public Effect<Boolean, Object> allows(AssertInput input) {
            return Eff.fn(() -> {
                if (closed) return false;
                return "allow".equals(evaluateInput(input).effect());
            });
        }

        @Override
        public Effect<Void, Object> assertNotDenied(AssertInput input) {
            return Eff.fn(() -> {
                Evaluation result = evaluateInput(input);
                if (!"deny".equals(result.effect())) return null;
                throw new Eff.Failed(blocked(input, result));
            });
        }

        @Override
        public Effect<Void, Object> reply(String requestID, String reply, String message) {
            return Eff.fn(() -> {
                replyNow(requestID, reply, message);
                return null;
            });
        }

        /** Upstream {@code reply}: settles a pending request; "reject" also rejects its same-message siblings. */
        public synchronized void replyNow(String requestID, String reply, String message) {
            Pending existing = pending.get(requestID);
            if (existing == null) throw new NotFound(requestID);
            events.publish(REPLIED, new Replied(existing.request.sessionID(), existing.request.id(), reply));
            if (REJECT.equals(reply)) {
                failDeferred(existing, message);
                pending.remove(requestID);
                for (Map.Entry<String, Pending> entry : new ArrayList<>(pending.entrySet())) {
                    Pending item = entry.getValue();
                    if (!item.request.sessionID().equals(existing.request.sessionID())) continue;
                    if (!java.util.Objects.equals(messageID(item), messageID(existing))) continue;
                    events.publish(REPLIED, new Replied(item.request.sessionID(), item.request.id(), REJECT));
                    failDeferred(item, message);
                    pending.remove(entry.getKey());
                }
                return;
            }
            if (ALWAYS.equals(reply) && existing.request.save() != null && !existing.request.save().isEmpty()) {
                saved.add(projectID, existing.request.action(), existing.request.save());
            }
            existing.deferred.complete(null);
            pending.remove(requestID);
            if (!ALWAYS.equals(reply) || existing.request.save() == null || existing.request.save().isEmpty()) return;

            for (Map.Entry<String, Pending> entry : new ArrayList<>(pending.entrySet())) {
                Pending item = entry.getValue();
                if (item.request.metadata() != null && Boolean.TRUE.equals(item.request.metadata().get("required")))
                    continue;
                Evaluation result;
                try {
                    result = evaluateInput(withAgent(item));
                } catch (Eff.Failed failed) {
                    // A Session that no longer exists cannot auto-approve (upstream catches NotFoundError).
                    if (failed.error() instanceof SessionNotFound) continue;
                    throw failed;
                }
                if (!"allow".equals(result.effect())) continue;
                events.publish(REPLIED, new Replied(item.request.sessionID(), item.request.id(), ALWAYS));
                item.deferred.complete(null);
                pending.remove(entry.getKey());
            }
        }

        private static String messageID(Pending item) {
            Rec source = item.request.source();
            return source == null ? null : (String) source.get("messageID");
        }

        private static void failDeferred(Pending item, String message) {
            item.deferred.completeExceptionally(
                    message != null ? new CorrectedError(message) : new DeclinedError());
        }

        private static AssertInput withAgent(Pending item) {
            opencode.schema.Permission.Request r = item.request;
            Rec source = r.source();
            return new AssertInput(r.sessionID(), source == null ? null : (String) source.get("id"), r.action(),
                    r.resources(), r.save(), r.metadata(),
                    source == null ? null : (String) source.get("messageID"), item.agent, r.id());
        }

        /** Upstream {@code list}. */
        public synchronized List<opencode.schema.Permission.Request> list() {
            List<opencode.schema.Permission.Request> out = new ArrayList<>();
            for (Pending item : pending.values()) out.add(item.request);
            return out;
        }

        /** Upstream {@code get(id)}: null when no such request is pending. */
        public synchronized opencode.schema.Permission.Request get(String id) {
            Pending item = pending.get(id);
            return item == null ? null : item.request;
        }

        /** Upstream {@code forSession(sessionID)}. */
        public synchronized List<opencode.schema.Permission.Request> forSession(String sessionID) {
            List<opencode.schema.Permission.Request> out = new ArrayList<>();
            for (Pending item : pending.values()) {
                if (item.request.sessionID().equals(sessionID)) out.add(item.request);
            }
            return out;
        }
    }

    /** In-memory session table for tests and CLI wiring. */
    public static final class MemorySessions implements SessionRules {
        private final Map<String, SessionEntry> rows = new HashMap<>();

        public MemorySessions put(String sessionID, String agent, List<Rule> permissions) {
            rows.put(sessionID, new SessionEntry(agent, permissions));
            return this;
        }

        public MemorySessions remove(String sessionID) {
            rows.remove(sessionID);
            return this;
        }

        @Override
        public SessionEntry get(String sessionID) {
            return rows.get(sessionID);
        }
    }

    /** In-memory agent rules for tests and CLI wiring. */
    public static final class MemoryAgents implements AgentRules {
        private final Map<String, List<Rule>> rows = new HashMap<>();

        public MemoryAgents put(String agentID, List<Rule> permissions) {
            rows.put(agentID, permissions);
            return this;
        }

        public MemoryAgents remove(String agentID) {
            rows.remove(agentID);
            return this;
        }

        @Override
        public List<Rule> permissions(String agentID) {
            return rows.get(agentID);
        }
    }
}
