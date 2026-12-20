package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.HashSet;

/** Fill one blast gap, always against a receipt selected by the owning project.
 * All interaction, charge and verification go through ordinary crafting and placement. */
final class BlastRepair implements Skill {
    private final Tasks tasks;
    private final BlockPos target;
    private final String item;
    private final Place place;
    private Skill action;
    private String detail;
    private int ticks;
    private int limit = 440;
    private boolean placing;

    BlastRepair(Tasks tasks, BlockPos target, String item, Direction slope) {
        this.tasks = tasks;
        this.target = target.immutable();
        this.item = item;
        place = tasks.place(item, target).timber(false);
        if (item.endsWith("_stairs") && slope != null) place.slope(slope);
        if (item.endsWith("_door") && slope == Direction.SOUTH) place.southEntry();
        if (item.equals("ladder") && slope != null) place.ladder(slope);
        detail = "repairing " + item + " at " + target.toShortString();
    }

    static boolean affordable(List<CraftPlan.Stack> stock, String item) {
        return stock.stream().anyMatch(s -> s.count() > 0 && (s.id().equals(item)
                || item.endsWith("_planks") && item.equals(CraftPlan.logFamily(s.id()) + "_planks")));
    }

    static boolean visible(EntityPlayerMPFake p, BlockPos target) {
        if (!Protection.permits(p, target)) return false;
        var hit = Sight.ray(p, Vec3.atCenterOf(target));
        return hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(target).isAir();
    }

    boolean reserve(EntityPlayerMPFake p) { return tasks.claims().acquire(p, target, place); }

    /** Never credit a remembered count. One room visit must bring the exact
     * material back into this worker's own inventory before placement. */
    boolean supply(Agent agent, EntityPlayerMPFake p) {
        var need = HouseEnvelope.family(item, "_planks")
                ? Map.of(item, 1, StudioTimber.log(StudioTimber.species(item)), 1) : Map.of(item, 1);
        action = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, need));
        if (action == null) {
            tasks.claims().release(place);
            return false;
        }
        limit = 1400;
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > limit || !BlastDamage.matches(p.level(), target, item) || !Protection.permits(p, target)
                || !reserve(p)) return fail("repair expired, changed or claimed");
        if (action != null) {
            var result = action.tick(p);
            if (result == Outcome.RUNNING) return result;
            var reason = action.detail();
            action.stop(p);
            action = null;
            if (result == Outcome.FAILED) return fail(reason);
            return Outcome.RUNNING;
        }
        if (!placing) {
            var stock = MenuActions.inventory(p);
            if (!affordable(stock, item)) return fail("missing " + item);
            if (!p.isWithinBlockInteractionRange(target, 0)) {
                action = new Walk(target, 2.75);
                return Outcome.RUNNING;
            }
            if (!visible(p, target)) return fail("repair gap not visible");
            if (stock.stream().noneMatch(s -> s.count() > 0 && s.id().equals(item))) {
                action = tasks.craft(new FrameKit.Batch("planks", item, 1, Map.of()));
                return Outcome.RUNNING;
            }
            placing = true;
        }
        var result = place.tick(p);
        if (result == Outcome.SUCCESS) {
            BlastDamage.repaired(p.level(), target);
            detail = "repaired " + item + " at " + target.toShortString();
            Olympus.LOG.info("event=blast_repair agent={} target={} item={}", p.getScoreboardName(),
                    target.toShortString(), item);
        } else if (result == Outcome.FAILED) detail = place.detail();
        return result;
    }

    @Override public String detail() { return action == null ? detail : detail + ", " + action.detail(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (placing || action != null && !(action instanceof Walk)) return false;
        stop(p);
        return true;
    }
    @Override public boolean canResumeAway() { return true; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (action != null) action.stop(p);
        action = null;
        place.stop(p);
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }
}
