package helix;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Local demo server: the real Java core and LlmStudyAi adapter (Gemini for study material, Claude for
 * chat), talking to the canned fake providers from AiAdapterTest instead of real models. No keys needed.
 * Data goes to a fresh temporary folder each run.
 * Run: java -cp out helix.FakeAiDevServer [port] [frontendDir]
 */
public final class FakeAiDevServer {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8081;
        Path frontend = Path.of(args.length > 1 ? args[1] : "frontend");
        AiAdapterTest.FakeProvider fake = new AiAdapterTest.FakeProvider();
        Duration timeout = Duration.ofSeconds(30);
        LlmStudyAi ai = new LlmStudyAi(
                new GeminiClient(GeminiClient.Settings.of(fake.geminiBase(), "dev-fake-key", "gemini-3.5-flash-lite", timeout)),
                new ClaudeClient(ClaudeClient.Settings.of(fake.uri(), "dev-fake-key", "claude-haiku-5-5", timeout, true)));
        Path data = Files.createTempDirectory("helix-dev-");
        new Main(data, frontend, ai).start(port);
        System.out.println("FAKE AI dev server at http://127.0.0.1:" + port + " (AI replies are canned test text)");
        System.out.println("Data folder: " + data);
    }
}
