# 0044 · Astra schematic files

Accepted December 24, 2026. Updates the model output and Studio size limits in [0038](0038-astra-house-drawings.md). Existing authorization, surveys and survival rules continue to apply.

## Decision

Studio drafts, automatic homes and surveyed house previews request GPT-6.3 Astra with [xhigh reasoning effort](https://developers.openai.com/api/docs/guides/reasoning). The [connected plan](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) supports streamed text and excludes hosted Code Interpreter and file tools. The controller uses one completed assistant message as file data. It rejects tool calls, scripts, partial responses and extra messages. Only the trusted local writer encodes NBT and compresses it.

The model chooses the title, dimensions within the requested envelope, materials, state properties and every occupied coordinate. The text starts with `SCHEM width depth Name` and ends with `END`. A state followed by three integers occupies a cell. Six integers specify inclusive corners. Later records overwrite earlier cells, including air. Optional single-letter palette entries name states. A line beginning with `@` sets one or more absolute origins for subsequent records. Origins never nest. There are no commands, variables, references to other files or executable expressions.

The parser checks a maximum of 128,000 characters, 4,096 lines, 64 simultaneous origins and 2,097,152 cell writes. Automatic surveys still cap writes at 6,000, height at nine and occupied cells at 384. Studio follows the [viewer limits](../SCHEMATICS.md#generated-house-designs) and allows 256 distinct occupied states. The server and desktop share a 30,000-character base64 file limit, keeping a single authenticated proposal inside the 32 KiB bridge frame. The provider can take up to 295 seconds inside a 300-second controller budget.

## Consequences

The existing JSON transport carries a typed schematic file. Studio reads the gzip through the same bounded file reader as a local import and checks the requested size, site, connected structure, entry and material quantities. The server reopens automatic files off-thread, checks the survey, version, geometry, supplies and feasibility and generates the storage filename locally. Legacy drawing readers remain for compatibility. No local template fills in rejected geometry.

The bridge limit constrains highly detailed or poorly compressible designs. A file can be valid for local import while exceeding the grant, material or file limits for generated designs. Geometry checks cannot prove a farm works or a crew will finish. See [offline verification](../TESTING.md#astra-house-drawings).
