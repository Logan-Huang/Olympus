# 0045 · The conversation with the architect

December 24, 2026 · Implemented locally

A design had 3,900 characters, 96 strokes and one try. Whatever a check disliked threw the whole answer away, the owner read "Astra did not return a valid house drawing" and the crew asked again a minute later. Nothing larger than one building could be asked for.

## Decision

**One request, up to three answers.** The controller checks an answer with the same parser as the desktop and the server. A refused drawing goes back with the reasons (`Floating blocks at 3 9 4`, `12 glass used, at most 8 available`) and the model's own last answer, at most twice. A sound Studio design that lacks light, a way upstairs or indoor storage, or that the [grade](../../controller/src/drawing-grade.ts) calls plain, gets one request for something better. The better of the two is kept, so nothing sound is lost to what comes after it. An automatic house takes the first sound drawing. A few loose blocks or a chest under the open sky cost no request at all: strokes at the end of the drawing clear them away, a torch lights a dark room, and every later check reads the same drawing. A repair that cannot finish in the time left is not started. Every repair counts as a request of the plan and its cap, so a launch with one request makes one attempt. The whole conversation ends after 110 seconds for an automatic house and 240 seconds for Studio.

**A reason for the owner.** A design that never became a drawing returns the closed action `refused` with a code (`drawing`, `limit`, `session`, `grant`, `timeout`, `unavailable`), the number of tries and one plain sentence written by Olympus. Text of the model never enters it.

**What the server learns goes back.** If the server turns down a finished house, for example because the crew cannot supply it, the next request for a house carries that reason. After a refusal the crew waits 20 seconds for each request it used, doubled each time up to 16 minutes.

**A brief that teaches.** The language in a page, two whole examples from `controller/src/examples` and a few reusable pieces, then rules for massing, base, depth of walls, roofs, rooms, light, indoor storage and palette, and the list of what the game will check. The examples are run through the same checks in the tests.

**Materials as an offer.** The server sends lines of `family, state, blocks, note, limit` with the three states discovered, obtainable and in stock. A limit counts for each block of its line. A Studio offer holds the whole block table, up to 128 lines and 1,200 blocks: whatever it leaves out is refused, so a shorter list would take bricks and copper doors away from a world that has seen everything. The prompt writes sixteen colours of one block once. Automatic houses never see what is only discovered. Without a server the desktop writes the same lines into its request.

**A megabase is a master plan first.** `Studio master plan 128x96 · brief · map · Plan` returns 2 to 24 sections with place, size, purpose, build phase, connections and one shared palette. `masterplan.ts` refuses overlap, sections outside the plot, connections that do not touch, floors too far apart and anything that cannot be reached from the entrance. Then each section is one ordinary drawing request that carries its part of the plan: the doorways agreed with each neighbour in its own cells, the neighbours' heights and, once drawn, their edge. The controller keeps nothing between these requests. The desktop saves the plan and every finished section, so a stopped or restarted megabase continues with the sections that are missing.

**Designs have their own lane.** Up to three run side by side and none of them keeps a conversation waiting. The server accepts two Studio drafts at a time from two different designers.

## Limits, the same at every hop

| | Before | Now |
|---|---:|---:|
| Request to the architect, characters | 512 | 8,000 |
| Answer, characters | 3,900 | 48,000 |
| Strokes | 96 | 512 |
| Bridge frame, bytes | 32,768 | 98,304 |
| Event stream of one answer | 2 MiB | 8 MiB |
| Sections of a plan | none | 24 |
| Plot of a plan | none | 32 to 256 |

`designLimits` in `contracts.ts` and the constants in `Protocol.java` hold the same numbers. A request too large for a frame is refused before it is sent, because an oversized frame closes the link for everybody.

## What stays closed

The model, the consent and the account are unchanged. Answers are parsed by a closed grammar with a bound on every list and checked again in Java. The owner's brief is marked as data, sits in its own field and cannot replace a measured one: the map, the safe bounds and the offer are read from the end of the request. Player names, world coordinates and finders never reach the provider.

## Consequences

- A difficult design may use three requests of the owner's plan where it used one. The desktop helper asks for more than one only if the consent text says so.
- An answer with a drawing took longer than 1,024 characters to record, which closed the bridge. Outcomes are now recorded as one short sentence.
- Without a live server the desktop's word for the offer is the only one. The server checks the materials again before anything is built.
