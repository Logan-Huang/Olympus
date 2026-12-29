package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** One local bake between construction jobs. The worker discards a yielded child,
 * so keep the paid table and its pickup in the same action as the recipe. */
final class WorkerBread implements Skill {
    private static final Set<String> WHEAT_PRODUCTS = Set.of("wheat", "hay_block", "target", "straw_bed",
            "cake", "packed_mud", "mud_bricks", "mud_brick_stairs", "mud_brick_slab", "mud_brick_wall");

    static boolean reserved(Map<String, Integer> due) {
        return WHEAT_PRODUCTS.stream().anyMatch(item -> due.getOrDefault(item, 0) > 0);
    }

    record Pack(int wheat, int bread, int tables) {
        static Pack read(List<CraftPlan.Stack> slots) {
            var counts = StorageLedger.totals(slots);
            return new Pack(counts.getOrDefault("wheat", 0), counts.getOrDefault("bread", 0),
                    counts.getOrDefault("crafting_table", 0));
        }

        boolean paid(Pack after) {
            return after.wheat == wheat - 3 && after.bread == bread + 1 && after.tables == tables;
        }
    }

    private final Skill bake;
    private final Pack before;
    private int ticks;

    private WorkerBread(Skill bake, Pack before) {
        this.bake = bake;
        this.before = before;
    }

    static Skill choose(Pack before, Supplier<Skill> local, Supplier<Skill> field) {
        if (before.bread > 0) return null;
        if (before.wheat < 3) return field.get();
        var bake = local.get();
        // Borrow a reachable table or set down one already in the worker's pack.
        if (!(bake instanceof Workbench || bake instanceof Workshop.BenchJob && before.tables > 0)) return null;
        return new WorkerBread(bake, before);
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        // Before placing or opening a bench a fresh ration can still take precedence.
        return (ticks == 0 || bake instanceof Workbench) && p.containerMenu == p.inventoryMenu && !p.isUsingItem();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 240) return Outcome.FAILED;
        if (ticks == 1 && (!MealRequests.needs(p) || !p.onGround() || !Farm.ready(p) || MealRun.portions(p) > 0
                || !before.equals(Pack.read(MenuActions.inventory(p))))) return Outcome.FAILED;
        var result = bake.tick(p);
        if (result != Outcome.SUCCESS) return result;
        if (!before.paid(Pack.read(MenuActions.inventory(p)))) return Outcome.FAILED;
        Olympus.LOG.info("event=worker_bread agent={} wheat=3 bread=1 tables={}", p.getScoreboardName(), before.tables);
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return bake.detail(); }
    @Override public void stop(EntityPlayerMPFake p) { bake.stop(p); }
}
