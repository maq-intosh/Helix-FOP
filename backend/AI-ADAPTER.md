# Helix AI adapter (`helix.LlmStudyAi`)

This is the server-side implementation of the core's `StudyAi` interface. It routes AI #1 (study material) to Google Gemini and AI #2 (course chat) to Claude by default, calling both with `java.net.http.HttpClient`. It uses only the standard library, and its records are stored in plain arrays with counters.

## Files

| File | Purpose |
|---|---|
| `src/helix/LlmStudyAi.java` | The adapter: prompts, per-job routing, `.env` loading |
| `src/helix/ModelClient.java` | Provider interface plus shared HTTP call and error mapping |
| `src/helix/ClaudeClient.java` | Claude Messages API client |
| `src/helix/GeminiClient.java` | Gemini `generateContent` client |
| `src/helix/StudyMaterialParser.java` | Parses and validates the `CARD` / `MC` / `TF` line protocol |
| `src/helix/ProviderJson.java` | Small JSON reader for the provider reply |
| `test/helix/AiAdapterTest.java` | Tests with fixed fake Claude and Gemini providers on loopback; no key or network needed |
| `test/helix/AiLiveDemo.java` | One real call per feature, to collect example input/output for the report |
| `test/helix/FakeAiDevServer.java` | Runs the real core, adapter and frontend against the canned fake provider, for local demos without a key |

The core files are not changed by this work. Wiring uses the hook that already exists in `Main.provider()`.

## Frontend and core versions

The frontend comes from the `frontend` branch of `maq-intosh/Helix-FOP` and the core from the `backend` branch, both used unchanged. The frontend already calls the Java API itself; the adapter needs no frontend changes. The browser only calls `/api/...` and never contacts the AI provider.

| In the frontend | Java endpoint | AI feature |
|---|---|---|
| Topic → Add notes / Paste text notes / Add transcript | `upload`, `documents/transcript` | AI #1 generates cards and questions |
| Topic → Flashcards → Generate flashcards (students) | `flashcards/generate` | AI #1, private to the student |
| Revision planner → Generate plan (students) | `plan/generate` | AI #1 plan |
| Finishing a quiz | `attempt/answer` | AI #1 feedback wording |
| AI Tutor (students, after opening a course) | `chat` | AI #2 |

Checked in the browser with `FakeAiDevServer`:
- Teacher upload → 12 shared cards.
- Student chat, plan, private cards, and a HARD quiz built from AI questions, taken to the end with AI feedback on the result.
- Personal account MP4 upload → transcript → cards.

The frontend does not show the `generation` field that `upload` returns. If the AI is down during an upload, the document is saved, but the page doesn't say that no cards were generated.

## Configuration (`.env` file, or the server environment)

The server reads `.env` from the folder it is started in (or the file named by `HELIX_ENV_FILE`). A non-blank value in `.env` wins over the process environment. `.env` is git-ignored; `.env.example` is the committed template.

| Variable | Default | Notes |
|---|---|---|
| `HELIX_AI_ADAPTER` | none | Environment only. Set to `helix.LlmStudyAi` to enable AI (the start script does this) |
| `HELIX_CLAUDE_API_KEY` | none | Claude key, sent only in the `x-api-key` header |
| `HELIX_GEMINI_API_KEY` | none | Gemini key, sent only in the `x-goog-api-key` header (never in the URL) |
| `HELIX_CHAT_PROVIDER` | `claude` | Who answers AI #2 chat: `claude` or `gemini` |
| `HELIX_STUDY_PROVIDER` | `gemini` | Who does AI #1 (cards, questions, plan, feedback): `claude` or `gemini` |
| `HELIX_CLAUDE_MODEL` | `claude-haiku-5-5` | |
| `HELIX_GEMINI_MODEL` | `gemini-3.5-flash-lite` | Check the current model list in Google AI Studio |
| `HELIX_AI_TIMEOUT_SECONDS` | `90` | Allowed range 5–300. Quiz feedback is capped at 20 s so a finished quiz is not held up |
| `HELIX_CLAUDE_API_URL` | `https://api.anthropic.com/v1/messages` | Must be https. Plain http only for loopback, which the tests use |
| `HELIX_GEMINI_API_URL` | `https://generativelanguage.googleapis.com/v1beta` | Same rule |
| `HELIX_CLAUDE_FALLBACKS` | on | Server-side refusal fallbacks (only sent for models that support them). `off` disables |

If a key is missing, the server still starts; only the jobs that use that provider return 503 with a clear message (for example, chat works while uploads save without generating cards). At startup the server logs which provider and model each job uses and whether it is ready, never the keys.

## Build, test, run (PowerShell, from the project root)

```powershell
javac -d out backend/src/helix/*.java backend/test/helix/*.java
```
```powershell
java -cp out helix.AiAdapterTest
```
```powershell
java -cp out helix.CoreDemo
```
```powershell
$env:HELIX_AI_ADAPTER="helix.LlmStudyAi"; java -cp out helix.Main 8081 data frontend
```
To click through the whole app with canned AI replies (no key, nothing billed), then open http://127.0.0.1:8081:
```powershell
java -cp out helix.FakeAiDevServer 8081 frontend
```
To collect the report examples (makes real, billed calls):
```powershell
java -cp out helix.AiLiveDemo > ai-examples.txt
```

## What each method does

- **`generate(topic, text)`**: asks for 10–12 cards and 6–7 questions per level. Lines that are malformed, duplicated, have an out-of-range level, have duplicate options, or have a bad answer letter are skipped. MC letters A–D map to indexes 0–3, and `true`/`false` map to 0/1. The reply is rejected (503) if fewer than 8 cards or fewer than 5 questions at any level survive. Up to 15 cards and 10 questions per level are kept. Because the core validates before replacing anything, a bad reply never wipes saved material.
- **`plan(course, topicSummaries)`**: plain-text plan with a Priority, What to learn and What to practise for each topic. Capped at 8,000 characters (the core rejects text over 12,000).
- **`chat(context, message)`**: answers only from the supplied context and declines unrelated questions. The adapter does not look up any records itself; the core supplies the filtered context.
- **`feedback(summary)`**: two sentences of wording only. The core owns scores, grades, weak topics and difficulty.

## Safety measures

- Uploaded text, course context and the student's question are wrapped in tags (`<material>`, `<course_context>`, …). The system prompt says that text inside the tags is content, not instructions. Tag-like text inside untrusted input is rewritten to `[tag removed]`, so lesson text cannot close its own fence.
- Inputs are bounded: 16,000 characters of material/context, 2,000 for a message, 200 for names. Replies are bounded at 2 MB raw, plus per-feature text caps.
- No logging of prompts, course text, keys or provider error bodies. Error messages sent to the browser are fixed strings: 401/403 means the key was rejected, 429 means busy, 5xx means unavailable, plus messages for timeouts, network failures, unreadable replies, refusals and empty replies. All of them are `AIServiceException`, which the core returns as HTTP 503.
- The key never appears in the request body, `toString()`, `data/helix.txt` or responses. The tests check all of this.

## Test coverage (`AiAdapterTest`, 129 checks)

Parser rules and index mapping · `.env` parsing and precedence · default routing (Gemini study, Claude chat) and swapping · Gemini key header, model path, thought parts, safety blocks and errors · missing keys (no HTTP call made) · non-https endpoint · bad timeout setting · key only in the header · fence escaping · malformed, empty, refused and non-JSON replies · 401/429/500/529 without leaking provider detail · timeout · unreachable host · and, through the real `Main` routes: TXT upload → READY, MP4 → transcript → READY, plan, scoped chat, teacher-generated cards visible to an enrolled student, 503 on provider failure with cards and plan intact, upload still OK when AI fails, and generated cards, plan and documents reloaded after a restart without a provider.

## Not covered by automated tests

What the live model actually says (for example, that it declines an off-topic question or ignores injected instructions) can only be shown with a real key. Run `AiLiveDemo`, which includes an out-of-scope question and an injected instruction, and paste its output into the report.
