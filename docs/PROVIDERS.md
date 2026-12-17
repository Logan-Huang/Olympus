# Inference policy

No inference backend, authentication flow, model download, billing or AI calls exist in this milestone. The server runs without any cloud provider. No external inference in automated tests by default.

| Candidate | Intended role | Gate before implementation |
| --- | --- | --- |
| Ollama | Shared local inference, first choice for unattended play | Verify the official local API and benchmark available models on both hosts |
| OpenAI / ChatGPT, Anthropic / Claude, Google / Gemini | Interactive assistance through eligible official interfaces, optional programmatic inference | Check each current subscription, CLI or OAuth workflow and its automation terms separately |
| Kimi Code | Permitted interactive development | Unattended use stays disabled without explicit official support |
| Moonshot and other eligible APIs | Optional programmatic inference | Explicit per-provider user opt-in, credential storage and budget limits |

Use the current official documentation at integration time. An interactive subscription does not establish API eligibility. Never scrape consumer sites, capture cookies or session tokens, spoof a client, bypass quotas or silently fall back to paid calls. Keep interactive and unattended capability flags distinct. Store credentials through OS facilities, redact logs and treat external content as untrusted.

Use one queue for ten separate contexts. Plan for availability and usage reporting, structured command interpretation, dialogue, memory summaries, situation assessment, architecture and planning. Route by task and priority with context budgets, validation, rate and concurrency limits, deduplication, cooldowns, backoff, circuit breakers, timeouts and cancellation. On failure, retain reactive behaviors and safe procedural tasks, or ask for clarification. Use deterministic mock providers in future offline tests.
