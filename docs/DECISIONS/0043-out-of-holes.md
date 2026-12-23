# 0043 · Out of holes, whatever the job

December 23, 2026 · Implemented locally

A hole one block wide and two deep ended a worker's day. Each job had its own way out or none, most walks were refused at once because no route led out, and the next job in the same hole failed the same way. Of 188 workers put into small holes with an ordinary job, 9 got out and did it.

## Decision

**One watch for every job.** `HoleWatch` goes by what the body does. The feet stay on the same few columns although a walk wants to go further, or a job has just failed there, or there is no job. Only then does it look at the ground, and only ground that leaves the feet nowhere to go counts as a hole. A worker who mines, smelts, hides or waits in a hole asks for no walk and is left alone. A skill that knows its own way out opts out with `leavesHoles()`.

**One way out for all of them.** `HoleExit` does what a player would: a free step, a carried block under the feet, a block out of the wall, a few steps cut into it, or a door that is closed again. `HolePlan` finds the quickest of these and is asked again after every move. It is pure and is tested without a server.

**Only what the body has seen.** `HoleSight` remembers the blocks that a ray from the eyes has reached. The rest is unknown and is looked at before it is cut. A wall with water or lava seen behind it stays shut.

**Building sites avoid holes in the first place.** The crew shares which pockets caught somebody (`SitePits`), does not close a wall while somebody would be shut in, fills what it opened, takes soil only where it leaves no pit (`ShallowCut`) and puts a lid on a cave it has opened (`CaveLid`). A door that nobody can walk up to gets steps (`SiteSteps`).

## What stays closed

Protected ground, containers and finished buildings are never opened. Somebody who does not work on a site first tries without touching its yard. If that fails, the second try may cut bare earth in the path round the house. It never touches the ground plan, or a step or column of the crew.

## Consequences

- A few blocks of earth or stone are left behind or taken out where somebody climbed.
- Following a player used to end the moment the player was out of sight. A follower in a hole may now climb out first and walk to where the player was last seen, for three seconds.
- Water behind a wall that nobody has seen can still flood a hole. A shaft more than 24 blocks deep is not climbed.
