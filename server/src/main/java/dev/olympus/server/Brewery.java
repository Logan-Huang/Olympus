package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;

/**
 * The brew job. Check the pack, craft powder, cream, glistering melon, bottles or a stand as needed, fill
 * bottles at visible water, set up or reuse a stand where the worker was asked, brew one batch and collect it.
 */
final class Brewery extends JobSteps {
    private final Tasks tasks;
    private final AlchemyPlan.Brew brew;
    private BlockPos origin;
    private BlockPos stand;
    private BlockPos placing;
    private BrewStand brewing;
    private boolean returned;
    private int stage;
    private int rounds;
    private int ticks;
    private String progress;

    Brewery(Tasks tasks, AlchemyPlan.Brew brew) {
        this.tasks = tasks;
        this.brew = brew;
        progress = "brewing " + brew.title();
    }

    static Brewery of(Tasks tasks, WorkOrder order) {
        return new Brewery(tasks, AlchemyPlan.Brew.named(order.id().substring("brew_".length())));
    }

    /** Rough readiness for choosing a worker: each stage ingredient and a source of bottles and fuel. */
    static int score(EntityPlayerMPFake p, WorkOrder order) {
        var brew = AlchemyPlan.Brew.named(order.id().substring("brew_".length()));
        var stock = stock(p);
        int score = 0;
        for (var item : brew.ingredients()) if (stock.getOrDefault(item, 0) > 0) score += 20;
        if (Potions.count(p, "water") + stock.getOrDefault("glass_bottle", 0) + stock.getOrDefault("glass", 0) > 0) score += 10;
        if (stock.getOrDefault("blaze_powder", 0) + stock.getOrDefault("blaze_rod", 0) > 0) score += 10;
        return score;
    }

    static Map<String, Integer> stock(EntityPlayerMPFake p) {
        var counts = new HashMap<String, Integer>();
        for (var stack : MenuActions.inventory(p))
            if (stack.count() > 0 && !stack.id().contains(":")) counts.merge(stack.id(), stack.count(), Integer::sum);
        return counts;
    }

    @Override public int step() { return stage; }
    @Override String name() { return progress; }
    @Override public String skillName() { return "brew"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 9000) {
            fail("brewing timed out");
            return Outcome.FAILED;
        }
        return super.tick(p);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (brewing != null) return null;
        if (++rounds > 40) return fail("too many preparation steps");
        if (!Farm.ready(p) || !p.onGround()) return fail("need safe footing and a free hand");
        if (origin == null) {
            origin = p.blockPosition().immutable();
            Olympus.LOG.info("event=brew stage=start agent={} potion={} at={}", p.getScoreboardName(), brew.id(),
                    origin.toShortString());
        }
        if (stand == null) stand = Stations.visible(p, Blocks.BREWING_STAND);
        var need = AlchemyPlan.need(brew, stock(p), Potions.count(p, "water"), stand != null);
        stage = 0;
        if (!need.ready()) return fail(AlchemyPlan.reason(brew, need.missing()));
        // Each step re-plans from the actual pack. Two-by-two recipes first, then the table ones.
        if (need.rods() > 0) return tasks.craft("blaze_powder", need.rods());
        if (need.magma()) return tasks.craft("magma_cream", 1);
        var forward = p.getDirection();
        if (need.melon()) return Workshop.craft(tasks, p, forward, "glistering_melon_slice", 1);
        if (need.glassCrafts() > 0) return Workshop.craft(tasks, p, forward, "glass_bottle", need.glassCrafts());
        if (need.stand()) return Workshop.craft(tasks, p, forward, "brewing_stand", 1);
        stage = 1;
        if (need.fill() > 0) {
            progress = "filling bottles for " + brew.title();
            return new FillBottles(tasks.claims(), need.fill());
        }
        if (!returned && p.blockPosition().distSqr(origin) > 4) {
            returned = true;
            return new Walk(origin, 1.2);
        }
        if (stand == null) {
            for (var dir : Direction.Plane.HORIZONTAL) {
                var pos = p.blockPosition().relative(dir);
                if (Progression.open(tasks, p, pos)) {
                    placing = pos.immutable();
                    progress = "setting up a brewing stand";
                    return tasks.place("brewing_stand", pos).station();
                }
            }
            return fail("no open spot beside me for the brewing stand");
        }
        stage = 2;
        progress = "brewing " + brew.title();
        brewing = new BrewStand(stand, brew, need.bottles());
        return new AtBlock(tasks.claims(), stand, brewing);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place && placing != null) {
            stand = placing;
            placing = null;
            Stations.remember(p, Blocks.BREWING_STAND, stand, p.blockPosition());
            Olympus.LOG.info("event=brew stage=stand agent={} stand={}", p.getScoreboardName(), stand.toShortString());
        } else if (child instanceof AtBlock && brewing != null) {
            progress = brewing.detail();
            Stations.remember(p, Blocks.BREWING_STAND, stand, p.blockPosition());
        }
    }
}
