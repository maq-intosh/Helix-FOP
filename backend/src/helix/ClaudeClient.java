package helix;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Claude Messages API client (POST /v1/messages, key in the x-api-key header). */
final class ClaudeClient implements ModelClient {
    static final String DEFAULT_ENDPOINT = "https://api.anthropic.com/v1/messages";
    static final String DEFAULT_MODEL = "claude-haiku-5-5";
    private static final int MAX_TOKENS = 16_000;
    private static final String API_VERSION = "2023-06-01";
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    record Settings(URI endpoint, String apiKey, String model, Duration timeout, boolean fallbacks, String problem) {
        static Settings of(URI endpoint, String key, String model, Duration timeout, boolean fallbacks) {
            String problem = null;
            if (key == null || key.isBlank()) problem = "Claude is not configured: add HELIX_CLAUDE_API_KEY to the .env file.";
            else if (!ProviderHttp.safeEndpoint(endpoint)) problem = "HELIX_CLAUDE_API_URL must use https.";
            else if (model == null || !model.matches("[A-Za-z0-9._-]{1,100}")) problem = "HELIX_CLAUDE_MODEL is not valid.";
            return new Settings(endpoint, key == null ? null : key.strip(), model, timeout, fallbacks, problem);
        }

        @Override public String toString() {
            return "Claude[endpoint=" + endpoint + ", model=" + model + ", timeout=" + timeout + "]";
        }
    }

    private final Settings settings;
    private final HttpClient client;

    ClaudeClient(Settings settings) {
        this.settings = settings;
        this.client = ProviderHttp.client(settings.timeout());
    }

    Settings settings() { return settings; }
    @Override public String label() { return "Claude"; }
    @Override public Duration timeout() { return settings.timeout(); }

    @Override
    public String complete(String system, String user, String effort, Duration timeout) {
        if (settings.problem() != null) throw new AIServiceException(settings.problem());
        boolean fallbacks = settings.fallbacks() && supportsFallbacks(settings.model());
        String body = "{\"model\":" + Json.quote(settings.model())
                + ",\"max_tokens\":" + MAX_TOKENS
                + ",\"system\":" + Json.quote(system)
                + ",\"messages\":[{\"role\":\"user\",\"content\":" + Json.quote(user) + "}]"
                + ",\"output_config\":{\"effort\":" + Json.quote(effort) + "}"
                + (fallbacks ? ",\"fallbacks\":\"default\"" : "")
                + "}";
        HttpRequest.Builder request = HttpRequest.newBuilder(settings.endpoint())
                .timeout(timeout)
                .header("content-type", "application/json")
                .header("anthropic-version", API_VERSION)
                .header("x-api-key", settings.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (fallbacks) request.header("anthropic-beta", FALLBACK_BETA);
        return replyText(ProviderHttp.send(client, request.build(), label()));
    }

    /** Joins the text blocks of a Messages API reply; thinking and other blocks are skipped. */
    static String replyText(String payload) {
        ProviderJson.Value root = ProviderHttp.parse(payload, "Claude");
        if ("refusal".equals(root.string("stop_reason"))) {
            throw new AIServiceException("Claude declined this request. Try different material or wording.");
        }
        ProviderJson.Value content = root.field("content");
        if (content == null || content.kind != 'a') throw new AIServiceException("Claude returned an unreadable response.");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < content.size(); i++) {
            ProviderJson.Value block = content.at(i);
            if (block != null && "text".equals(block.string("type")) && block.string("text") != null) {
                text.append(block.string("text"));
            }
        }
        return ProviderHttp.nonEmpty(text, "Claude");
    }

    private static boolean supportsFallbacks(String model) {
        return model.startsWith("claude-opus-5") || model.startsWith("claude-sonnet-5-5")
                || model.startsWith("claude-fable-5");
    }
}
