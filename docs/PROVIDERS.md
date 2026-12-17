# Inference providers

**Olympus starts with deterministic instructions only.** The [controller](../controller/README.md) accepts one typed proposal at a time for an agent. A model can suggest a bounded action or a private reply. The server owns all effects. Missing configuration, an unavailable route, invalid output or an unsafe proposal leaves the player waiting. Normal tests and the smoke launcher use no external AI.

## Eligibility and supported interfaces

Official documentation reviewed on 2026-12-17. Verify account, model, region and current terms before enabling any service. Olympus does not inspect subscription credentials or start an interactive coding client on behalf of a game agent.

| Family | Interactive development | Olympus inference |
| --- | --- | --- |
| OpenAI | Eligible [Codex clients](https://developers.openai.com/codex/auth) support ChatGPT sign-in. Follow the official [non-interactive workflow](https://developers.openai.com/codex/noninteractive) for development automation. | Optional [Responses API](https://developers.openai.com/api/reference/typescript/resources/responses/methods/create) using a developer key, JSON mode, local schema validation and `store: false`. [API billing](https://developers.openai.com/api/docs/quickstart) is separate from ChatGPT. Review the [services agreement](https://openai.com/policies/services-agreement/). |
| Anthropic | Use Claude Code's native sign-in. [Claude Code credential rules](https://code.claude.com/docs/en/legal-and-compliance) restrict reuse of account credentials in third-party applications. | Optional [Messages API](https://platform.claude.com/docs/en/api/messages/create) using a [developer API key](https://platform.claude.com/docs/en/api/overview) and [version 2023-06-01](https://platform.claude.com/docs/en/api/versioning). Requires a text-only completion under the [commercial terms](https://www.anthropic.com/legal/commercial-terms). |
| Google | [Antigravity](https://antigravity.google/docs/faq/) supports its unmodified harness and official interfaces. Reusing its tokens or turning the harness into a raw inference proxy is restricted. | No Google runtime adapter. [Gemini API terms](https://ai.google.dev/gemini-api/terms) limit use to professional or business purposes and exclude clients directed toward or likely to reach minors. This private survival game has no established eligibility. |
| Moonshot | [Kimi Code guidelines](https://www.kimi.com/code/docs/en/kimi-code/community-guidelines.html) restrict subscription use to interactive work. | Optional [Kimi API Platform chat completions](https://platform.kimi.ai/docs/api/chat) with a separate Moonshot API key. No Kimi Code subscription token. |
| Ollama | The local daemon must be installed and managed by the operator. | Optional loopback [chat](https://docs.ollama.com/api/chat) with [structured outputs](https://docs.ollama.com/capabilities/structured-outputs), installed-model checks and unloading. |

No arbitrary compatible endpoint, subscription session extraction, browser automation, CLI prompt forwarding or OAuth token reuse is implemented. The controller never forwards gameplay text to a process or tool. The provider interface is in [reasoning.ts](../controller/src/reasoning.ts). Architecture generation, automatic hardware-based profile switching and live host benchmarks remain open.

## Local Ollama

1. Run a trusted, current Ollama daemon on loopback. Its local API can route to [cloud models](https://docs.ollama.com/cloud). Disable cloud features in the daemon using the [official local-only instructions](https://docs.ollama.com/faq#how-can-i-disable-ollamas-cloud-features) and restart it. One option is `OLLAMA_NO_CLOUD=1` in the daemon environment.
2. Select a model already installed with local weights. From `controller/`, set `OLYMPUS_MODEL` to the installed name, including its ordinary tag, and run `npm run dev`. Olympus never downloads a model or signs into a cloud account.
3. Try direct commands first. Free-form owner instructions that do not match the direct grammar can use model inference. Inspect the server's decision source to distinguish local inference, direct interpretation and fallback. A model returning unsupported JSON or an unavailable target cannot start that action.

The client connects to 127.0.0.1, default port 11434, with redirects disabled. It checks [installed tags](https://docs.ollama.com/api/tags) before each generation, requires positive local size, rejects remote metadata and appends the upstream [explicit local selector](https://github.com/ollama/ollama/blob/main/internal/modelref/modelref.go). The [server handler](https://github.com/ollama/ollama/blob/main/server/routes.go) rejects remote models selected as local. Use a daemon supporting this selector. Older versions may reject it. No model or hardware recommendation is made without real measurements.

| Controller profile | Active / total jobs | Minimum spacing | Local context | Keep loaded |
| --- | --- | --- | --- | --- |
| eco | 1 / 10 | 2 s | 4,096 | 0 s |
| balanced | 1 / 16 | 500 ms | 8,192 | 300 s |
| maximum | 2 / 32 | 250 ms | 16,384 | 600 s |

Context and retention in this table apply to the single-model shortcut. Explicit route entries set their own limits, defaulting to 8,192 tokens and 300 seconds. One queue serves all agents. Owner commands precede dialogue and autonomous events. Equivalent in-flight requests within a world, agent and task share work. The queue deadline includes waiting time and defaults to 40 seconds. Transient local failures have up to two retries with exponential backoff. Three consecutive failures open the circuit for 30 seconds before a single probe. Cancellation of the final subscriber aborts upstream work.

## Task routing and optional paid services

A routing file under the ignored `controller/run/` directory can select installed models for different tasks. Replace illustrative names with actual local tags, set `OLYMPUS_PROVIDERS_FILE` to the file path relative to `controller/` or an absolute path, and leave `OLYMPUS_MODEL` unset.

```json
{
  "providers": [
    { "name": "small", "kind": "ollama", "options": { "model": "small-local-model:latest", "timeoutMs": 8000 } },
    { "name": "planner", "kind": "ollama", "options": { "model": "planning-model:latest", "contextTokens": 8192 } }
  ],
  "routes": {
    "command": ["planner", "small"],
    "dialogue": ["small"],
    "situation": ["planner"]
  }
}
```

Each list runs left to right on transport or validation failure. An omitted task has no model. The game bridge currently uses `command`. The library also exposes `dialogue` and `situation`. There can be at most one paid provider on a route, always first. Paid fallback and paid retries are prohibited. An API may fall back to an explicitly listed local model. Each API service can be configured only once per engine.

**An API request can cost money and transfer private game data.** Only an authorized operator with an eligible developer API account should opt in. Review provider retention rules and get permission to transfer player information first. The outbound prompt includes the instruction, observed player names, agent alias, profile if supplied, vitals, inventory, visible targets, recipes and candidate placements. The controller omits stored memories and internal UUID fields. Free text may still contain sensitive details. Keep secrets out of instructions. OpenAI's [structured output guide](https://developers.openai.com/api/docs/guides/structured-outputs) explains why JSON mode still needs local validation.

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

API calls use fixed HTTPS endpoints, reject redirects, limit output to 512 tokens and reject unexpected tool calls, refusals or incomplete responses. Reported usage and queue counters are in-memory telemetry, independent of provider invoices. API readiness checks inspect the remaining local budget, cooldown and credential availability without contacting the provider. Local readiness queries the Ollama tag list. The controller tests use simulated HTTPS responses and a loopback Ollama fixture. No live API key, OS vault operation, paid inference or actual local model was tested.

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

`olympus talk Atlas Who are you?` and `olympus talk Atlas How are you?` have local answers. Try `olympus talk Atlas What do you remember about the shelter?` after a project. A conversation replaces the current task. It may speak or wait. Use `ask` for gameplay.

Model review of independent work requires an autonomous or civilization profile in the file, a configured situation route, a matching in-game grant of independent work and an idle agent with a new event. The server caps these reviews at three per agent per launch and one per 1,200 ticks. Eco suppresses them. Such proposals may wait, collect up to three nearby logs or craft up to two batches of planks, sticks or tables. All physical actions still require normal server checks. Provider-specific paid consent and caps still apply. No profile file is necessary for local deterministic activity.
