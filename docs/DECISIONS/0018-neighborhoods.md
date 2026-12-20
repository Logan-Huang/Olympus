# 0018 · Neighborhood observations and saved plans

Accepted December 18, 2026

## Why

Several residents can see the same grove or vein. Looking only within mining reach loses the route to it. Scanning every cell around fifteen players every tick would reveal hidden terrain and interfere with survival simulation. A player also needs a way to add roads or a town boundary to an existing settlement across launches.

## Decision

Keep a bounded surface index per observer in the server's Overworld session. Each tick samples up to 24 first hits within 96 blocks. Horizontal and pitched rays sweep the surroundings. Up to eight probes follow the edges of previously witnessed faces. An unloaded stretch shortens or ends a ray. A miss cannot establish what lies behind the first hit. The index retains up to 12,288 observations per agent for at most 1,200 ticks and limits the pending edge queue to 1,536 entries. Queries for specific materials can use recent reports from other residents. A report can age out, and the observed face may have changed.

Keep movement and interaction separate. Validate each new foothold, the view of a block, the tool and the ordinary interaction range. A miner reserves an exposed target during the approach. A resident returning to the yard remembers dead ends for that trip. A crowded stair can clear before the route needs a repair. A repair consumes carried material. A route that cannot be established can fail and yield to the next job. Keep the shared map, landmarks and construction receipts as the durable records.

The desktop stores named rectangles and proposed routes per world identity and dimension. A new world with the same terrain seed starts with an empty plan list. An observed building's rotated entrance provides the default approach. Preview a path or gated wall against observed heights, split it at corners, grade changes and the site-work length limit, and review each order individually. The desktop holds progress marks. The server remains responsible for occupancy checks, actual work and material debits. A house selection supplies a center to Studio. A saved area conveys no build authority.

## Tradeoffs

Coverage improves with movement and time. There is no promise that every exposed face has been sampled simultaneously. Estimates may require fresh exploration and a level work lane. A manual completion mark can differ from the current terrain if a structure changes. Review that section before continuing.
