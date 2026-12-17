# ADR 0005 · Assign models to stable players and separate interactive requests

Accepted for private, locally hosted play on December 17, 2026. Extends [ADR 0002](0002-controller.md) and [ADR 0003](0003-cooperation.md).

## Context

The owner wants different players to answer quickly without suspending their current work. Each player needs a stable identity and private context. A locally unavailable model must not block another player's reply. Subscription access, developer API billing, owner permissions and independent survival work have separate authorization boundaries.

## Decision

A [roster slot](../../controller/src/profiles.ts) determines player identity. A renamed player keeps their slot, UUID, world-scoped experiences and model assignment. A chosen model has no Minecraft credentials or login privileges. Omitted assignments inherit the local default. Explicit null selects deterministic interpretation. The default installation makes no inference requests.

One [router](../../controller/src/router.ts) shares each named local model across assigned players. A single queue enforces overall capacity, spacing, cancellation and priority. Failure counts, retry backoff and single-probe recovery apply to each primary provider separately. Equivalent in-flight work can share a generation only within the same task, world, agent, owner and input. Two prior short exchanges can provide local context to that same owner and player for 15 minutes. Private dialogue never becomes shared settlement knowledge. The idempotency database still contains validated proposal text and must be protected accordingly.

Each interactive request has a narrow response schema and a separate server check. A conversation can propose a short reply. Architecture can propose a bounded preview. Neither can start a skill or grant building permission. A bounded English parser fixes the requested style, wood, dimensions and orientation in the response schema. Generated values are checked against those requirements before returning a proposal. Unsupported specifications or conflicting fields decline the brief before any model call. Fully specified designs are resolved locally. The server keeps moving, fighting and performing existing tasks while requests are pending. Recognized questions and supported designs can recover locally during overload or provider failure. These results carry source `fallback` and count as provider failures. An unanswered request waits. Cancellation always wins, including during fallback. The desktop reads model health, assignment, timing and counters independently of the agent's biography.

The optional terminal workflow follows OpenAI's [locally hosted ChatGPT plan flow](https://developers.openai.com/siwc/token-sharing-open-source). Access requires an explicit system-browser login, account selection, model selection, a shared request cap and confirmation on each launch. Only direct console dialogue and previews for selected players are eligible. Inference uses the public Responses API with no tools and no storage request. A provider can consume usage or credits. The cap counts attempts and cannot guarantee a dollar limit. Developer API routes require distinct per-service billing and data-transfer consent. No paid fallback or automatic replay is allowed. Normal app launches never access the plan vault. See [providers](../PROVIDERS.md) for data fields, credential lifecycle and eligibility.

## Cooperation

The server handles short peer conversations without granting a model or message any command authority. At most one pair is considered per round. Each participant must be nearby, visible, healthy, idle, independently authorized and free of pending owner dialogue. Active project coordination takes precedence. The pair can discuss an observed outcome, express a preference or coordinate a genuine inventory need. Exchanges end after two lines. Global, speaker and per-topic limits prevent loops.

Autonomous players may recommend assistance. Two civilization-mode players may perform one additional bounded wood handoff after the owner has directed a successful one in that mode. The exact donor, recipient, item, chest instance and a short time window constrain that permission. Replacement, lost visibility or a revoked participant invalidates the offer. Only actual menu transactions can satisfy the need. No shared inventory, synthetic items or unseen chest stock provide assistance. Confirmed cooperation contributes teammate experience.

## Verification and limits

Run `npm --prefix controller test` and `./gradlew :server:test`. The isolated `:server:smokePeers` and `:server:smokeHandoff` tasks require the same test EULA acceptance as other server fixtures. They cover the owner-approved exchange, a replaced chest, stock conservation, cancellation and reservations. The [provider guide](../PROVIDERS.md) records the evidence and the boundaries of simulated OAuth tests. Real hardware determines model load time and concurrency. The short dialogue history, active model assignment, peer cooldowns and station permissions are session-local. A new session requires fresh permission for unattended work.
