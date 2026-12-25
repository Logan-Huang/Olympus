# Claude assignment · Finish two snowy builds with 25 bots

Use **exactly 10 subagents** for this job. You are the lead, separate from the ten. Give each agent one numbered assignment below, start all ten investigations in parallel if capacity permits, and reuse those agents for follow-up. Queue the remainder if concurrency is limited. Ask for code, tests and results. Integrate the changes yourself and run the combined scenario. Do not stop at an audit or ten plans.

## Goal and evidence

Get two simultaneous survival orders to finish reliably after a restart. Measure the time spent making actual progress, especially during the last dozen placements. Fix the largest reproducible delays while preserving safety, exact geometry, real inventory costs and player control.

On December 23 the same 25 residents resumed both builds at 19:01 Eastern. Frostpine Lodge, a 26 × 14 × 13 build, resumed at 476/1,240. Its remaining bill included 346 spruce planks, 190 spruce logs, 130 stone bricks and 82 glass. Northwind Cottage resumed at 130/142 with 12 sandstone left. After about 50 seconds the totals were 477 and 131. During that interval the server logged 12 furnace and three crafting-table installation failures mentioning `no safe side alcove`, 68 `no reachable click` deferrals and 57 `cannot reach` deferrals. Three positions two blocks below the larger plan origin accounted for 46 deferrals. These counts are repeated log events, not unique jobs. Establish which delays actually block progress.

By 19:04:15 Frostpine had reached 485 with eight more stone bricks verified. Northwind remained at 131 with 11 sandstone outstanding. Workers repeatedly deferred upper cells at local Y=5, X=2..4, Z=0..1 and 5..6. Treat repeated aim failures and insufficient materials as separate hypotheses.

## Reproduction for agents 1, 4, 5 and 10

Use this compact cottage for the small order in a disposable world. Each column below is a separate horizontal layer. Within each layer X increases rightward and Z increases down the page from zero. A dot is air, L is a vertical spruce log, S is sandstone, P is spruce planks and C is a crafting table. Totals are 91 sandstone, 32 planks, 18 logs and one table.

```text
Y=0      Y=1      Y=2      Y=3      Y=4      Y=5
LSSSSSL  L.....L  L.....L  PPPPPPP  .S...S.  ..SSS..
.SSSSS.  .LS.SL.  .LS.SL.  PLSPSLP  .SS.SS.  ..SSS..
.SPPPS.  .SP..S.  .S...S.  PS...SP  .S...S.  ..SSS..
.SPPPS.  .S..PS.  .......  PS...SP  .S...S.  ..SSS..
.SPPPS.  .SC.PS.  .S...S.  PS...SP  .S...S.  ..SSS..
.SSSSS.  .LSSSL.  .LS.SL.  PLSSSLP  .SSSSS.  ..SSS..
.......  .......  .......  P.....P  .S...S.  ..SSS..
```

For a controlled 130/142 start leave out the two 3 × 2 end strips on Y=5. This is a reconstruction from the planned geometry and repeated deferrals. The exact live placement sequence is unknown. First give three test workers the twelve missing sandstone in a separate placement-only check, with ordinary survival access to scaffold stock. Then run the combined scenario with gathering and crafting enabled from raw resources. Offset the smaller origin by (+23, 0, +17) from the larger one. Never hardcode the fixture positions in production.

## Before editing

Read `AGENTS.md`, `docs/PROGRESS.md`, `docs/SESSION_HANDOFF.md`, `docs/SURVIVAL_RULES.md` and the relevant sections of `docs/TESTING.md`. Inspect Git. The tested server includes local changes beyond `a262688020bfc18acbed13eddc90451571f5bef6`. Check for `SchematicPlan.indoorAir`, `Place.stationSnow`, `SchematicBreak.snowOnly`, `SchematicChests.java` and the `winter` and `drift` cases in `SchematicProbe`.

If these are already present, work from a private copy of that exact source state. If starting from the supplied archive, use an isolated checkout of the base commit above, run `git apply --check olympus-server-baseline.patch` and apply it once with `git apply olympus-server-baseline.patch`. Do not apply the patch over a checkout with these changes. If the baseline is missing and no patch is available, report the missing files before editing. Never discard existing changes. Separate the supplied baseline from your own diff.

**The lead alone edits shared integration files** including `SchematicBuild.java`, `AgentManager.java`, `Claims.java`, `SchematicProbe.java`, `ServerScenario.java`, `server/run.gradle` and shared docs. Give subagents isolated workspaces based on the same snapshot. Each owns its listed files and uniquely named new helpers and tests. Have them return a small call-site diff for you to apply in shared files. Agree on the data each helper needs before implementation. Avoid duplicate schedulers and separate copies of the same inventory ledger.

## Assign each brief to one subagent

1. **Reproduce the stall.** Own a new disposable two-site probe under `server/src/smoke`. Use 25 real simulated survival residents, a partially built spruce lodge with a workshop and an adjacent almost-complete sandstone cottage, overlapping work areas, uneven support below floor level, one- and two-layer snow and some obstructed workstations. Preserve separate valid footprints. Stage only the documented initial state and accessible raw inputs. Include enough supplies for a solvable test. Capture baseline results before the lead integrates fixes. Add a diagnostic every 200 work ticks showing each site's verified delta, outstanding materials, active workers, failed reasons and most retried cells. Keep all test setup outside production.
2. **Give builders nearby work.** Trace `SchematicBuild.select`, the frontier, parked cells and worker claims. Own a bounded candidate-ranking helper. Prefer a legal, unclaimed placement from the actual eye position with materials in hand before walking, changing floors or building a pillar. Then rank reachable short routes and useful clusters. Preserve prerequisite ordering. Test two builders on opposite ends, conflicting claims and an unreachable nearest cell with a valid alternative. Measure walking ticks per verified block.
3. **Recover foundation work.** Own `SchematicSight` and a new foundation helper. Trace repeated attempts at relative offsets (26, −2, 5), (21, −2, 2) and (20, −2, 1) from the lodge origin. Establish whether each is a temporary support, yard job, footing or stale claim before changing a rule. Reproduce a concealed gap beneath a lip. Survey from a legal stance, fill required gaps in order and avoid sealing access. Test an already sound foundation and an unseen cavity. Never read through floors, excavate a finished floor as a shortcut or skip a required support.
4. **Make awkward clicks work.** Own `SchematicPlace` and its tests. Diagnose `no reachable click` on glass, planks, roof edges and upper sandstone corners. Distinguish occlusion, missing support, actor collision and stale aim. Try exposed faces from the current eye with a bounded ray budget, revalidate after movement and abandon a stale stance. Test a teammate crossing the ray and a protected or obstructed target. Count attempts and successful placements.
5. **Reuse scaffolds and escape pockets.** Own `SchematicRoute` and a temporary-support planner. Share safe existing footing where possible. Work nearby cells before dismantling a pillar. Never remove support under another resident, trap a builder, leave scaffolding behind or mine the intended house. Test a recessed window and the last upper corner with two workers. Compare scaffold placements, removals and repeated same-cell cycles. Keep the existing wall limit.
6. **Find a usable workshop.** Own `Workshop` and `Place`. Reproduce furnace and bench installation when surrounded by two reserved yards and drifting snow. Prefer a known, accessible, permitted shared station. If all adjacent spots fail, walk to a bounded alternative outside both yards, revalidate it and retry. Distinguish lack of a legal location from missing tools or fuel. Prove a fallback succeeds and a fully protected case exits without spamming identical attempts. Preserve the indoor and roof snow rules.
7. **Keep furnaces productive.** Own `SchematicCraft`, `Smelt` and `SmeltPlan`. Trace the path from sand to glass and cobblestone to stone bricks. Measure current batch sizes and fuel consumption. Process sensible batches for remaining unreserved demand, collect outputs correctly and release station reservations after interruptions. Test two workers competing for a kiln, a partial batch, lost access and a full pack. Account for fuel, inputs and output exactly once.
8. **Deliver materials to the right crew.** Own `SchematicMaterials`, `MaterialTrip` and `HaulRounds`. Trace usable personal stock, reported shared stock, in-flight gathering and actual delivery. Avoid double counting and stale reservations. Test a nearby supplier with materials, an out-of-range carrier and a dead or reassigned courier. Give the last sandstone delivery a real destination. Verify the recipient can spend the items and the supplier no longer owns them. Keep private storage private.
9. **Keep both crews working.** Own `CrewOrder`, `SupplyRoster` and a narrow assignment helper. Separate real idleness from combat, hunger, shelter and productive supply trips. Let eligible volunteers take useful placement, sourcing or hauling jobs without starving the smaller site. Resume after hostile mobs or crater repair. Preserve manual orders and explicit stops. Test 25 residents with two projects, then stop one and prove it stays stopped while the other continues. Report useful work ticks and assignment churn per site.
10. **Verify restart and final cleanup independently.** Own a separate restart/cleanup probe and test-only assertions. Save mid-job with an active furnace, temporary footing and indoor snowfall. Reload the disposable world and verify identities, inventory accounting, original order fingerprints, no duplicate orders and no stale claims. Inspect the final block states and usable paired chests. Check the interior is clear, roof snow depths are unchanged under controlled weather and there is no leftover scaffold. Fail if the dashboard says finished while the physical work is incomplete. Review the combined diff for survival violations.

## Lead integration and acceptance

- Coordinate expensive fixtures centrally. Give each run separate outputs and a fresh disposable world. Use JDK 25 and the checked-in wrapper, `gradlew.bat` on Windows or `./gradlew` elsewhere. Follow the repository's EULA and fixture requirements. No external AI calls during tests. No live worlds, credentials, deployment, restart of the player's game, pushes or edits to the user's working branch.
- Run the new probe on the baseline, then the combined patch with the same starting geometry, inventories, rate, seeds and budgets. Preserve a reproducible failing case. Do not use teleports, free resources during play, hidden terrain reads, direct block writes in production, forced completion, reduced targets or longer timeouts to obtain a pass. Keep per-tick work bounded and all game mutations on the server thread.
- Aim for **both orders finished in three consecutive combined runs**. Include an uninterrupted run, a mid-build restart and a run with a temporary hostile interruption. Reproduce each variant before and after. Flag any 1,200 consecutive work ticks without a verified placement on an unfinished, unpaused site. Explain the actual blocker, including productive supply work when relevant. Count downtime separately. If a run times out, report exact remaining coordinates, materials and last worker actions. Never count a timed-out run as a completion.
- Run `build`, `:server:smokeBase`, `:server:smokeWilderness -PwildernessSeed=1`, `:server:smokeCoordination`, `:server:smokeSchematicResume` and the affected checks in `docs/TESTING.md`. Run each of the following as its own wrapper invocation so the properties stay separate.

```text
:server:smokeSchematic -PschematicHands=winter -PschematicCrew=2
:server:smokeSchematic -PschematicHands=drift -PschematicCrew=4
:server:smokeSchematic -PschematicHands=snow -PschematicCrew=5
:server:smokeSchematic -PschematicHands=wall -PschematicCrew=1
:server:smokeSchematicLarge -PschematicTicks=6000
```

Return one reviewed incremental patch, the command for the new fixture, each agent's finding and a before/after table by site and scenario. Include verified placements, elapsed work ticks, longest gap, repeated failed clicks, station failures, scaffold churn, deaths and server tick cost. The 6,000-tick large check measures throughput only. Update progress, handoff and testing docs. Explicitly list unsolved blockers and tests you could not run.
