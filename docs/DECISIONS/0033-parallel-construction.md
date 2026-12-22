# 0033 · Separate construction sites and priority crews

December 21, 2026 · Implemented locally

## Decision

The owner may preview a design while residents work on other buildings. A preview authorizes no world changes. Starting construction creates a job with its own footprint, workers, progress, cancellation callbacks and claim lifetime. A known conflicting location is rejected before crew changes. Sites awaiting survey still need a real footprint before they can place blocks.

The server plans a shift with at least three distinct priority workers per new construction site. Owner selection takes precedence over ordinary work and distance. A selected resident moving from a three-person shift needs a replacement. Excess members of larger shifts can move. Admission fails when the available roster cannot cover the new and existing shifts. Stops, survival checks and emergency reflexes keep their precedence. Travel uses real walking and dimension exits. A blocked route, death or explicit stop can still interrupt a shift. Volunteer assistance and independent district jobs do not count toward admission.

## State and compatibility

The primary settlement keeps its existing checkpoint. Secondary native structures record unfinished receipts separately in `olympus-construction.json` and completed buildings enter the same settlement. A schematic receipt is identified by design fingerprint and origin. A second copy at another explicit site keeps its own payment history. Receipts support repair and resumption. Schematic receipts carry the owner's running intent. An explicit stop releases only that site and records a pause. Legacy receipts require one explicit start. Starting or stopping from the dashboard includes the exact origin and fingerprint. Reload the original file off the server thread, match its fingerprint, dimensions and target count, then recheck permissions, staff and observed blocks. Leave a different open preview alone. Missing inputs, loss of workers and failed approaches can delay work without cancelling the order. Native structure receipts retain their separate recovery paths.

A restored large schematic may recruit up to five nearby priority workers. Each active site keeps at least three assigned slots when staffing permits. Other residents can volunteer and leave without taking a priority slot. Verified progress counts each existing match once. A change of crew never creates a block credit. Only a confirmed survival placement changes the payment count.

The snapshot retains `project` for the selected preview or detail view and `projects` for district work. The optional `construction` list carries live footprint dimensions, origins when known, status, crew aliases and verified totals. Older snapshots expose at most one live building. The desktop renders saved planning areas independently, so a pending survey never needs guessed coordinates. The old replacement command can only target a single unambiguous job.

## Evidence

The parallel schematic scenario runs six workers on two copies of the same floor. It checks overlap rejection, reassignment, a walking approach over 96 blocks, concurrent progress, exact inventory cost and separate claim release. Journal tests reopen both native and schematic receipts. Separate shelter and restart scenarios cover the original single-site behavior. A pair of floors does not measure throughput on two large furnished homes.
