Hi, this is our FOP project.

## Run it with the real AI

Helix uses two AIs: **Google Gemini** turns uploads into flashcards, quiz questions, study plans and feedback, and **DeepSeek Flash** answers the course chat bot.

1. Open the `.env` file in the project folder (copy `.env.example` to `.env` if it is missing) and fill in the two keys after the `=` signs:
   - `HELIX_DEEPSEEK_API_KEY=` a DeepSeek API key from platform.deepseek.com → API Keys
   - `HELIX_GEMINI_API_KEY=` a Gemini API key from aistudio.google.com → Get API key
   - To use a different AI provider, check which API format it supports. For a provider with an Anthropic Messages-compatible API, set HELIX_DEEPSEEK_API_KEY, HELIX_DEEPSEEK_API_URL (the         full Messages endpoint), and HELIX_DEEPSEEK_MODEL in .env. For a provider with a Gemini-compatible API, set HELIX_GEMINI_API_KEY, HELIX_GEMINI_API_URL (the base URL), and                    HELIX_GEMINI_MODEL. Keep the variable names as written because they identify which client the app uses. Restart the server after editing .env. Providers that use a different API format      require a Java integration.

   `.env` is git-ignored. Never commit it, and never paste a key into code or chat.
2. From the project folder (Java 17 or later), start Helix with the launcher for your platform:

   **Windows (PowerShell):**
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\start-real-ai.ps1
   ```

   **Linux/macOS/WSL:**
   ```bash
   ./start-real-ai.sh
   ```
   If opening the app from a Windows browser while it runs in WSL, use `HELIX_HOST=0.0.0.0 ./start-real-ai.sh`.

   Both launchers build the project with the required SQLite jars and start it on port 8081. To build and run manually:
   ```bash
   javac -encoding UTF-8 -cp "lib/*" -d out backend/src/helix/*.java backend/test/helix/*.java
   java -cp "out:.:lib/*" helix.Main 8081 data frontend
   ```
   On Windows, use `java -cp "out;.;lib/*" helix.Main 8081 data frontend` for the run command.

3. Open http://127.0.0.1:8081. Press Ctrl+C in that window to stop.

Models and which AI does which job can be changed in `.env`. Data now lives in `data/helix.db`; on first run, an existing `data/helix.txt` is imported once.

Demo accounts (password `HelixDemo42`): `teacher@demo.edu`, `student@demo.edu`, `personal@example.com`.

The server appends successful AI replies to `ai_log.txt` in its working directory (one timestamped entry per reply). The file can contain course material and is ignored by Git. Run the server from a writable project directory.

## Without a key

```powershell
javac -d out backend/src/helix/*.java backend/test/helix/*.java
```
```powershell
java -cp out helix.FakeAiDevServer 8081 frontend
```

This runs the app with canned AI replies for testing the wiring; the answers are not real.

AI setup and tests: [backend/AI-ADAPTER.md](backend/AI-ADAPTER.md).
