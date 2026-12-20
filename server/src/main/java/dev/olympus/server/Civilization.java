package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/** Standing personal goals. Recompute dependencies from the player's saved inventory every decision. */
final class Civilization {
    record Goal(String objective, List<String> steps, int current, String progress, String waiting) {
        Goal { steps = List.copyOf(steps); }
        Goal waiting(String reason) { return new Goal(objective, steps, current, progress, reason); }
    }
    record Decision(Goal goal, Skill action) {}
    private static final List<String> MINE = List.of("Collect timber", "Prepare boards, sticks and a table",
            "Make a wooden pickaxe", "Mine three stone", "Upgrade to a stone pickaxe",
            "Find three raw iron and furnace stone", "Smelt iron", "Craft an iron pickaxe",
            "Descend safely, mine exposed diamond ore and collect the drop");
    private static final List<String> WOOD = List.of("Fell trees", "Saw planks", "Reserve logs for construction");
    static final List<String> HOUSE = List.of("Survey a site", "Level the building area", "Gather materials",
            "Craft supplies", "Build the shelter", "Check the finished shelter");

    private Civilization() {}

    static boolean miner(Agent a) {
        return switch (a.slot()) { case "Hades", "Hephaestus", "Poseidon", "Orion" -> true; default -> false; };
    }

    static Direction heading(Agent a, int turns) {
        Direction initial = switch (a.slot()) {
            case "Hades" -> Direction.EAST;
            case "Orion" -> Direction.NORTH;
            case "Hephaestus" -> Direction.WEST;
            default -> Direction.SOUTH;
        };
        for (int i = 0; i < Math.floorMod(turns, 4); i++) initial = initial.getClockWise();
        return initial;
    }

    static Decision plan(Agent a, EntityPlayerMPFake p, Tasks tasks, int failures, int turns, MineTrail trail,
                         boolean forIron) {
        return plan(a, p, tasks, failures, turns, trail, forIron, null);
    }

    static Decision plan(Agent a, EntityPlayerMPFake p, Tasks tasks, int failures, int turns, MineTrail trail,
                         boolean forIron, Landmarks landmarks) {
        return plan(a,p,tasks,failures,turns,trail,forIron,landmarks,false);
    }

    static Decision toolMaterials(Agent a, EntityPlayerMPFake p, Tasks tasks, MineTrail trail, boolean diamond) {
        return plan(a,p,tasks,0,0,trail,!diamond,null,true);
    }

    /** The full diamond plan for any crew member, miner or not (DiamondOrder). Retries rotate the heading. */
    static Decision diamonds(Agent a, EntityPlayerMPFake p, Tasks tasks, int failures, int turns, MineTrail trail,
                             Landmarks landmarks) {
        return plan(a, p, tasks, failures, turns, trail, false, landmarks, true);
    }

    private static Decision plan(Agent a, EntityPlayerMPFake p, Tasks tasks, int failures, int turns, MineTrail trail,
                                 boolean forIron, Landmarks landmarks, boolean toolTrip) {
        var inv = p.getInventory();
        // Leave two slots for ore and a last pickup on the way out.
        if (trail.returning() || trail.active() && Prospect.packHeavy(p)) {
            var retreat = trail.retrace(tasks, p, trail.newGems(inv.countItem(Items.DIAMOND)), true);
            if (retreat != null) return retreat;
        }
        if (failures >= 4 && failures % 4 == 0) {
            var retreat = trail.backtrack(tasks, p);
            if (retreat != null) return new Decision(new Goal("Find a new mining route",
                    List.of("Backtrack to a previous tread", "Try a different direction"),
                    0, "Previous tunnel blocked", ""), retreat);
            return new Decision(new Goal("Find a new route", List.of("Look for safe ground", "Move and reassess supplies"),
                    0, "Previous approaches blocked", ""), new Relocate(tasks.claims()));
        }
        int logs = 0;
        int planks = 0;
        for (var stack : inv.getNonEquipmentItems()) {
            if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
            if (stack.is(ItemTags.PLANKS)) planks += stack.getCount();
        }
        // A crew member deep down its own staircase keeps mining rather than walking out for boards.
        // Short masonry trips near the surface still restock timber as before.
        boolean deep = trail.active() && trail.length() >= 8 && p.getBlockY() < 48;
        if (!forIron && !miner(a) && !toolTrip && !deep) {
            int reserve = switch (a.slot()) { case "Artemis", "Hermes", "Iris" -> 12; default -> 6; };
            int boards = a.slot().equals("Athena") ? 32 : 16;
            int step = planks < boards ? (logs == 0 ? 0 : 1) : logs < reserve ? 2 : 3;
            var goal = new Goal("Stock the settlement", WOOD, step,
                    logs + "/" + reserve + " logs · " + planks + "/" + boards + " boards", "");
            Skill action = switch (step) {
                case 0 -> tasks.forage(a, p, Math.ceilDiv(boards - planks, 4), failures);
                case 1 -> tasks.craft("planks", Math.min(logs, Math.ceilDiv(boards - planks, 4)));
                case 2 -> tasks.forage(a, p, reserve - logs, failures);
                default -> null;
            };
            return new Decision(goal, action);
        }
        var direction = heading(a, turns);
        int stone = Prospect.stone(p);
        int raw = inv.countItem(Items.RAW_IRON);
        int ingots = inv.countItem(Items.IRON_INGOT);
        int diamonds = forIron ? 0 : inv.countItem(Items.DIAMOND);
        boolean ironPick = FieldKit.advancedPick(p);
        boolean stonePick = FieldTools.redundant(p, "stone_pickaxe");
        boolean woodPick = FieldTools.redundant(p, "wooden_pickaxe");
        int sticks = inv.countItem(Items.STICK);
        int stage = diamonds >= 8 ? MINE.size() : ironPick && !forIron ? 8 : ingots >= 3 ? 7 :
                raw + ingots >= 3 && (stone >= 8 || inv.countItem(Items.FURNACE) > 0
                        || Workshop.visible(p, Blocks.FURNACE) != null) ? 6 :
                stonePick || ironPick ? 5 : stone >= 3 ? 4 : woodPick ? 3 : 2;
        var reserve = FieldKit.reserve(p, trail);
        if (!forIron && (stage == 5 || stage >= 8) && !trail.active()
                && (trail.restock() || diamonds > 0 || p.getBlockY() >= 50)) {
            var pack = pack(a, p, tasks, direction, failures, trail, reserve, planks, stone);
            if (pack != null) return pack;
        }
        // Don't manufacture a stone spare while carrying a useful iron or diamond pick.
        // Walk home before the last safe cuts, then use the worn tool for shallow iron work.
        boolean conserve = stage == 8 && reserve.protectPick();
        if (conserve && trail.active() && reserve.stopCutting()) {
            var retreat = trail.retrace(tasks, p, false, true);
            if (retreat != null) return retreat;
        }
        if (conserve) stage = 5;
        Skill action = null;
        if (stage == 8 || stage == 5 || stage == 3) {
            if (!forIron && landmarks != null) {
                // A blocked face high in a fresh staircase is a reason to turn, not to climb home (benchmark: one
                // "no dry bridge approach" at Y 50 walked Hades back to the surface). The fourth failure backtracks
                // six treads into a new branch (above); only after six give up on this staircase.
                if (p.getBlockY() >= 48 && failures >= 6 && trail.active()) {
                    var homeward = trail.retrace(tasks, p, false, true);
                    if (homeward != null) return homeward;
                }
                var site = landmarks.prospect(p, tasks, trail, stage, failures);
                if (site != null) return site;
            }
            if (!forIron && failures == 0 && !trail.newGems(diamonds)) {
                var resume = trail.resume(p.blockPosition());
                if (resume != null) return new Decision(new Goal("Resume the mining route",
                        List.of("Return to the last tread"), 0, "Workshop detour", ""), resume);
            }
            // Keep fuel for iron and the next set of tool handles before spending surplus on lighting.
            int fuel = inv.countItem(Items.COAL) - (ironPick ? 0 : 1);
            if (stage >= 5 && p.getBlockY() < 55 && fuel > 0 && inv.countItem(Items.TORCH) == 0
                    && (sticks > 2 || planks >= 10) && failures == 0
                    && reserve.canSpend(sticks <= 2 ? 2 : 0, sticks <= 2 ? 0 : Math.min(4, sticks - 2))) {
                action = sticks <= 2 ? tasks.craft("sticks", 1)
                        : tasks.craft("torch", Math.min(4, Math.min(fuel, sticks - 2)));
            } else {
                var branch = trail.branch(p.blockPosition(), direction);
                if (branch == null) {
                    var retreat = trail.backtrack(tasks, p);
                    if (retreat != null) return new Decision(new Goal("Find a new mining route",
                            List.of("Retrace the exhausted branch", "Turn into fresh rock"),
                            0, "No unexplored approaches here", ""), retreat);
                    // Disconnected from a remembered return route, try to climb out of a dry or flooded pocket.
                    if (failures >= 2) trail.retry(p.blockPosition(), direction);
                }
                action = new Prospect(tasks, branch == null ? direction : branch, failures >= 2, trail,
                        forIron || conserve ? Prospect.Goal.IRON : Prospect.Goal.DIAMOND);
            }
        } else if (stage < MINE.size()) {
            boolean furnace = stage == 6;
            var kiln = furnace ? Workshop.visible(p, Blocks.FURNACE) : null;
            boolean needTable = !furnace || kiln == null && inv.countItem(Items.FURNACE) == 0;
            boolean table = needTable && Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
            if (!forIron && landmarks != null && !trail.active() && failures == 0
                    && p.getBlockY() >= 48 && (furnace && kiln == null && inv.countItem(Items.FURNACE) == 0
                    || !furnace && !table && inv.countItem(Items.CRAFTING_TABLE) == 0 && sticks >= 2
                    && (stage != 2 || planks >= 3))) {
                var station = landmarks.station(p, tasks,
                        furnace ? LandmarkBook.Kind.FURNACE : LandmarkBook.Kind.BENCH);
                if (station != null) return station;
            }
            int boards = (needTable && !table && inv.countItem(Items.CRAFTING_TABLE) == 0 ? 4 : 0)
                    + (furnace ? inv.countItem(Items.COAL) > 0 ? 0 : 2 : sticks >= 2 ? 0 : 2)
                    + (stage == 2 ? 3 : 0);
            // Carry enough wood for the portable bench, replacement tools, torches and fuel.
            if (stage == 2 && stone == 0 && failures < 2)
                boards = Math.max(boards, (table || inv.countItem(Items.CRAFTING_TABLE) > 0 ? 24 : 28) - Math.min(sticks, 2));
            // Fall back to a shorter expedition if a sparse forest cannot support a full kit.
            if (stage == 2 && (failures > 0 || planks >= 18 && planks < 24 && logs == 0))
                boards = Math.min(boards, (table || inv.countItem(Items.CRAFTING_TABLE) > 0 ? 12 : 16) - Math.min(sticks, 2));
            if (planks + logs * 4 < boards) {
                stage = 0;
                action = tasks.forage(a, p, Math.ceilDiv(boards - planks - logs * 4, 4), failures);
            } else if (planks < boards) {
                stage = 1;
                action = tasks.craft("planks", Math.ceilDiv(boards - planks, 4));
            } else if (!furnace && sticks < 2) {
                if (stage == 2) stage = 1;
                action = tasks.craft("sticks", 1);
            } else if (furnace) {
                action = kiln != null ? tasks.smelt("iron_ingot", 3 - ingots, kiln)
                        : inv.countItem(Items.FURNACE) > 0 ? Workshop.furnace(tasks, p, direction, trail)
                        : Workshop.craft(tasks, p, direction, "furnace", 1, trail);
            } else {
                action = Workshop.craft(tasks, p, direction,
                        stage == 7 ? "iron_pickaxe" : stage == 4 ? "stone_pickaxe" : "wooden_pickaxe", 1, trail);
            }
        }
        var ascent = trail.retrace(tasks, p, trail.newGems(diamonds), stage == 0 || trail.length() >= 480 || inv.getFreeSlot() < 0);
        if (ascent != null) return ascent;
        if (conserve) return new Decision(new Goal("Prepare for the next mine trip",
                List.of("Collect iron nearby", "Keep a safe route home"),
                0, reserve.cuts() + " cuts left · " + reserve.returnCuts() + " reserved", ""), action);
        String progress = stage < 3 ? logs + " logs · " + planks + " boards · " + sticks + " sticks"
                : "Y " + p.getBlockY() + " · " + stone + " stone · " + raw + " raw iron · " + ingots
                + " ingots · " + diamonds + " diamonds";
        return new Decision(new Goal("Mine diamonds", MINE, stage, progress, ""), action);
    }

    private static Decision pack(Agent agent, EntityPlayerMPFake p, Tasks tasks, Direction heading, int failures,
                                 MineTrail trail, MiningReserve reserve, int planks, int stone) {
        int missing = reserve.packingBoards() - reserve.timber();
        int stage;
        Skill action;
        if (missing > 0) {
            stage = 0;
            action = tasks.forage(agent, p, Math.ceilDiv(missing, 4), failures);
        } else if (reserve.sticks() < 4) {
            stage = 1;
            action = planks < 2 ? tasks.craft("planks", 1) : tasks.craft("sticks", 1);
        } else if (trail.restock() && stone >= 3 && !FieldTools.redundant(p, "stone_pickaxe") && failures < 2) {
            stage = 2;
            action = !reserve.bench() && planks < 4 ? tasks.craft("planks", 1)
                    : Workshop.craft(tasks, p, heading, "stone_pickaxe", 1, trail);
        } else return null;
        return new Decision(new Goal("Resupply before the next expedition",
                List.of("Gather spare timber", "Prepare four handles", "Pack a stone pickaxe"), stage,
                reserve.timber() + " boards in timber · " + reserve.sticks() + " sticks", ""), action);
    }
}
