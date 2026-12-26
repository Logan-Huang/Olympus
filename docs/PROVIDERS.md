# Inference providers

**Olympus starts with deterministic instructions only.** The [controller](../controller/README.md) accepts one typed proposal per request. A model can suggest a bounded action, private reply or architecture preview. The server owns all effects. Unavailable or invalid model replies leave gameplay unchanged. Recognized private questions and architecture briefs can still receive a local answer or preview. Normal tests and the smoke launcher use no external AI.

## Eligibility and supported interfaces

Official documentation reviewed on 2026-12-17. Verify account, model, region and current terms before enabling any service. Olympus never reads another client’s subscription credentials or starts an interactive coding client on behalf of a game agent.

| Family | Interactive development | Olympus inference |
| --- | --- | --- |
| OpenAI | Eligible [Codex clients](https://developers.openai.com/codex/auth) support ChatGPT sign-in. Follow the official [non-interactive workflow](https://developers.openai.com/codex/noninteractive) for development automation. | Optional [interactive ChatGPT plan](#interactive-chatgpt-plan) for locally hosted use. Separate optional [Responses API](https://developers.openai.com/api/reference/typescript/resources/responses/methods/create) using a developer key, JSON mode, local schema validation and `store: false`. [API billing](https://developers.openai.com/api/docs/quickstart) is separate from ChatGPT. Review the [services agreement](https://openai.com/policies/services-agreement/). |
| Anthropic | Use Claude Code's native sign-in. [Claude Code credential rules](https://code.claude.com/docs/en/legal-and-compliance) restrict reuse of account credentials in third-party applications. | Optional [Messages API](https://platform.claude.com/docs/en/api/messages/create) using a [developer API key](https://platform.claude.com/docs/en/api/overview) and [version 2023-06-01](https://platform.claude.com/docs/en/api/versioning). Requires a text-only completion under the [commercial terms](https://www.anthropic.com/legal/commercial-terms). |
| Google | [Antigravity](https://antigravity.google/docs/faq/) supports its unmodified harness and official interfaces. Reusing its tokens or turning the harness into a raw inference proxy is restricted. | No Google runtime adapter. [Gemini API terms](https://ai.google.dev/gemini-api/terms) limit use to professional or business purposes and exclude clients directed toward or likely to reach minors. This private survival game has no established eligibility. |
| Moonshot | [Kimi Code guidelines](https://www.kimi.com/code/docs/en/kimi-code/community-guidelines.html) restrict subscription use to interactive work. | Optional [Kimi API Platform chat completions](https://platform.kimi.ai/docs/api/chat) with a separate Moonshot API key. No Kimi Code subscription token. |
| Ollama | The local daemon must be installed and managed by the operator. | Optional loopback [chat](https://docs.ollama.com/api/chat) with [structured outputs](https://docs.ollama.com/capabilities/structured-outputs), installed-model checks and unloading. |

Olympus excludes arbitrary compatible endpoints, subscription session extraction, browser automation, CLI prompt forwarding and reuse of other clients’ tokens. The controller never forwards gameplay text to a process or tool. The provider interface is in [reasoning.ts](../controller/src/reasoning.ts). For live gameplay and benchmark evidence see [testing](TESTING.md).

## Local Ollama

1. Run a trusted, current Ollama daemon on loopback. Its local API can route to [cloud models](https://docs.ollama.com/cloud). Disable cloud features in the daemon using the [official local-only instructions](https://docs.ollama.com/faq#how-can-i-disable-ollamas-cloud-features) and restart it. One option is `OLLAMA_NO_CLOUD=1` in the daemon environment.
2. Select a model already installed with local weights. From `controller/`, set `OLYMPUS_MODEL` to the installed name, including its ordinary tag, and run `npm run dev`. The Ollama adapter never downloads a model or signs into a cloud account.
3. Try direct commands first. Free-form owner instructions that do not match the direct grammar can use model inference. Inspect the server's decision source to distinguish local inference, direct interpretation and fallback. A model returning unsupported JSON or an unavailable target cannot start that action.

To run different models for different players, use the desktop provider settings or set `OLYMPUS_MODELS` to a JSON object keyed by original, case-sensitive roster slot. A renamed Atlas still uses the Atlas assignment. The following shell examples use illustrative tags. Substitute models available in `ollama list`.

```sh
OLYMPUS_MODEL='small:1b' OLYMPUS_MODELS='{"Athena":"planner:3b","Hermes":null}' npm run dev
```

```powershell
$env:OLYMPUS_MODEL = 'small:1b'
$env:OLYMPUS_MODELS = '{"Athena":"planner:3b","Hermes":null}'
npm run dev
```

Here Athena uses the planner, Hermes stays deterministic and the other eight inherit the small model. Without a default, unassigned players stay deterministic. One target is created per distinct name. The server uses a stable identity per slot, separate from the model and display name. No model signs into Minecraft.

The client connects to 127.0.0.1, default port 11434, with redirects disabled. It checks [installed tags](https://docs.ollama.com/api/tags) before each generation, requires positive local size, rejects remote metadata and appends the upstream [explicit local selector](https://github.com/ollama/ollama/blob/main/internal/modelref/modelref.go). The [server handler](https://github.com/ollama/ollama/blob/main/server/routes.go) rejects remote models selected as local. Use a daemon supporting this selector. Older versions may reject it. No model or hardware recommendation is made without real measurements.

| Controller profile | Active / total jobs | Minimum spacing | Local context | Keep loaded |
| --- | --- | --- | --- | --- |
| eco | 1 / 15 | 2 s | 4,096 | 0 s |
| balanced | 2 / 16 | 50 ms | 4,096 | 600 s |
| maximum | 3 / 32 | 20 ms | 8,192 | 900 s |

Studio requests carry menus of the panels and tiles seen so far. For Ollama and API routes the controller first shortens the material guidance, then samples each open menu if needed. It keeps fixed choices and named materials that were available in the original menus. For example, `tuff_bricks`, “tuff bricks” and “tuff-bricks” identify the same material. If the request still exceeds the budget, the controller tries any remaining route and uses the local design when fallback is allowed.

These limits apply to default and per-player local models. Balanced and maximum request [preloading](https://docs.ollama.com/faq#how-can-i-preload-a-model-into-ollama-to-get-faster-response-times) for the first two or three distinct models respectively. Eco skips preloading and requests immediate unloading. Small local models supporting [structured output](https://docs.ollama.com/capabilities/structured-outputs) and [disabling thinking](https://docs.ollama.com/capabilities/thinking) are the best match for the fast path. Local calls reserve 96 output tokens for dialogue, 192 for a gameplay action and up to 360 for a Studio design with a concept and finish choices. Actual concurrency and retention depend on the daemon and available memory. The desktop readout includes model, latest observed health, request time including queueing, queue delay and source. Warmup confirms loading only.

### Unanswered public chat categories

Development launches categorize signed public chat from eligible humans that got no automatic agent reply. See [ADR 0023](DECISIONS/0023-unanswered-chat-categories.md) for exactly which messages qualify. Only loopback Ollama is used. API services and the ChatGPT plan are refused even when connected. The classifier is `OLYMPUS_TRIAGE_MODEL` if set, otherwise the smallest installed model already assigned to a player. Each request sends only the message text with a fixed JSON schema: `request`, `question`, `building`, `trade`, `danger`, `feedback`, `social` or `other`, plus a confidence and an optional short label. It requests at most 64 output tokens. It runs one message at a time, only while the inference queue is idle, and yields to any agent request. Invalid output, a missing model or three failed attempts leave the message unclassified. Results stay in `controller/run/chat-triage.sqlite` for up to 7 days or 500 messages and appear on the desktop Messages page. A category is informational and never triggers an action. Turn it off with `OLYMPUS_CHAT_TRIAGE=0` or the Chat categories setting in AI providers. It is on by default. Smoke launches never categorize chat.

Explicit route entries set their own limits, defaulting to 8,192 tokens and 300 seconds. One queue serves all agents. Owner commands precede dialogue and autonomous events. Equivalent in-flight requests within a world, owner, agent and task share work. Deadlines include waiting. Requests default to 40 seconds. If a deterministic answer is available, a model has up to 8 seconds for a conversation or 16 seconds for an architecture preview. A failed, overloaded or cooling-down provider returns that local result with source `fallback`, incrementing the failure count. An unsupported request waits. A player stop or cancellation discards the request entirely. Transient local failures have up to two retries with exponential backoff. Three consecutive failures open a circuit for that primary provider for 30 seconds before a single probe. A request refused locally, because it is too large or its allowance is spent, returns the local result without counting toward that circuit, so other players keep the same model. Other models retain access to the shared queue. Cancellation of the final subscriber aborts upstream work.

## Interactive ChatGPT plan

OpenAI documents [ChatGPT plan usage for locally hosted apps](https://developers.openai.com/siwc/token-sharing-open-source) as a preview. Availability depends on the account, workspace, permission and model catalog. Review [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) and [usage settings](https://chatgpt.com/settings/usage) before enabling. **Requests can consume shared usage or credits. A request cap cannot limit money spent.** The desktop checks for saved profiles locally. Development commands without an explicit plan and smoke launches never load them.

In the desktop app, choose **AI providers → Continue with ChatGPT** for a first sign-in. The desktop lists saved profiles automatically. **Use for designs** selects a connected profile for Studio and startup. The first connected profile is suggested until one is selected. Olympus remembers only the opaque selection in desktop preferences. A sign-out or provider limit never triggers a switch to a different account. **Manage usage** opens ChatGPT settings. Stop a plan launch before switching accounts or signing out.

### GPT-6.3 Astra for all agent designs

**Start server** shows the connected account and an option to use Astra on startup. **Start server with Astra** checks the model catalog and grants all 25 slots design-only access to `gpt-6.3-astra`. Olympus imposes no request count limit for this setting. ChatGPT limits and usage charges still apply. Clear the startup option to start locally. **AI providers → Load models** also supports a separate, capped launch for selected slots with Talk and Design where permitted. Its shared 1–100 request limit remains in effect.

The optional `controller/run/astra-designs-only` marker cannot authorize a plan by itself. New automatic houses, ordinary orders and resident house previews require a GPT-6.3 Astra design grant. The [house drawing protocol](DECISIONS/0038-astra-house-drawings.md) sends relative heights and hazards, observed resources, building stock, gatherable materials, home count and portal preference. A private desktop design request can include the owner's brief. Absolute world coordinates and raw chunks stay local. A drawing that fails the checks goes back with the reasons at most twice, and [every one of these requests](DECISIONS/0045-conversation-with-the-architect.md) counts against the plan and its cap. After a refusal the crew waits 20 seconds for each request used, doubled each time up to 16 minutes. Imports and restores retain their designs.

**Design studio → Generate .schem** uses the active grant or [a standalone design](DECISIONS/0037-astra-studio.md) of up to three requests: the drawing and two repairs. The consent text names that number. A master plan and each section of a megabase are such designs too. Studio works with the server stopped or running locally. The standalone path uses the name Studio. An active plan uses the assigned alias. An attached map adds a relative surface grid, material observations, local building stock and safe bounds. Without an area, only the brief and dimensions guide the draft. Only a separate build order starts construction from a preview. **Messages → Design** needs a running server and a surveyed resident. Signed player chat stays local.

Design requests use GPT-6.3 Astra at xhigh with up to fifteen minutes for the whole design, including any repairs. Olympus checks the named text drawing, then writes a Sponge v3 schematic for export or construction. Large standalone files can also use a compact palette and offsets. [Schematic formats and limits](DECISIONS/0052-astra-schematic-files.md) cover the two encodings.

From a trusted interactive terminal in `controller/` with the prerequisites in [the controller guide](../controller/README.md), run these commands separately.

1. `npm run plan -- login` adds a registration or reconnects one. Choose Continue with ChatGPT and complete the [official sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) in your system browser. No password, cookie, API key or token is entered into Olympus.
2. `npm run plan -- accounts` shows local registration numbers and signed-in status. `npm run plan -- models` lists the selected account’s visible [models](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference). Choose by display name and number. Emails can repeat across registrations.
3. Unset `OLYMPUS_PROVIDERS_FILE` and run `npm run plan -- play`. Choose an account and enter assignments such as `Atlas=1,Athena=2`, substituting actual model numbers. Choose a shared 1–100 request cap and read the disclosure. Only typing `USE PLAN` launches the local server with these assignments. Failed attempts count. The next launch requires fresh consent.
4. In the console, `olympus talk Atlas What are you doing?` can get a private reply. `olympus architect Athena Design a 7x7 oak watchtower` requests a preview. Selected slots send the instruction and alias to OpenAI. Dialogue also sends current team aliases and tasks. Do not include secrets or private information. Obtain permission to share game details. The plan route excludes tools, stored memories, prior conversation, ordinary gameplay commands, in-game owners, autonomous events and automatic retries of a failed connection. Local models may still handle other slots or task types. A preview cannot launch a build.
5. Stop the server before changing accounts. `npm run plan -- logout` attempts remote [revocation](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions) and clears local tokens, retaining the host and account mapping. If it cannot confirm revocation, disconnect Olympus in ChatGPT settings. Manage usage, credits and access at [ChatGPT Settings](https://chatgpt.com/settings/usage).

Each local OS user has an opaque stable host ID and separate workspace-bound registrations under `~/.olympus/plan/`. A single process holds an exclusive session lock. An OS credential-store key protects the AES-256-GCM encrypted account file. Keep it private and out of backups intended for sharing. Linux needs Secret Service. The temporary 127.0.0.1 listener checks state, binds the callback to the issued client ID and uses PKCE. The controller checks the signed ID token against [OpenAI’s issuer and signing keys](https://auth.openai.com/.well-known/openid-configuration), audience, expiry, nonce and account, verifies granted plan scopes and rotates refresh tokens. Only complete text from the public streamed Responses API with storage disabled can become a validated proposal. Signing in grants no access to prior ChatGPT conversations.

Tests exercise simulated accounts and signatures, loopback authorization callbacks, concurrent refresh, encrypted storage, revocation, tool rejection, scope, privacy and budget enforcement. Live account eligibility, OS vault access and real inference remain unverified for this preview. Do not use this flow for a hosted or commercial deployment without separate authorization.

## Task routing and optional paid services

A routing file under the ignored `controller/run/` directory can select installed models for different tasks. Replace illustrative names with actual local tags, set `OLYMPUS_PROVIDERS_FILE` to the file path relative to `controller/` or an absolute path, and leave `OLYMPUS_MODEL` and `OLYMPUS_MODELS` unset.

```json
{
  "providers": [
    { "name": "small", "kind": "ollama", "options": { "model": "small-local-model:latest", "timeoutMs": 8000 } },
    { "name": "planner", "kind": "ollama", "options": { "model": "planning-model:latest", "contextTokens": 8192 } }
  ],
  "routes": {
    "command": ["planner", "small"],
    "dialogue": ["small"],
    "architecture": ["planner"],
    "situation": ["planner"]
  }
}
```

Each list runs left to right on transport or validation failure. An omitted task has no model. The game bridge supports `command`, `dialogue`, `architecture` and `situation`. There can be at most one paid provider on a route, always first. Paid fallback and paid retries are prohibited. An API may fall back to an explicitly listed local model. Each API service can be configured only once per engine.

**An API request can cost money and transfer private game data.** Only an authorized operator with an eligible developer API account should opt in. Review provider retention rules and get permission to transfer player information first. Gameplay prompts can include the instruction, observed player names, agent alias, vitals, inventory, visible targets, recipes and candidate placements. Dialogue sends the instruction, alias and current team tasks. Architecture sends the brief and alias. The controller omits stored memories and internal UUID fields. Free text may still contain sensitive details. Keep secrets out of instructions. OpenAI's [structured output guide](https://developers.openai.com/api/docs/guides/structured-outputs) explains why JSON mode still needs local validation.

1. Set a spending limit in the provider account where available. From `controller/`, run `npm run key -- set openai`, substituting `anthropic` or `moonshot` if appropriate. Supply the developer key only at the hidden terminal prompt. [The native keyring binding](https://github.com/Brooooooklyn/keyring-node) uses the OS credential store under service `dev.olympus.inference`. Linux requires Secret Service. Never put keys in the routing file, command line, repository or server environment.
2. Add the following object to the providers array, choose an eligible model and explicitly place `external` first on the desired route. The example permits at most five attempts per controller launch. Unattended event use additionally requires `allowAutonomous: true` and an autonomous agent profile.
3. Set `OLYMPUS_PAID_SERVICES` to the exact comma-separated names of the opted-in services, e.g. `openai`. Run `npm run dev`. Any missing opt-in fails configuration. The API request counter resets on restart. Failed attempts count. **Actual cost depends on model pricing and token usage.**
4. To disable, stop the controller, remove paid entries from the routing configuration or unset the routing file, and unset `OLYMPUS_PAID_SERVICES`. Use `npm run key -- remove openai` to remove a saved key. Revocation at the provider remains separate.

```json
{
  "kind": "api",
  "name": "external",
  "options": {
    "service": "openai",
    "model": "replace-with-an-eligible-model",
    "acceptBilling": true,
    "acceptDataTransfer": true,
    "maxRequests": 5
  }
}
```

API calls use fixed HTTPS endpoints, reject redirects, limit output to 512 tokens and reject unexpected tool calls, refusals or incomplete responses. Reported usage and queue counters are in-memory telemetry, independent of provider invoices. API readiness checks inspect the remaining local budget, cooldown and credential availability without contacting the provider. Local readiness queries the Ollama tag list. The controller tests use simulated HTTPS responses and a loopback Ollama fixture. The automated controller suite uses no live API key, OS vault operation, paid inference or real model.

## Personal profiles and background decisions

Override individual UUIDs using `OLYMPUS_AGENTS_FILE`, a local JSON object up to 32 KiB. Use the UUID from `olympus inspect Atlas`. Other slots retain their defaults.

```json
{
  "030a57f3-e588-329f-b735-798aacfb8ff1": {
    "specialty": "settlement planning",
    "traits": ["organized", "decisive"],
    "goals": ["Get everyone under cover before dusk"],
    "autonomy": "manual"
  }
}
```

`olympus talk Atlas Who are you?` and `olympus talk Atlas How are you?` have local answers. Try `olympus talk Atlas What do you remember about the shelter?` after a project. Dialogue can speak or wait while a player continues its real task. A configured dialogue route takes precedence over the local responses. Ollama receives the player’s profile, mood, limited inventory, current team tasks and relevant world memories. The last two short exchanges are eligible for local context for 15 minutes per owner, world and agent. At most 64 histories are kept in server-process memory and they are discarded on controller shutdown. The local SQLite idempotency ledger retains proposal text including replies, so treat it and its backups as private. Use `ask` for gameplay.

Model review of independent work requires an autonomous or civilization profile in the file, a configured situation route, a matching in-game grant of independent work and an idle agent with a new event. The server caps these reviews at three per agent per launch and one per 1,200 ticks. Eco suppresses them. Such proposals may wait, collect up to three nearby logs or craft up to two batches of planks, sticks or tables. All physical actions still require normal server checks. Provider-specific paid consent and caps still apply. No profile file is necessary for local deterministic activity.


## Peer help without model calls

Nearby independent players in the same dimension can discuss a recent task, shelter, dusk or a wood shortage. The server requires line of sight, healthy idle players, no active project and no pending private conversation for either participant. It considers one pair per round, with at most two fixed lines per exchange, at least 1,200 ticks between exchanges and 2,400 ticks per participant. A pair discusses a topic at most once per session. The desktop records these lines as `peer` events. Nearby allowlisted players and authorized administrators who can see the speaker receive system messages. No chat is parsed for follow-up work.

**Civilization mode enables limited physical cooperation.** With both players already in that mode, an owner-directed log or plank handoff that succeeds can enable one additional offer in the same direction, of the same item, at the same chest for up to 1,200 ticks from the original order. An ordinary autonomous pair can recommend a handoff. It cannot initiate one. Switching modes, stopping a participant, unloading or replacing the chest prevents reuse. The helper needs surplus stock and the receiver needs a shortfall. Each offer is limited to one log or up to four planks while leaving at least eight logs or twelve planks respectively. Normal inventory menus, chest reservations, reach and receipt checks apply. Only confirmed joint success can add teammate credit to the controller’s world memory. The feature does not spend inference credits.

On December 17, 2026 with Temurin 25.0.5 and Gradle 9.9.4 on Apple Silicon, `./gradlew :server:smokePeers :server:smokeHandoff --offline` passed in two isolated survival worlds. Phase 24 took 364 ticks. Its fixture supplied 12 logs, a chest and starting positions. Agents ignored an untouched chest and then a replacement in the same location. Two manual handoffs and one coordinated handoff left nine logs with Atlas, three with Hermes and none in the observed chest, with two peer messages. Phase 13 verified cancellation, stock accounting and reservations in 184 ticks. These tests used no external inference.
