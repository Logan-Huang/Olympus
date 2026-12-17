package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

/** Each builder supplies its own columns. The foreman owns the stations, entrance and light. */
final class BaseSupplies extends JobSteps {
    private enum Stage { COUNT, AXES, PLANKS, MILL, TABLE, STICKS, RETURN, INSTALL, PICK, DOOR, QUARRY, HOME, FURNACE, SET, SMELT, TORCH, DONE }
    private final Tasks tasks;
    private final boolean leader;
    private final BlockPos origin;
    private final BuildLayout layout;
    private final int needed;
    private final CrewReports reports;
    private final int index;
    private final int coverage;
    private boolean redirected;
    private boolean outfitted;
    private int batches;
    private Stage stage = Stage.COUNT;
    private String wood;
    private boolean lit;
    private boolean noStone;
    private boolean hearth;
    private HouseTimber timber;

    BaseSupplies(Tasks tasks, BlockPos origin, BuildLayout layout, int index, CrewReports reports,
                 int extraPlanks, int coverage) {
        this.reports = reports;
        this.index = index;
        this.tasks = tasks;
        this.origin = origin;
        this.coverage = coverage;
        this.leader = index == 0 && coverage < 0;
        this.layout = layout;
        this.needed = layout.plankCount(index) + extraPlanks;
    }

    @Override String name() { return "supplying " + stage; }
    boolean harvesting() { return stage == Stage.COUNT || stage == Stage.PLANKS; }
    boolean seekingWood() { return stage == Stage.PLANKS; }

    boolean lit() { return lit; }
    HouseTimber timber() { return timber; }
    String wood() { return wood; }

    @Override Skill next(EntityPlayerMPFake player) {
        var inventory = MenuActions.inventory(player);
        var yard = SiteSurvey.at(origin, layout, layout.center(), 0, -3);
        var furnace = SiteSurvey.at(origin, layout, layout.center() + 2, 0, -3);
        while (true) {
            switch (stage) {
                case COUNT -> {
                    if (layout.house()) {
                        var cost = new java.util.HashMap<>(layout.cost(index));
                        if (coverage >= 0) layout.cost(coverage).forEach((id, qty) -> cost.merge(id, qty, Integer::sum));
                        // Budget two sticks recipes, a pickaxe, furnace fuel and two charcoal inputs.
                        hearth = leader && layout.local().lodge() && player.getInventory().countItem(Items.TORCH) < 5;
                        if (hearth) {
                            cost.merge("oak_planks", 9, Integer::sum);
                            cost.merge("oak_log", 2, Integer::sum);
                        }
                        timber = HouseTimber.reserve(cost, inventory, leader);
                        batches = timber.batches();
                        if (index > 0 && layout.local().lodge() && !outfitted && timber.logs() >= 35) {
                            // Use the foreman's measured, installed table. Gather in short batches until
                            // the yard is free. Recount after spending two real logs on a pair of axes.
                            int raw = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                                    .mapToInt(CraftPlan.Stack::count).sum();
                            if (inventory.stream().anyMatch(s -> s.id().endsWith("_axe"))) outfitted = true;
                            else if (raw >= 3 && reports.bookYard(index)) {
                                stage = Stage.AXES;
                                return new LoggingTools();
                            } else if (raw < 40) return new SupplyTrip(tasks.gather(12, null));
                        }
                        stage = timber.logs() > 64 ? Stage.COUNT : Stage.PLANKS;
                        if (timber.logs() > 0) return new SupplyTrip(tasks.gather(Math.min(64, timber.logs()), null));
                        continue;
                    }
                    int planks = inventory.stream().filter(s -> s.id().endsWith("_planks") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    String door = inventory.stream().map(CraftPlan.Stack::id)
                            .filter(id -> id.endsWith("_door") && !id.contains(":")).findFirst().orElse(null);
                    if (leader && door != null && planks >= needed) {
                        wood = door.substring(0, door.length() - 5);
                        lit = layout.local().light() != null && player.getInventory().countItem(Items.TORCH) > 0;
                        return null;
                    }
                    if (!leader && planks >= needed) return null;
                    int logs = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    // Table, sticks, pickaxe, door batch and one plank of furnace fuel.
                    int extras = leader ? (layout.local().light() != null ? 16 : 15) : 0;
                    batches = Math.max(0, Math.ceilDiv(needed + extras - planks, 4));
                    int missing = batches + (leader && layout.local().light() != null ? 1 : 0) - logs;
                    stage = Stage.PLANKS;
                    if (missing > 0) return new SupplyTrip(tasks.gather(missing, null));
                }
                case AXES -> {
                    reports.leaveYard(index);
                    outfitted = true;
                    stage = Stage.COUNT;
                }
                case PLANKS -> {
                    stage = Stage.MILL;
                    // The last loose log or a falling sapling can change inventory during a craft.
                    if (leader && layout.house()) return new WorkYard(origin, layout, 0.6);
                }
                case MILL -> {
                    stage = leader ? Stage.TABLE : layout.house() ? Stage.STICKS : Stage.DONE;
                    if (batches > 64) {
                        stage = Stage.MILL;
                        batches -= 64;
                        return tasks.craft("planks", 64);
                    }
                    if (batches > 0) return tasks.craft("planks", batches);
                }
                case TABLE -> {
                    stage = Stage.STICKS;
                    if (timber != null && !timber.table()) continue;
                    return tasks.craft("crafting_table", 1);
                }
                case STICKS -> {
                    stage = leader ? layout.house() ? Stage.INSTALL : Stage.RETURN : Stage.DONE;
                    if (timber != null) {
                        int sticks = timber.sticks() + (hearth ? 2 : 0);
                        if (sticks > 0) return tasks.craft("sticks", sticks);
                        continue;
                    }
                    return tasks.craft("sticks", 1);
                }
                case RETURN -> {
                    stage = Stage.INSTALL;
                    return new Walk(yard, 0.6);
                }
                case INSTALL -> {
                    stage = timber == null || hearth ? Stage.PICK : timber.door() ? Stage.DOOR : Stage.QUARRY;
                    return tasks.place("crafting_table", SiteSurvey.at(origin, layout, layout.center() - 2, 0, -3))
                            .approachFrom(SiteSurvey.at(origin, layout, layout.center() - 1, 0, -3));
                }
                case PICK -> {
                    stage = hearth && !timber.door() ? Stage.QUARRY : Stage.DOOR;
                    return tasks.craft("wooden_pickaxe", 1);
                }
                case DOOR -> {
                    stage = Stage.QUARRY;
                    return tasks.craft("door", 1);
                }
                case QUARRY -> {
                    var door = inventory.stream().map(CraftPlan.Stack::id)
                            .filter(id -> id.endsWith("_door") && !id.contains(":")).findFirst();
                    if (door.isEmpty()) return fail("door batch missing");
                    wood = door.get().substring(0, door.get().length() - 5);
                    if (!hearth && (layout.local().lodge() || layout.local().light() == null)) {
                        stage = Stage.DONE;
                        continue;
                    }
                    stage = Stage.HOME;
                    return new StoneSearch(tasks.quarry(8));
                }
                case HOME -> {
                    stage = noStone ? Stage.DONE : Stage.FURNACE;
                    return new Walk(yard, 0.6);
                }
                case FURNACE -> {
                    stage = Stage.SET;
                    return tasks.craft("furnace", 1);
                }
                case SET -> {
                    stage = Stage.SMELT;
                    return tasks.place("furnace", furnace)
                            .approachFrom(SiteSurvey.at(origin, layout, layout.center() + 1, 0, -3));
                }
                case SMELT -> {
                    stage = Stage.TORCH;
                    return tasks.smelt("charcoal", hearth ? 2 : 1, furnace);
                }
                case TORCH -> {
                    stage = Stage.DONE;
                    return tasks.craft("torch", hearth ? 2 : 1);
                }
                case DONE -> {
                    if (leader && layout.local().lodge()) reports.openYard();
                    lit = layout.local().light() != null && player.getInventory().countItem(Items.TORCH) > 0;
                    return null;
                }
            }
        }
    }

    @Override public void stop(EntityPlayerMPFake player) {
        reports.leaveYard(index);
        super.stop(player);
    }

    private final class LoggingTools extends JobSteps {
        private int step;

        @Override String name() { return "equipping for the timber run"; }

        @Override Skill next(EntityPlayerMPFake player) {
            return switch (step++) {
                case 0 -> new WorkYard(origin, layout, 0.42);
                case 1 -> tasks.craft("planks", 2);
                case 2 -> tasks.craft("sticks", 1);
                case 3 -> tasks.craft("wooden_axe", 2);
                default -> {
                    Olympus.LOG.info("event=timber_tools agent={} axes=2", player.getScoreboardName());
                    yield null;
                }
            };
        }
    }

    /** A stalled worker can ask for one teammate's last successful harvest, then count supplies again. */
    private final class SupplyTrip implements Skill {
        private final Skill harvest;
        private Walk walk;
        private int waiting;
        private int logs;
        private boolean stopped;
        private int settled;
        private java.util.List<CraftPlan.Stack> gathered;

        SupplyTrip(Skill harvest) { this.harvest = harvest; }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (gathered != null) {
                if (!MenuActions.canUseMenu(player) || ++waiting > 60) return Outcome.FAILED;
                var now = MenuActions.inventory(player);
                if (!gathered.equals(now)) {
                    settled = 0;
                    gathered = now;
                }
                return ++settled >= 10 ? Outcome.SUCCESS : Outcome.RUNNING;
            }
            if (!stopped) {
                var result = harvest.tick(player);
                if (layout.house() && harvest instanceof Gather gathering && gathering.collected() > logs) {
                    reports.pickup(index, player.blockPosition());
                    logs = gathering.collected();
                }
                if (result == Outcome.RUNNING) return result;
                if (result == Outcome.SUCCESS) {
                    reports.harvested(index, player.blockPosition());
                    if (layout.house() && !leader) {
                        harvest.stop(player);
                        stopped = true;
                        gathered = MenuActions.inventory(player);
                        return Outcome.RUNNING;
                    }
                    return Outcome.SUCCESS;
                }
                if (redirected || !player.isAlive() || player.getHealth() <= 6 || player.isInLiquid()
                        || player.isOnFire() || !MenuActions.canUseMenu(player) || player.getInventory().getFreeSlot() < 0) {
                    return Outcome.FAILED;
                }
                harvest.stop(player);
                stopped = true;
            }
            if (walk == null) {
                if (waiting++ > 500) return Outcome.FAILED;
                if (waiting % 20 != 1) return Outcome.RUNNING;
                var suggestion = reports.suggestion(index, player.blockPosition());
                if (suggestion == null) return Outcome.RUNNING;
                redirected = true;
                walk = new Walk(suggestion, 2.5);
            }
            var result = walk.tick(player);
            if (result == Outcome.SUCCESS) stage = Stage.COUNT;
            return result;
        }

        @Override public void stop(EntityPlayerMPFake player) {
            if (!stopped) harvest.stop(player);
            if (walk != null) walk.stop(player);
        }

        @Override public String detail() {
            if (gathered != null) return "checking collected supplies";
            if (walk != null) return "following a wood report " + walk.detail();
            return stopped && waiting <= 500 ? "asking the crew for a new location" : harvest.detail();
        }
    }

    /** A shelter without light is still useful if there is no exposed stone. Other errors stop the job. */
    private final class StoneSearch implements Skill {
        private final Quarry search;
        StoneSearch(Quarry search) { this.search = search; }
        @Override public Outcome tick(EntityPlayerMPFake player) {
            var result = search.tick(player);
            if (result == Outcome.FAILED && search.exhausted()) {
                noStone = true;
                return Outcome.SUCCESS;
            }
            return result;
        }
        @Override public void stop(EntityPlayerMPFake player) { search.stop(player); }
        @Override public String detail() { return search.detail(); }
    }
}
