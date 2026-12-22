# 0036 · Numbered crew and persistent identities

December 22, 2026 · Implemented locally

## Decision

Provide 25 player slots with default aliases `bot1` through `bot25`. Keep the reserved `AI.` profile prefix to distinguish simulated players from authenticated human accounts. Joining remains an explicit action. Existing installations retain their configured player limit. New installations reserve 30 total places so humans can play alongside a full crew.

## Compatibility

Keep the first 15 slot keys in their original order. UUIDs, saved player data, controller memory, model assignments and launch grants follow these keys. The ten new keys are `bot16` through `bot25`. The desktop shows the alias or its numbered default. Explicit owner aliases still take precedence. The server can resolve a legacy slot name for an unchanged default to support stored orders. Reject ambiguous aliases and keep the server and desktop in agreement.

## Verification

The numbered roster fixture joins 25 distinct empty profiles. Legacy gameplay fixtures set explicit aliases for their original players. These runs do not establish sustained tick performance with 25 active workers.
