# 0052 · Astra schematic files

Accepted December 24, 2026. Extends [0038](0038-astra-house-drawings.md), [0045](0045-conversation-with-the-architect.md) and [0048](0048-drawing-language.md).

## Decision

Studio, automatic houses and surveyed previews request GPT-6.3 Astra with [xhigh reasoning effort](https://developers.openai.com/api/docs/guides/reasoning). The provider returns text. Olympus verifies it locally and writes gzip Sponge v3. The design request has a fifteen-minute budget shared across attempts. Only drawing requests use a dedicated Undici pool with matching header and body timeouts. The controller still enforces one deadline across all attempts. The server allows a further five seconds for delivery. Studio waits ten seconds beyond the controller deadline and the standalone process has twenty seconds for startup and exit. A complete, validated response.completed event ends the request even if the connection stays open. Olympus accepts one assistant message or a single explicit final answer after [commentary](https://developers.openai.com/api/docs/guides/reasoning). It rejects tools, ambiguous answers and text fragments. Local diagnostics record the stage, HTTP status, event count and output count without the brief or response content. An existing grant limits spending. A standalone design can authorize up to three requests. No code, expressions, commands or paths from the model run.

Astra names the design in a SCHEM width depth Name header, chooses the geometry and ends the file with END. For ordinary, surveyed and section designs, each intervening line is a [drawing stroke](../ASTRA_DRAWING.md). Single cells can omit the second corner. The controller checks plot bounds, materials, survival geometry and section requirements. Named drawings that fail review go back for correction within the existing grant. The original drawing stays available if an optional improvement fails. Typed drawing receipts carry the name. Master plans still use their own structured section contract and old drawing receipts remain readable.

For a standalone Studio drawing over 64 blocks on a side and within 120 by 120, with no measured site, offer or section constraints, Astra can encode repeated details with palette letters and offset groups. The controller checks the resulting cells and sends a bounded base64 schematic. The parser limits input to 128,000 characters, 4,096 lines, 64 simultaneous origins and 2,097,152 cell writes. The compressed file limit is 22,500 bytes. Studio reopens the file and checks its dimensions and geometry before adding the revision. A palette cannot bypass a measured offer.

## Consequences

The compact file format can express dense repeated details, while the stroke format carries named parts, rooms, roofs and material constraints. [Studio limits](../SCHEMATICS.md#generated-house-designs) apply separately. A large file that opens from disk can exceed the bridge limit. Terrain in the preview is a rendering of the observed surface. It never enters the exported block list or the material bill.

The offline replay of Sunspire verifies the standalone file path and block states. It measures neither live model reliability nor survival feasibility. The ordered and founding house bridge fixtures exercise the surveyed drawing path in disposable worlds.
