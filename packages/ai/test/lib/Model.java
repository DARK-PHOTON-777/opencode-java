package opencode.ai.lib;

import java.util.LinkedHashMap;
import java.util.Map;
import opencode.ai.Api;
import opencode.ai.AuthSource;

/**
 * Port of {@code ai/test/lib/model.ts}: a model on one API for one provider, as a provider's accessor builds one.
 *
 * <p>Upstream {@code bind} serves media, decision and embedding APIs ({@code Exclude<Api.Kind, "language">}). The language
 * model constructor is upstream's {@code LanguageModel.make}, which the Java port keeps in {@code Provider} as private
 * code; {@link #languageModel} mirrors the fields {@code Provider} sets for a language model. Both return
 * {@code opencode.ai.Model}, which is plain data.
 */
public final class Model {
    private Model() {}

    /**
     * Upstream {@code bind(api, provider, {id, transport})} for a non-language API: kind, id, provider, auth from the API, the
     * API as a model shows it, and the transport options.
     */
    public static opencode.ai.Model bind(Object api, String provider, String id, Object transport) {
        Api.Any record = (Api.Any) api;
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("api", Api.view(record, id));
        fields.put("transport", transport);
        return new opencode.ai.Model(record.kind(), id, provider, AuthSource.sourceOf(authOf(record)), fields);
    }

    /**
     * Upstream {@code LanguageModel.make({id, provider, api})}: a language model on a language API. The API's options are a
     * preset for the model ID, and capabilities and compatibility come from the API.
     */
    public static opencode.ai.Model languageModel(String id, String provider, Api.Http api) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("api", Api.view(api, id));
        fields.put("options", Api.byModel(api.options(), id));
        fields.put("capabilities", api.capabilities());
        fields.put("compatibility", Api.byModel(api.compatibility(), id));
        fields.put("limits", null);
        fields.put("cost", null);
        fields.put("modalities", null);
        return new opencode.ai.Model("language", id, provider, AuthSource.sourceOf(api.auth()), fields);
    }

    /**
     * The model with its language capabilities replaced (upstream {@code LanguageModel.update(model, {capabilities})}, here
     * taking the whole capabilities value so the caller states every field).
     */
    public static opencode.ai.Model withCapabilities(opencode.ai.Model model, Object capabilities) {
        Map<String, Object> fields = new LinkedHashMap<>(model.fields());
        fields.put("capabilities", capabilities);
        return new opencode.ai.Model(model.kind(), model.id(), model.provider(), model.auth(), fields);
    }

    private static Object authOf(Api.Any api) {
        return switch (api) {
            case Api.Http h -> h.auth();
            case Api.Media m -> m.auth();
            case Api.Decision d -> d.auth();
            case Api.Embedding e -> e.auth();
        };
    }
}
