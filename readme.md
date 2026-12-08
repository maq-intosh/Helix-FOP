Hi, this is our FOP project.

## Run it with the real AI

Helix uses two AIs: **Google Gemini** turns uploads into flashcards, quiz questions, study plans and feedback, and **Claude Haiku** answers the course chat bot.

1. Open the `.env` file in the project folder (copy `.env.example` to `.env` if it is missing) and fill in the two keys after the `=` signs:
   - `HELIX_CLAUDE_API_KEY=` a Claude API key from platform.claude.com → API Keys (starts with `sk-ant-`)
   - `HELIX_GEMINI_API_KEY=` a Gemini API key from aistudio.google.com → Get API key

   `.env` is git-ignored. Never commit it, and never paste a key into code or chat.
2. From the project folder (Java 17 or later), run:

```powershell
powershell -ExecutionPolicy Bypass -File .\start-real-ai.ps1
```

3. Open http://127.0.0.1:8080. Press Ctrl+C in that window to stop.

Models and which AI does which job can be changed in `.env`. Data is saved in the `data` folder.

Demo accounts (password `HelixDemo42`): `teacher@demo.edu`, `student@demo.edu`, `personal@example.com`.

## Without a key

```powershell
javac -d out backend/src/helix/*.java backend/test/helix/*.java
```
```powershell
java -cp out helix.FakeAiDevServer 8080 frontend
```

This runs the app with canned AI replies for testing the wiring; the answers are not real.

AI setup and tests: [backend/AI-ADAPTER.md](backend/AI-ADAPTER.md).
