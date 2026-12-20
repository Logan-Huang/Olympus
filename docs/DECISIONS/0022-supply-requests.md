# 0022 · Signed requests for tools and supplies

Accepted December 19, 2026

Players need a way to ask for a particular stack or deposit without directing every carrier. A stock question can identify the carrier, but it does not reserve items, choose a safe handoff or prove a deposit.

Use the existing signed player-chat event and the local work permit. Resolve the speaker from the server connection. Recognize a complete request, an allowed item, an optional agent and a quantity. Give each player one active request and use the same admission rate, status and cancellation controls as the other jobs. Do not pass text to the command dispatcher. Keep the orders transient and recheck the player, agent, menu and destination as work progresses. Defense, stop and manual controls retain priority.

Only count ordinary carried stacks. Take a snapshot of eligible contributors, then send one available worker at a time. Let the worker walk to the speaker, split stacks with vanilla menu inputs and toss the requested amount. Check the recipient's pickup statistic for that item without opening their inventory. A simultaneous unrelated pickup can make this receipt ambiguous. Stop on an unexpected count or missing acknowledgement. For chest requests, bind both visible halves at admission, verify identity again at delivery, and record both sides of the opened menu. A deposit grants no withdrawal rights.

For an individual tool order, re-evaluate the recipe after each real action. Reuse a matching tool, reject downgrades and gather affordable prerequisites through the same survival jobs. Keep personal upgrades independent of the chat queue. Store ordinary surplus tools without replacing or destroying special equipment.

A worker may run out of time, encounter unsafe ground or find that stock moved. Report the verified quantity and reason. An order is never retried automatically after an ambiguous handoff. These jobs are deliberately bounded and do not interpret arbitrary instructions.

## Amendment: plain requests and obtaining missing items

Amended December 19, 2026

Live play showed that players type plain requests ("get me diamonds", "give me a stone pickaxe", "give me 32 oak planks", "make house") and that a request nobody could fill, or one no parser recognized, got no reply.

Resolve item words through a closed vocabulary (`ItemNames`): case, plurals, articles, "some", number words, one unique close spelling for words of five or more letters, and synonyms such as "wood" for logs of any species and "pick" for a pickaxe. Only ids from the crafting, transfer and procurement tables can come out. Report a corrected spelling in the reply. The text never reaches a dispatcher, and recognized job, mob-drop and gunpowder phrases keep their own orders.

When nobody carries enough of a hand-over, one free worker obtains the whole amount (up to 64) and then hands it over. A pure planner (`Procurement`) reads that worker's plain stock and returns the next survival step: chop, craft with the 2×2 grid or a portable table, quarry exposed stone, smelt in a crafted and placed furnace with counted fuel, or mine. The executor (`Procure`) runs the existing skills and re-plans after every real action. A dedicated `diamonds` job is used for diamonds when one is registered, otherwise the standing mining progression runs. Each step kind has a bounded retry count, a no-progress guard and a deadline. A tool crafted for a player is a gift, so the crafter's own equal tool does not block it. A mob drop nobody carries becomes the existing counted hunt. An item without a survival route, such as food, an emerald or bedrock, gets an honest reply and starts nothing.

A player's request may interrupt work an agent chose for itself in the decision loop. It never interrupts assigned work, a project, a reflex or a paused agent. House phrases ("build a house near me", "make house") start the starter-house flow, and finish phrases ("finish the house", "continue building") resume the recorded house. A named place maps to a registered job by name (`village`, `stronghold`, `fortress`, `end_city`), or to an existing landmark answer. Otherwise it gets a reply about what is unsupported. Any other unaddressed message that reads like a request gets a help reply listing working phrases.

A model is not used to interpret requests. [0023](0023-unanswered-chat-categories.md) keeps model categories informational, and a model-chosen action would need a separate authenticated path. Unmatched requests get the fixed help reply instead.
