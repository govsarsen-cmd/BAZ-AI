# BAZ AI — Stage 6 Multi-Provider

Stage 6 extends the existing OpenRouter integration with Groq, Google Gemini and Cloudflare Workers AI. OpenRouter remains available as a compatibility option.

## What changed

- One provider interface and one cancellable SSE streaming client.
- Provider and model selection are saved locally.
- Separate encrypted credentials for each provider. Each provider has its own AES-GCM key in Android Keystore.
- Cloudflare Account ID and API token are stored together in that provider's encrypted payload.
- Explicit, revocable cloud-text consent. Only recognized, non-sensitive text and up to 12 prior chat messages can be sent.
- Microphone audio, local commands and Telegram notifications are never sent by this integration.
- HTTP errors are provider-specific. HTTP 429 displays `Retry-After` when the server supplies it.
- No automatic retry and no automatic provider switching.

## Provider setup

1. Open **BAZ · Voice Loop → НАСТРОЙКИ ИИ · ПРОВАЙДЕРЫ**.
2. Select a provider and model.
3. Enter its API key and save it.
4. For Cloudflare, also enter the 32-character Account ID. Create a Workers AI API token with `Workers AI - Read` and `Workers AI - Edit`.
5. Enable cloud-text consent only if you want to send recognized questions to the selected provider.
6. Press **ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ**.

The API key field is write-only: saved keys are not displayed again. Leave it empty to keep the current key. Use the delete button to remove the selected provider's credentials.

## Endpoints and default models

| Provider | Endpoint | Default model |
|---|---|---|
| Groq | `https://api.groq.com/openai/v1/chat/completions` | `openai/gpt-oss-20b` |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions` | `gemini-3.8-flash` |
| Cloudflare Workers AI | `https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1/chat/completions` | `@cf/zai-org/glm-4.7-flash` |
| OpenRouter | `https://openrouter.ai/api/v1/chat/completions` | `openrouter/free` |

The model list in `AiProvider.kt` is a curated starting list, not a live catalogue. Providers can add, rename or retire models; update the IDs in that file when needed.

## Privacy and routing

- `LocalCommandEngine` still runs before the cloud route.
- Recognized text is checked by the local sensitive-data filter.
- If consent is off, or the input looks sensitive, no cloud request is made.
- The current question plus at most 12 stored chat messages are sent to the selected provider.
- The audio stream remains local to the device and is not included in HTTP requests.
- Provider failures are reported to the user. BAZ does not retry or fall back to another provider automatically.

## Build and verification

Run locally from the project root on Windows:

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

GitHub Actions runs the same unit-test and debug-APK build steps for pushes and pull requests. The current unit tests cover provider model configuration and the local sensitive-text filter. They do not replace device testing of microphone capture, VAD, GigaAM, Android Keystore, TTS, or live provider endpoints.

AI quota reservations are refunded when a request fails or is cancelled before completion. Successful requests remain counted. Changes are developed on `audit/fix-baz-ai-2026-12-21`; the default `main` branch remains unchanged until the branch is reviewed and CI passes.
