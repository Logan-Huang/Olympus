# 0008 · Player conversation and desktop plan access

Accepted December 18, 2026

## Authority

The Fabric signed chat event verifies the sender, expiration and live connection. A real authenticated player on the server whitelist may greet the crew or address one member. A greeting chooses a single available speaker. A reply goes to the sender after a second permission check. Nearby visible peer exchanges are audible to eligible players. Player chat has one admission per second at 20 TPS per sender and one in-flight conversation per agent.

The authenticated bridge accepts a dedicated playerChat frame. It uses a view of the local Ollama routes with no paid targets, no stored memory retrieval and separate short history per world, player and agent. Both ends constrain replies to speech. The same UUID has no implicit access to management, orders or architecture. In-game orders still require both the owner UUID grant and administrator permission. Desktop shortcuts interpret only the user's text and open typed review dialogs or request a preview. Generated text cannot trigger an action.

## Account boundary

The desktop uses the [official locally hosted flow](https://developers.openai.com/siwc/token-sharing-open-source) through the same controller modules as terminal sign-in. A narrow Tauri command starts a fixed Node helper. Its typed result can contain account labels, opaque handles, model slugs and status. The controller keeps access tokens, refresh tokens and registration details outside the webview. The normal start path skips the helper and account vault.

A separate launch requires an explicit account, a catalog model, distinct slots, a request cap and consent. Node validates all five, verifies current catalog eligibility and holds the encrypted store's exclusive lock through shutdown. Ordinary grants cover private console or desktop dialogue and preview requests. The separate fifteen-designer option covers previews and [house site review](0015-surveyed-house-design.md), including settlement projects. No grant persists across launches. The local controller still owns all gameplay policy. A normal server stop ends the grant.

## All-agent design routing

An optional installation marker requires the design-only ChatGPT route for all fifteen agents. The native host and controller check the model, roster and launch cap. The controller checks the exact roster and account, excludes chat from the grant and blocks local substitutions, including fixed-brief shortcuts. Studio presets stay available without invoking another architect. On the fixed authenticated Responses endpoint, a missing media type requires a recognizable event-stream envelope. Size limits, complete response validation, the tool ban and local schema checks apply on both paths.

## Consequences

Player chat works independently of an owner or a ChatGPT registration. An offline local model can still answer common questions deterministically. Signed public messages are visible in Minecraft and can appear in the normal server log. Private replies do not turn a public question into a private one. Plan access is account-dependent, can consume shared usage or credits, and remains separate from model testing and CI.
