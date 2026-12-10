package helix;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Common transport for text prompts and prompts containing inline media. */
final class AIHelper {
    private final String label;
    private final URI endpoint;
    private final Map<String, String> headers;
    private final Duration timeout;
    private final UnaryOperator<String> extractReply;
    private final String configurationError;

    AIHelper(String label, URI endpoint, Map<String, String> headers, Duration timeout,
             UnaryOperator<String> extractReply, String configurationError) {
        this.label = label;
        this.endpoint = endpoint;
        this.headers = headers;
        this.timeout = timeout;
        this.extractReply = extractReply;
        this.configurationError = configurationError;
    }

    /** The prompt is the provider's JSON request, including any system instructions. */
    String ask(String prompt) {
        if (configurationError != null) throw new AIServiceException(configurationError);
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) endpoint.toURL().openConnection();
            int millis = Math.toIntExact(Math.max(1, timeout.toMillis()));
            connection.setConnectTimeout(Math.min(10_000, millis));
            connection.setReadTimeout(millis);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            headers.forEach(connection::setRequestProperty);
            connection.setDoOutput(true);
            byte[] body = prompt.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (var output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            if (status == 408 || status == 504)
                throw new ProviderTimeoutException(ProviderHttp.statusMessage(label, status));
            if (status != 200) throw new AIServiceException(ProviderHttp.statusMessage(label, status));
            try (InputStream in = connection.getInputStream()) {
                byte[] bytes = in.readNBytes(ProviderHttp.MAX_RESPONSE_BYTES + 1);
                if (bytes.length > ProviderHttp.MAX_RESPONSE_BYTES)
                    throw new AIServiceException(label + " sent an oversized response.");
                String reply = extractReply.apply(new String(bytes, StandardCharsets.UTF_8));
                logReply(label, reply);
                return reply;
            }
        } catch (SocketTimeoutException timeoutError) {
            throw new ProviderTimeoutException(label + " timed out. Try again shortly.");
        } catch (IOException networkError) {
            throw new AIServiceException("Could not reach " + label + ".");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static synchronized void logReply(String provider, String reply) {
        try {
            Files.writeString(Path.of("ai_log.txt"), Instant.now() + " " + provider + " " + Json.quote(reply) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new AIServiceException("The server could not save the AI reply log. Check its file permissions and free space.");
        }
    }
}
