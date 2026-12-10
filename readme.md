Hi, this is our FOP project.

## Run it with the real AI

Helix uses two AIs: **Google Gemini** turns uploads into flashcards, quiz questions, study plans and feedback, and **DeepSeek Flash** answers the course chat bot.

1. Open the `.env` file in the project folder (copy `.env.example` to `.env` if it is missing) and fill in the two keys after the `=` signs:
   - `HELIX_DEEPSEEK_API_KEY=` a DeepSeek API key from platform.deepseek.com → API Keys
   - `HELIX_GEMINI_API_KEY=` a Gemini API key from aistudio.google.com → Get API key
   -  To use a different AI provider, check which API format it supports. For a provider with an Anthropic Messages-compatible API, set HELIX_DEEPSEEK_API_KEY, HELIX_DEEPSEEK_API_URL (the         full Messages endpoint), and HELIX_DEEPSEEK_MODEL in .env. For a provider with a Gemini-compatible API, set HELIX_GEMINI_API_KEY, HELIX_GEMINI_API_URL (the base URL), and                    HELIX_GEMINI_MODEL. Keep the variable names as written because they identify which client the app uses. Restart the server after editing .env. Providers that use a different API             format require a Java integration.

   `.env` is git-ignored. Never commit it, and never paste a key into code or chat.
2. From the project folder (Java 17 or later), run:

```powershell
powershell -ExecutionPolicy Bypass -File .\start-real-ai.ps1
```

3. Open http://127.0.0.1:8081. Press Ctrl+C in that window to stop.

Models and which AI does which job can be changed in `.env`. Data is saved in the `data` folder.

Demo accounts (password `HelixDemo42`): `teacher@demo.edu`, `student@demo.edu`, `personal@example.com`.

## Without a key

```powershell
javac -d out backend/src/helix/*.java backend/test/helix/*.java
```
```powershell
java -cp "out;.;lib/*" helix.FakeAiDevServer 8081 frontend
```

This runs the app with canned AI replies for testing the wiring; the answers are not real.

AI setup and tests: [backend/AI-ADAPTER.md](backend/AI-ADAPTER.md).

## Local SQLite storage

Use JDK 17 or newer. The SQLite JDBC driver and its SLF4J dependencies are in
`lib/`. Run the PowerShell launcher above or, from WSL, run
`sh start-real-ai.sh`. Both start the original frontend and use `data/helix.db`
in the project directory. To run the original frontend without provider keys on WSL:

```sh
mkdir -p out
javac -d out backend/src/helix/*.java backend/test/helix/*.java
java -cp 'out:.:lib/*' helix.FakeAiDevServer 8081 frontend
```

The fake-provider launcher uses a temporary data directory. For a reusable
demo directory, supply a third argument such as `data-demo`.

### Migrate an existing installation

1. Stop Helix. Copy the entire old data directory, including `helix.txt` and
   `uploads/`, to a backup and a separate working copy.
2. From the project directory, launch against the working copy. For example,
   after compiling, use `java -cp "out;.;lib/*" helix.Main 8081 data-copy frontend`
   on Windows, or `java -cp 'out:.:lib/*' helix.Main 8081 data-copy frontend` on WSL.
3. On first startup Helix imports the snapshot and sets the schema version in
   one transaction. It reports missing original uploads by document ID. Verify
   the expected accounts, file text, quizzes and plans. With the database open
   in a SQLite viewer, check that `PRAGMA foreign_key_check;` returns no rows
   and `PRAGMA integrity_check;` returns `ok`.
4. Use the verified directory for subsequent starts. A versioned database
   takes precedence over the retained text snapshot. Keep the pre-migration
   backup. To roll back, stop Helix, separately preserve the current database
   and uploads, then restore the old application and its complete backup.

Passwords retain their salted PBKDF2 hashes. Original upload bytes remain in
`uploads/`; SQLite holds document metadata and extracted text. Back up both
together with the server stopped. Each installation has its own data. Quiz
scores, active attempts and login tokens live in server memory. A learner's
refresh clears only their own quiz history. Chat lives in the browser tab.
