# 0031 · Local house previews

December 21, 2026

An owner can explore a new idea while a crew is working or a different schematic is under review. Submitting a brief in Projects adds an edition to the Studio book through the same local concept generator used by Studio. Undo restores the previous brief and dimensions. The map selection stays scoped to the current world. Only the existing explicit review and crew actions can send a plan to Projects and request work.

Opening a saved design needs its original coordinates and block states. A separate read-only viewer accepts a user-selected file or asks the native host for a currently listed schematic by name. The host checks the library location, regular file, size and gzip header. The webview bounds decompression and decodes the Studio subset of Sponge v3 into a temporary plan. It rejects unsupported lists and malformed block data. No server import, model request or project transition is involved.

Both paths use Studio's WebGL renderer and the installed client's in-memory texture tiles. A per-view report distinguishes client layers, generated surfaces and simplified models. Lighting and plant colors are illustrative. The viewer cannot establish survival feasibility. See [the viewing limits](../SCHEMATICS.md#inspect-a-saved-house).
