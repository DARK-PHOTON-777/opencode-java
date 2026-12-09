package opencode.ai;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Layer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import opencode.ai.Image.ImageEvent;
import opencode.ai.Image.ImageRequest;
import opencode.ai.Image.ImageFinish;
import opencode.ai.Image.ImageOutput;
import opencode.ai.Image.ImageResponse;
import opencode.ai.Speech.SpeechEvent;
import opencode.ai.Speech.SpeechRequest;
import opencode.ai.Speech.SpeechFinishEvent;
import opencode.ai.Speech.SpeechResponse;
import opencode.ai.Speech.SpeechTimestampsEvent;
import opencode.ai.Transcription.TranscriptionEvent;
import opencode.ai.Transcription.TranscriptionRequest;
import opencode.ai.Transcription.TranscriptionFinish;
import opencode.ai.Transcription.TranscriptionResponse;
import opencode.ai.Video.VideoEvent;
import opencode.ai.Video.VideoRequest;
import opencode.ai.Video.VideoFinish;
import opencode.ai.Video.VideoOutput;
import opencode.ai.Video.VideoResponse;
import opencode.ai.route.Client;
import opencode.ai.route.Executor;
import opencode.ai.route.ExecutorService;
import opencode.ai.schema.Errors.AIError;

/**
 * Upstream {@code ai.ts} (namespace {@code AI}): the layers that provide the {@code AI} service over the request executor,
 * and the middleware and TLS helpers that wrap it.
 *
 * <p>{@code Service} is the tag ({@link AIService#TAG}). The success type of {@link #fetchLayer()} is
 * {@link AIService.Interface} ({@code Services}).
 */
public final class AI {
    private AI() {}

    /** The {@code AI} service tag (upstream {@code Service = AIService}). */
    public static final Context.Key<AIService.Interface> Service = AIService.TAG;

    /**
     * {@code AI} over the HTTP client in context. {@code url} asset downloads and Realtime use that client too (upstream
     * {@code layer}). The executor is the one {@link Executor#current()} returns; the HTTP context is the ambient context.
     */
    public static Layer<AIService.Interface> layer() {
        return Layer.effect(AIService.TAG, Eff.gen(() -> {
            ExecutorService.Interface executor = Executor.current();
            Context http = Eff.await(Effect.<Object>context());
            opencode.ai.route.Media.Execute media = (opencode.ai.route.Media.Execute) executor;
            return new AIService.Interface(
                    Client.textOperations(executor),
                    MediaClient.<ImageRequest, ImageEvent, ImageResponse>operations(media, imageInput()),
                    MediaClient.<VideoRequest, VideoEvent, VideoResponse>operations(media, videoInput()),
                    MediaClient.<SpeechRequest, SpeechEvent, SpeechResponse>operations(media, speechInput()),
                    MediaClient.<TranscriptionRequest, TranscriptionEvent, TranscriptionResponse>operations(media, transcriptionInput()),
                    DecisionClient.make(executor, http),
                    EmbeddingClient.make(executor));
        }));
    }

    // ------------------------------------------------------------------
    // per-modality inputs: what each modality's responses expand to, and how its streams collect
    // ------------------------------------------------------------------

    /** Upstream image {@code responseEvents}: each image in order, then the finish marker. */
    static MediaClient.Input<ImageEvent, ImageResponse> imageInput() {
        return new MediaClient.Input<>("image", AI::imageEvents, Image::collectImageResponse);
    }

    static List<ImageEvent> imageEvents(ImageResponse response) {
        List<ImageEvent> events = new ArrayList<>();
        for (int index = 0; index < response.images().size(); index++) {
            events.add(new ImageOutput(index, response.images().get(index)));
        }
        events.add(new ImageFinish(response.usage(), response.native_()));
        return events;
    }

    /** Upstream video {@code responseEvents}; every video API is queued, so no stream is ever collected. */
    static MediaClient.Input<VideoEvent, VideoResponse> videoInput() {
        return new MediaClient.Input<>("video", AI::videoEvents,
                events -> Effect.die(new IllegalStateException("Video APIs do not stream")));
    }

    static List<VideoEvent> videoEvents(VideoResponse response) {
        List<VideoEvent> events = new ArrayList<>();
        for (int index = 0; index < response.videos().size(); index++) {
            events.add(new VideoOutput(index, response.videos().get(index)));
        }
        events.add(new VideoFinish(response.usage(), response.native_()));
        return events;
    }

    /** Upstream speech {@code responseEvents}: timestamps when present, then the finish marker. */
    static MediaClient.Input<SpeechEvent, SpeechResponse> speechInput() {
        return new MediaClient.Input<>("speech", AI::speechEvents, Speech::collectSpeechResponse);
    }

    static List<SpeechEvent> speechEvents(SpeechResponse response) {
        List<SpeechEvent> events = new ArrayList<>();
        if (response.timestamps() != null) {
            events.add(new SpeechTimestampsEvent("timestamps", response.timestamps()));
        }
        events.add(new SpeechFinishEvent("finish", response.audio(), response.usage(), response.native_()));
        return events;
    }

    /** Upstream transcription {@code responseEvents}: one finish event carrying the whole response. */
    static MediaClient.Input<TranscriptionEvent, TranscriptionResponse> transcriptionInput() {
        return new MediaClient.Input<>("transcription", AI::transcriptionEvents,
                Transcription::collectTranscriptionResponse);
    }

    static List<TranscriptionEvent> transcriptionEvents(TranscriptionResponse response) {
        return List.of(new TranscriptionFinish(response.text(), response.segments(), response.words(),
                response.language(), response.durationSeconds(), response.usage(), response.native_()));
    }

    /** {@code AI} over {@code http}, which stays in the output so {@code asset.bytes()}, {@code Media.write} and Realtime resolve. */
    @SuppressWarnings("unchecked")
    public static Layer<Object> layerWith(Layer<?> http) {
        return (Layer<Object>) (Layer<?>) layer().provideMerge(http);
    }

    /** {@code AI} over {@code fetch}: the one layer most programs need (upstream {@code fetchLayer}). */
    public static Layer<Object> fetchLayer() {
        return layerWith(Executor.fetchHttp());
    }

    /**
     * Runs {@code fn} on every request {@code base} sends: provider requests and {@code url} asset downloads. It sees the raw
     * response before status classification, outside scoped and per-call middleware, and inside middleware already on
     * {@code base} (upstream {@code middleware}).
     */
    @SuppressWarnings("unchecked")
    public static Layer<Object> middleware(Http.Middleware fn, Layer<?> base) {
        return Layer.effect(Executor.ClientMiddleware, Executor.ClientMiddleware.use(
                current -> Effect.succeed(ExecutorService.composeMiddleware(current, fn)))).provideMerge(base);
    }

    /** Runs {@code fn} on every provider request the returned operator's effect makes (upstream {@code withMiddleware}). */
    public static <A, E> UnaryOperator<Effect<A, E>> withMiddleware(Http.Middleware fn) {
        return ExecutorService.withMiddleware(fn);
    }

    /**
     * The client certificate ({@code http.tls}) of the request being sent. An {@code HttpClient} that presents client
     * certificates reads it; the default fetch client ignores it (upstream {@code CurrentTls}).
     */
    public static final Context.Reference<?> CurrentTls = Executor.CurrentTls;
}
