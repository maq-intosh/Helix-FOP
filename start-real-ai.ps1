<#
  Starts Helix with the real AIs: Google Gemini for uploads/study material, Claude Haiku for the chat bot.

  Usage (from the project folder):
    powershell -ExecutionPolicy Bypass -File .\start-real-ai.ps1

  The keys are read by the Java server from the .env file in this folder:
    HELIX_CLAUDE_API_KEY=...   (chat bot)
    HELIX_GEMINI_API_KEY=...   (uploads -> flashcards, questions, plan, feedback)
  This script only checks that they are filled in; it never prints them.
#>
param(
    [int]$Port = 8080
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# 1. Check the .env file without showing the keys.
if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
    Write-Host "Created .env from .env.example. Put your two API keys in it, save, and run this again." -ForegroundColor Yellow
    exit 1
}
$filled = @{}
foreach ($line in Get-Content .env) {
    if ($line -match '^\s*(HELIX_CLAUDE_API_KEY|HELIX_GEMINI_API_KEY)\s*=\s*(\S.*)$') { $filled[$Matches[1]] = $Matches[2].Trim() }
}
if (-not $filled["HELIX_CLAUDE_API_KEY"] -and -not $env:HELIX_CLAUDE_API_KEY) {
    Write-Host "HELIX_CLAUDE_API_KEY is empty in .env: the chat bot will show an error until you add it." -ForegroundColor Yellow
} elseif ($filled["HELIX_CLAUDE_API_KEY"] -and -not $filled["HELIX_CLAUDE_API_KEY"].StartsWith("sk-ant-")) {
    Write-Host "Warning: Claude API keys normally start with 'sk-ant-'." -ForegroundColor Yellow
}
if (-not $filled["HELIX_GEMINI_API_KEY"] -and -not $env:HELIX_GEMINI_API_KEY) {
    Write-Host "HELIX_GEMINI_API_KEY is empty in .env: uploads will save but not generate cards until you add it." -ForegroundColor Yellow
}
$filled = $null

# 2. Build the Java server.
Write-Host "Building Helix..."
New-Item -ItemType Directory -Force out | Out-Null
& javac -nowarn -d out backend/src/helix/*.java backend/test/helix/*.java 2>$null
if ($LASTEXITCODE -ne 0) {
    Write-Host "Build failed. Run: javac -d out backend/src/helix/*.java backend/test/helix/*.java" -ForegroundColor Red
    exit 1
}

# 3. Start the server with the real adapter (it reads .env itself).
$env:HELIX_AI_ADAPTER = "helix.LlmStudyAi"
Write-Host ""
Write-Host "Starting Helix with real AI. Open http://127.0.0.1:$Port  (Ctrl+C to stop)" -ForegroundColor Green
Write-Host "Demo accounts: teacher@demo.edu / student@demo.edu / personal@example.com, password HelixDemo42"
& java -cp out helix.Main $Port data frontend
