# 0023 · Local categories and conversation for signed public chat

Accepted December 19, 2026. Revised December 20, 2026.

## Context

Previously only unanswered messages reached the classifier. The owner wants natural conversation even without a mention and categories for requests the crew handled as well as those they missed.

## Decision

Categorize eligible public messages with the local Ollama model and show the result on the owner's desktop. A category is informational. It never becomes a route, prompt, memory, command, job, build or action.

The server considers only signed, unexpired chat from an eligible human: the authorized owner, or an authenticated whitelisted player who is not a simulated player. Agents fail both checks. A message is forwarded at most once, with one of these reasons:

- `handled` covers a routed request, factual response, refusal or reply. It says nothing about whether a requested job finished.
- `unaddressed`: no crew path accepts it, or it names an agent alias that is not in the roster.
- `dropped`: a conversation dispatch was refused, for example because no one was free to talk, the crew was paused or overloaded, or every member of an owner group message skipped it.
- `no_reply`, `cancelled` or `fallback`: every conversation request the message started ended without a real reply. That covers a timeout, disconnect, wait or decline, cancellation, or the fixed "can't answer that right now" line for player chat.

Unrecognized conversation can reach one available agent on the local speech-only channel when categorization is available. The local dialogue model sees past turns separately from the latest question. Only the existing server routes can schedule work or report authoritative counts. No console or desktop request enters the public feed.

`ChatTriage` runs on the server thread. It keeps a 32-message queue that drops and counts on overflow, along with at most 64 open conversation trackers. A conversation that has not concluded within 60 seconds counts as `no_reply`. At most two frames per tick go over the existing authenticated controller link as a non-blocking offer, and only while more than half of its 64 outbound slots are free, so interactive requests keep priority. Queued messages older than 10 minutes are dropped. The server accepts the grant only from the controller launcher (`OLYMPUS_CHAT_TRIAGE=1`), which issues it in development launches with a usable local model. Smoke launches never receive it. Text is checked with the protocol's plain-text rules and is never passed to a command dispatcher, process, script or evaluator.

The controller validates each frame with zod. It refuses every target that is not a loopback Ollama provider, so OpenAI, other API services and the ChatGPT plan are excluded even when connected. The classifier is the explicit `OLYMPUS_TRIAGE_MODEL`, or else the smallest installed model already assigned to a player. It reuses that player target's context and keep-alive settings, so no extra model is loaded. The request sends only the message text as JSON data, under a system prompt that treats it as untrusted, with a fixed JSON schema in Ollama's `format` field. The schema has eight categories, a 0–1 confidence and an optional label of up to 40 characters. Invalid output becomes `unclassified`, with no retry.

Classification is background work in the shared inference queue. It starts only when the queue is idle, runs one message at a time with a 15-second deadline and is cancelled as soon as any agent request arrives. A busy or preempted attempt waits without counting. Unavailable, timed-out or wrong models back off from 5 seconds to 5 minutes and give up after three attempts. Without a local model the message is marked unclassified, with no network call. Logs record only the category, confidence, reason, model and elapsed time. They never include the text, sender or label.

## Privacy and retention

This changes the earlier rule that other public chat stays between humans. Public chat is already visible to everyone on the server, but now its text also reaches the local model and is stored on the owner's computer. Nothing leaves the computer. Results live in a separate `controller/run/chat-triage.sqlite`, not in agent memory or world backups. It keeps at most 500 messages for at most 7 days, pruned oldest first on every insert. The desktop feed carries the newest 60 for the current world only. The owner can turn categories off in AI providers (`chatTriage`, saved for the next launch) or with `OLYMPUS_CHAT_TRIAGE=0`. The setting is on by default. When it is off, the server receives no grant and forwards nothing.

## Consequences

The owner sees eligible public chat with a category chip and filters on the Messages page. A classifier error can only mislabel a message. Measured classification quality and latency on real models, and the effect on GPU memory when the classifier is not the model a player is using, remain open. Players are not told that their eligible public chat is categorized. Owners who host other people should tell them.
