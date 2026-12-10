#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if [[ ! -f .env ]]; then
  cp .env.example .env
  echo "Created .env from .env.example. Put your two API keys in it, save, and run this again." >&2
  exit 1
fi

if [[ -z "${HELIX_DEEPSEEK_API_KEY:-}" ]] && ! grep -qE '^[[:space:]]*HELIX_DEEPSEEK_API_KEY[[:space:]]*=[[:space:]]*[^[:space:]]' .env; then
  echo "HELIX_DEEPSEEK_API_KEY is empty in .env: the chat bot will show an error until you add it." >&2
fi
if [[ -z "${HELIX_GEMINI_API_KEY:-}" ]] && ! grep -qE '^[[:space:]]*HELIX_GEMINI_API_KEY[[:space:]]*=[[:space:]]*[^[:space:]]' .env; then
  echo "HELIX_GEMINI_API_KEY is empty in .env: uploads will save but not generate cards until you add it." >&2
fi

mkdir -p out
echo "Building Helix..."
if ! javac -nowarn -encoding UTF-8 -cp "lib/*" -d out backend/src/helix/*.java backend/test/helix/*.java; then
  echo 'Build failed. Rebuild with: javac -nowarn -encoding UTF-8 -cp "lib/*" -d out backend/src/helix/*.java backend/test/helix/*.java' >&2
  exit 1
fi

export HELIX_AI_ADAPTER=helix.LlmStudyAi
export HELIX_HOST="${HELIX_HOST:-127.0.0.1}"
PORT="${PORT:-8081}"
echo
echo "Starting Helix with real AI. Open http://${HELIX_HOST}:${PORT} (Ctrl+C to stop)"
echo "Demo accounts: teacher@demo.edu / student@demo.edu / personal@example.com, password HelixDemo42"
exec java -cp "out:.:lib/*" helix.Main "$PORT" data frontend
