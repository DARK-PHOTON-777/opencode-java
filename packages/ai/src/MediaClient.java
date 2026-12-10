package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import java.util.List;
import java.util.function.Function;
import opencode.ai.route.Media.InlineRoute;
import opencode.ai.route.Media.QueuedRoute;
import opencode.ai.route.Media.StreamRoute;
import opencode.ai.route.Media;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;

/**
 * Port of media-client.ts ({@code export * as MediaClient}): one modality's operations over an executor, dispatching
 * each request on its route's kind.
 *
 * <p>The route is one of the three records of {@code route/Media}: {@link InlineRoute} (one request, one response),
 * {@link QueuedRoute} (submit, then poll by job ID) or {@link StreamRoute} (events). Upstream's {@code kind} string is
 * the record type here.
 */
public final class MediaClient {
    private MediaClient() {}

    /** A media request: its model's API runs it, with the caller's key. */
    public interface ModelRequest<R extends Media.MediaRequest<R>> extends Media.MediaRequest<R> {
        Object apiKey();
    }

    /** {@code start}, {@code status}, {@code result} and {@code cancel} fail with UnsupportedOperation on non-queued routes. */
    public interface Interface<Req extends ModelRequest<Req>, Event, Response> {
        Effect<Response, AIError> generate(Req request, Generation.AwaitOptions options);

        Stream<Object, AIError> stream(Req request, Generation.AwaitOptions options);

        Effect<Generation.Job, AIError> start(Req request);

        Effect<Generation.Status, AIError> status(Model model, String id, Generation.JobOptions options);

        Effect<Response, AIError> result(Model model, String id, Generation.JobOptions options);

        Effect<Void, AIError> cancel(Model model, String id, Generation.JobOptions options);
    }

    /** What one modality supplies: its name, and how a response and a finished event stream convert. */
    public record Input<Event, Response>(
            String modality,
            /** A completed response expanded into the streaming event shape. */
            Function<Response, List<Event>> responseEvents,
            /** A finished event stream folded into its response, for streamed APIs. */
            Function<List<Event>, Effect<Response, AIError>> collect) {}

    /** {@code modality.operation} on a route that is not queued. */
    public static AIError notQueued(String modality, String provider, String routeId, String operation) {
        return new AIError(new Errors.UnsupportedOperationError(
                provider + "/" + routeId + " is not a queued route; use generate or stream",
                null,
                null,
                null,
                modality + "." + operation,
                provider,
                routeId));
    }

    private static String generation(String modality) {
        String article = modality.matches("^[aeiou].*") ? "an" : "a";
        return article + " " + modality + " generation";
    }

    /** One modality's operations over an executor, dispatching each request on its route's kind. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <Req extends ModelRequest<Req>, Event, Response> Interface<Req, Event, Response> operations(
            Media.Execute execute, Input<Event, Response> input) {
        return new Interface<>() {
            private Object routeFor(Model model, Object apiKey) {
                return MediaModel.routeOf(model, (Function) input.collect(), apiKey);
            }

            private Effect<Generation.Started<Response>, AIError> startOf(Req request) {
                Object route = routeFor(request.model(), request.apiKey());
                if (route instanceof QueuedRoute q) return (Effect) q.start().apply(request, execute);
                return Effect.fail(notQueued(input.modality(), providerOf(route), idOf(route), "start"));
            }

            private Effect<Generation.Route, AIError> attach(Model model, String id, String operation, Object apiKey) {
                Object route = routeFor(model, apiKey);
                if (route instanceof QueuedRoute q) return (Effect) q.attach().apply(model, id, execute);
                return Effect.fail(notQueued(input.modality(), providerOf(route), idOf(route), operation));
            }

            @Override
            public Effect<Response, AIError> generate(Req request, Generation.AwaitOptions options) {
                Object route = routeFor(request.model(), request.apiKey());
                if (route instanceof InlineRoute r) return (Effect) r.generate().apply(request, execute);
                if (route instanceof StreamRoute r) return (Effect) r.generate().apply(request, execute);
                return startOf(request).flatMap(started -> (Effect) Generation.wait(started, options));
            }

            @Override
            public Stream<Object, AIError> stream(Req request, Generation.AwaitOptions options) {
                Object route = routeFor(request.model(), request.apiKey());
                if (route instanceof StreamRoute r) return (Stream) r.stream().apply(request, execute);
                if (route instanceof QueuedRoute) {
                    return Stream.unwrap(startOf(request).map(started ->
                            Generation.resultEvents(started, input.responseEvents(), options)));
                }
                return Stream.fromIterableEffect(generate(request, options).map(input.responseEvents()));
            }

            @Override
            public Effect<Generation.Job, AIError> start(Req request) {
                return startOf(request).map(started -> new Generation.Job(started.id()));
            }

            @Override
            public Effect<Generation.Status, AIError> status(Model model, String id, Generation.JobOptions options) {
                return attach(model, id, "status", options == null ? null : options.apiKey())
                        .flatMap(route -> (Effect) route.status());
            }

            @Override
            public Effect<Response, AIError> result(Model model, String id, Generation.JobOptions options) {
                return attach(model, id, "result", options == null ? null : options.apiKey())
                        .flatMap(route -> (Effect) route.result());
            }

            @Override
            public Effect<Void, AIError> cancel(Model model, String id, Generation.JobOptions options) {
                return attach(model, id, "cancel", options == null ? null : options.apiKey())
                        .flatMap(route -> {
                            if (route.cancel() != null) return (Effect) route.cancel();
                            return Effect.fail(new AIError(new Errors.UnsupportedOperationError(
                                    model.provider() + "/" + model.id() + " has no way to cancel " + generation(input.modality()),
                                    null,
                                    null,
                                    null,
                                    input.modality() + ".cancel",
                                    model.provider(),
                                    model.id())));
                        });
            }
        };
    }

    private static String providerOf(Object route) {
        return route instanceof InlineRoute r ? r.provider() : route instanceof QueuedRoute q ? q.provider()
                : route instanceof StreamRoute s ? s.provider() : null;
    }

    private static String idOf(Object route) {
        return route instanceof InlineRoute r ? r.id() : route instanceof QueuedRoute q ? q.id()
                : route instanceof StreamRoute s ? s.id() : null;
    }
}
