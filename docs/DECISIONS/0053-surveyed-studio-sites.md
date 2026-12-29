# 0053 · Review hillside grading with the Studio schematic

Accepted December 25, 2026

## Context

A level house on a hillside could leave an abrupt bank. An estimated footing in the renderer and occasional edge work in the builder could neither agree on a final surface nor tell the player how much work to expect.

## Decision

Astra draws the house and its low paths, garden and entrance. For a mapped Studio drawing the desktop uses that outline and the crew's observed surface to choose an elevation and fit terraces within the marked area. This lets an existing design use a new site without sending another request. The source remains separate. Ordinary automatic homes get design guidance only, since they do not have a reviewed Studio plot.

Keep a single site grid for preview, materials, export and survival review. Standard Sponge air, structure void and block states describe excavation, preserved cells and paid placements. Three optional integer metadata fields record the relative floor and the estimated cut and fill counts. On a single site the server uses the validated OlympusSiteFloor offset for gathering and returning to work. The origin, target coordinates and block fingerprint stay fixed, including for existing saves. These fields grant no permissions. A Studio-Site- file uses explicit earthwork instead of the old optional shoulder and exterior air exemption. Terrain and all items must still be earned through normal server actions. No new management command is needed.

## Consequences

The order uses the lowest affected layer for its origin. Studio retains the center and checks the observed surface of touched columns again at confirmation. A file is specific to the surveyed site and does not relocate the terrain when manually imported. Surface colors cannot reveal buried obstacles or guarantee a future route. Verify full hillside completion separately from the [small survival regression](../TESTING.md#check-terrace).
