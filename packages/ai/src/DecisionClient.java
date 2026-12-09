package opencode.ai;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Eff;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import opencode.ai.Decision.ChoiceAnswerRecord;
import opencode.ai.Decision.ChoiceQuestionRecord;
import opencode.ai.Decision.DecisionAnswer;
import opencode.ai.Decision.DecisionErrorAnswerRecord;
import opencode.ai.Decision.DecisionPart;
import opencode.ai.Decision.DecisionQuestion;
import opencode.ai.Decision.DecisionRequest;
import opencode.ai.Decision.DecisionResponse;
import opencode.ai.Decision.MediaPart;
import opencode.ai.Decision.PredicateAnswerRecord;
import opencode.ai.Decision.PredicateQuestionRecord;
import opencode.ai.Decision.ScoreAnswerRecord;
import opencode.ai.Decision.ScoreQuestionRecord;
import opencode.ai.route.ExecutorService;
import opencode.ai.route.Executor;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;

/**
 * Upstream {@code decision-client.ts}: runs a decision request through its route and checks the answers against the
 * questions asked. Host bugs (a missing or extra answer, an option that wasn't offered, a score off the scale) fail the
 * whole call; a per-question error answer is accepted.
 */
public final class DecisionClient {
    private DecisionClient() {}

    /** The executor's {@code execute} (upstream {@code Execute} = {@code RequestExecutor.Interface["execute"]}). */
    public interface Execute extends Function<Object, Effect<Object, AIError>> {}

    /** The decision client (upstream {@code Interface}). */
    public interface Interface {
        Effect<DecisionResponse, AIError> generate(DecisionRequest request);
    }

    /** Builds the client over the executor and the HTTP context (upstream {@code make}). */
    public static Interface make(ExecutorService.Interface execute, Context http) {
        // Gap: the route executor (MediaModel.routeOf / jsonRouteOf, protocol inlineMedia) is not ported yet.
        return request -> Effect.die(new UnsupportedOperationException("decision route executor not ported"));
    }

    /**
     * The HTTP timeout the request sets (upstream {@code mergeTransport(...).http?.timeout}). Pending the options port, the
     * model's own transport timeout is not merged in.
     */
    private static Object requestTimeout(DecisionRequest request) {
        return request.http() == null ? null : request.http().timeout();
    }

    /** Downloads URL-backed media in each part (upstream {@code materialize} over every part). */
    private static List<DecisionPart> materializeAll(List<DecisionPart> parts, Context http, Object timeout) {
        List<DecisionPart> out = new ArrayList<>(parts.size());
        for (DecisionPart part : parts) out.add(materialize(part, http, timeout));
        return out;
    }

    private static DecisionPart materialize(DecisionPart part, Context http, Object timeout) {
        if (!(part instanceof MediaPart media) || !(media.media().source() instanceof Media.UrlSource)) return part;
        Effect<Media.Asset, AIError> download = media.media().materialize();
        if (timeout != null) {
            download = Effect.provideService(download, (Context.Tag) Executor.CurrentTimeout, timeout);
        }
        download = Effect.provide(download, http);
        return new MediaPart(Eff.await(download), media.filename());
    }

    /** Host bugs fail the whole call (upstream {@code answersMatch}). */
    static boolean answersMatch(List<DecisionQuestion> questions, List<DecisionAnswer> answers) {
        if (questions.size() != answers.size()) return false;
        for (int index = 0; index < questions.size(); index++) {
            DecisionQuestion question = questions.get(index);
            DecisionAnswer answer = answers.get(index);
            if (!answer.name().equals(question.name())) return false;
            if (answer instanceof DecisionErrorAnswerRecord) continue;
            if (question instanceof PredicateQuestionRecord) {
                if (!(answer instanceof PredicateAnswerRecord)) return false;
            } else if (question instanceof ChoiceQuestionRecord choice) {
                if (!(answer instanceof ChoiceAnswerRecord ca)) return false;
                List<Object> values = choice.choices().stream().map(ChoiceQuestionRecord.Choice::value).toList();
                if (!values.contains(ca.choice())) return false;
                if (!sameMembers(values, ca.probabilities().stream().map(p -> p.value()).toList())) return false;
            } else if (question instanceof ScoreQuestionRecord score) {
                if (!(answer instanceof ScoreAnswerRecord sa)) return false;
                if (sa.score() < 0 || sa.score() > score.levels().size() - 1) return false;
                List<Integer> levels = new ArrayList<>();
                for (int level = 0; level < score.levels().size(); level++) levels.add(level);
                if (!sameMembers(levels, sa.probabilities().stream().map(p -> p.value()).toList())) return false;
            }
        }
        return true;
    }

    /** Same length, no duplicates in {@code received}, and every received item is expected (upstream {@code sameMembers}). */
    static <A> boolean sameMembers(List<A> expected, List<A> received) {
        return expected.size() == received.size()
                && new HashSet<>(received).size() == received.size()
                && received.stream().allMatch(expected::contains);
    }
}
