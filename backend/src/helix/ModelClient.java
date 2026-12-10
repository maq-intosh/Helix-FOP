package helix;

import java.net.URI;
import java.time.Duration;

/** One AI provider: sends a system prompt and a user message, returns the reply text. */
interface ModelClient {
    /** Short provider name used in browser-safe error messages, e.g. "DeepSeek" or "Gemini". */
    String label();

    /** Default request timeout for this provider. */
    Duration timeout();

    /**
     * Returns the reply text. {@code effort} is a hint ("low" or "medium") that providers may ignore.
     * Every failure is an {@link AIServiceException} whose message contains no key, prompt or provider body.
     */
    String complete(String system, String user, String effort, Duration timeout);
}

/** HTTP plumbing shared by the provider clients. */
final class ProviderHttp {
    static final int MAX_RESPONSE_BYTES = 2_000_000;

    private ProviderHttp() {}

    /** Only https, or plain http to this computer (used by the tests' fake providers). */
    static boolean safeEndpoint(URI uri) {
        if (uri == null || uri.getHost() == null) return false;
        if ("https".equalsIgnoreCase(uri.getScheme())) return true;
        String host = uri.getHost();
        return "http".equalsIgnoreCase(uri.getScheme())
                && (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]"));
    }

    static String statusMessage(String label, int status) {
        return switch (status) {
            case 400 -> label + " rejected the request. Check its API key and model name in .env.";
            case 401, 403 -> label + " rejected the server's API key.";
            case 404 -> "The configured " + label + " model or endpoint was not found.";
            case 408, 504 -> label + " timed out. Try again shortly.";
            case 413 -> "The course material is too large for " + label + ".";
            case 429 -> label + " is busy or out of quota. Try again shortly.";
            default -> label + " is temporarily unavailable.";
        };
    }

    static ProviderJson.Value parse(String payload, String label) {
        try {
            return ProviderJson.parse(payload);
        } catch (IllegalArgumentException bad) {
            throw new AIServiceException(label + " returned an unreadable response.");
        }
    }

    static String nonEmpty(StringBuilder text, String label) {
        String result = text.toString().strip();
        if (result.isEmpty()) throw new AIServiceException(label + " returned an empty response.");
        return result;
    }
}
