# ADR 0002 · Local control and skill ownership

Accepted for the development launcher on December 17, 2026.

## Decision

Keep the server usable with no controller. When launched from Node, a single local listener binds a random port on 127.0.0.1 and supplies a new 256-bit launch secret and port to the child process. The Java worker opens the connection. Both directions prove possession of the secret using HMAC-SHA256 with separate direction prefixes over a new random nonce. The listener rejects nonce reuse. Neither peer transmits the secret. This assumes trusted local processes and a trusted account. The loopback payload is plaintext after authentication. Never expose this protocol across a network.

The protocol uses newline-delimited UTF-8 JSON with a 32 KiB frame limit. Both peers validate types, bounds and field sets. The Java parser rejects duplicate keys. The session sends heartbeats and has a bounded send queue. A worker handles connection attempts, encoding and replies. Each pending job accepts at most one matching proposal for its request, agent and world. A caller can stop or replace it at any time. Disconnection invalidates pending decisions. A previously approved, bounded skill runs locally until completion, failure or stop. Outcome delivery is best effort during an outage. No automatic replay of physical actions occurs.

The direct control surface requires the original console or an administrator acting as themselves. Owner instructions from a player also require their authenticated UUID in the launch allowlist. The chat path requires the sender's signed message and explicit mention. Model replies never reach Brigadier. Speech is plain text addressed to the requesting owner.

## Tradeoffs

A single local process can schedule work for all fifteen players and retain memory in SQLite without installing a database server. A new world ID scopes records across restarts. An exact copy of a world also copies this ID. Give independent forks separate controller data. The server must reacquire all live observations and inventory facts after interruption. No completion claim can be made from an inference result alone.

## Verification

Run `npm test` in `controller` and `./gradlew test` at the root. Then run `npm run smoke` in `controller` with local test EULA acceptance. The test launcher uses only the deterministic path and a temporary database. No model or API key is necessary.
