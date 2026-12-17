package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

/** The side builders each supply twelve planks. The foreman owns the stations, entrance and light. */
final class BaseSupplies extends JobSteps {
    private enum Stage { COUNT, PLANKS, TABLE, STICKS, RETURN, INSTALL, PICK, DOOR, QUARRY, HOME, FURNACE, SET, SMELT, TORCH, DONE }
    private final Tasks tasks;
    private final boolean leader;
    private final BlockPos origin;
    private Stage stage = Stage.COUNT;
    private String wood;
    private boolean lit;
    private boolean noStone;

    BaseSupplies(Tasks tasks, BlockPos origin, boolean leader) {
        this.tasks = tasks;
        this.origin = origin;
        this.leader = leader;
    }

    @Override String name() { return "supplying " + stage; }
    boolean lit() { return lit; }
    String wood() { return wood; }

    @Override Skill next(EntityPlayerMPFake player) {
        var inventory = MenuActions.inventory(player);
        var yard = origin.offset(1, 0, -3);
        var furnace = yard.east(2);
        while (true) {
            switch (stage) {
                case COUNT -> {
                    int planks = inventory.stream().filter(s -> s.id().endsWith("_planks") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    String door = inventory.stream().map(CraftPlan.Stack::id)
                            .filter(id -> id.endsWith("_door") && !id.contains(":")).findFirst().orElse(null);
                    if (leader && door != null && planks >= 6) {
                        wood = door.substring(0, door.length() - 5);
                        lit = player.getInventory().countItem(Items.TORCH) > 0;
                        return null;
                    }
                    if (!leader && planks >= 12) return null;
                    int logs = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    int missing = (leader ? 7 : Math.ceilDiv(12 - planks, 4)) - logs;
                    stage = Stage.PLANKS;
                    if (missing > 0) return tasks.nearbyWood(missing);
                }
                case PLANKS -> {
                    stage = leader ? Stage.TABLE : Stage.DONE;
                    int planks = inventory.stream().filter(s -> s.id().endsWith("_planks") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    return tasks.craft("planks", leader ? 6 : Math.ceilDiv(12 - planks, 4));
                }
                case TABLE -> {
                    stage = Stage.STICKS;
                    return tasks.craft("crafting_table", 1);
                }
                case STICKS -> {
                    stage = Stage.RETURN;
                    return tasks.craft("sticks", 1);
                }
                case RETURN -> {
                    stage = Stage.INSTALL;
                    return new Walk(yard, 0.6);
                }
                case INSTALL -> {
                    stage = Stage.PICK;
                    return tasks.place("crafting_table", yard.west(2));
                }
                case PICK -> {
                    stage = Stage.DOOR;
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
                    return tasks.place("furnace", furnace);
                }
                case SMELT -> {
                    stage = Stage.TORCH;
                    return tasks.smelt("charcoal", 1, furnace);
                }
                case TORCH -> {
                    stage = Stage.DONE;
                    return tasks.craft("torch", 1);
                }
                case DONE -> {
                    lit = player.getInventory().countItem(Items.TORCH) > 0;
                    return null;
                }
            }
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
