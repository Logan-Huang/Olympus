package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Two-sided, open-air library arcade. Villagers can freely approach either lectern. */
final class GuildHall extends JobSteps {
    private record Part(BlockPos pos, String item) {}
    private static final int BOARDS = 16;
    private final Tasks tasks;
    private List<Part> plan;
    private int index;
    private int supplies;
    private int wait;

    GuildHall(Tasks tasks) { this.tasks = tasks; }
    @Override public int step() { return plan == null ? 0 : index < 14 ? 1 : 2; }

    static int boards(EntityPlayerMPFake p) {
        return stock(p).values().stream().mapToInt(Integer::intValue).max().orElse(0);
    }

    private static Map<String, Integer> stock(EntityPlayerMPFake p) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (var s : MenuActions.inventory(p)) {
            if (s.id().endsWith("_planks") && !s.id().contains(":")) counts.merge(s.id(), s.count(), Integer::sum);
        }
        return counts;
    }

    @Override String name() {
        if (done()) return "built two lit trading bays at " + plan.getFirst().pos().toShortString();
        return plan == null ? "preparing trading hall" : "building trading hall " + index + "/" + plan.size();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        // A previous roof placement can finish before the jumper lands.
        if (wait > 0 && !player.onGround()) {
            wait--;
            return Outcome.RUNNING;
        }
        wait = 0;
        return super.tick(player);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place) {
            index++;
            wait = 18;
        }
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (plan == null) {
            if (++supplies > 16) return fail("need sixteen matching planks");
            if (Progression.count(p, Items.TORCH) < 2) {
                if (CraftPlan.prepare("torch", 1, 2, MenuActions.inventory(p)).isPresent())
                    return tasks.craft("torch", 1);
                return fail("need two torches or a stick and coal");
            }
            var family = stock(p).entrySet().stream().filter(e -> e.getValue() >= BOARDS)
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (family == null) {
                if (CraftPlan.prepare("planks", 1, 2, MenuActions.inventory(p)).isPresent())
                    return tasks.craft("planks", 1);
                return tasks.nearbyWood(Math.ceilDiv(BOARDS - boards(p), 4));
            }
            if (!p.onGround() || Progression.count(p, Items.LECTERN) < 2) return fail("need two lecterns and firm ground");
            for (var dir : Direction.Plane.HORIZONTAL) {
                var candidate = site(p, dir, family);
                if (candidate != null) { plan = candidate; break; }
            }
            if (plan == null) return fail("need a clear five by two level site");
        }
        if (index == plan.size()) return null;
        var next = plan.get(index);
        if (tasks.claims().inYard(next.pos()) || tasks.claims().building(next.pos()))
            return fail("site now reserved");
        var place = tasks.place(next.item(), next.pos());
        return next.item().equals("lectern") ? place.lectern() : place;
    }

    private List<Part> site(EntityPlayerMPFake p, Direction direction, String boards) {
        var origin = p.blockPosition().relative(direction, 3);
        var right = direction.getClockWise();
        var front = direction.getOpposite();
        for (int col = -2; col <= 2; col++) for (int depth = 0; depth <= 1; depth++) {
            var base = origin.relative(right, col).relative(front, depth);
            if (!Progression.open(tasks, p, base)) return null;
            for (int h = 1; h <= 2; h++) {
                var cell = base.above(h);
                if (!Protection.permits(p, cell) || tasks.claims().building(cell) || tasks.claims().inYard(cell))
                    return null;
                var ray = Sight.ray(p, Vec3.atCenterOf(cell));
                if (ray == null || ray.getType() != HitResult.Type.MISS || !p.level().getBlockState(cell).isAir()
                        || Place.occupied(p, cell)) return null;
            }
        }
        var parts = new ArrayList<Part>();
        for (int col : new int[]{-2, 2}) {
            for (int h = 0; h < 3; h++) parts.add(new Part(origin.relative(right, col).above(h), boards));
            parts.add(new Part(origin.relative(right, col / 2).above(2), boards));
        }
        parts.add(new Part(origin.above(2), boards));
        for (int col : new int[]{-2, 2, -1, 1, 0})
            parts.add(new Part(origin.relative(right, col).relative(front).above(2), boards));
        for (int col : new int[]{-2, 2}) {
            var post = origin.relative(right, col).relative(front);
            parts.add(new Part(origin.relative(right, col / 2), "lectern"));
            parts.add(new Part(post, boards));
            parts.add(new Part(post.above(), "torch"));
        }
        return List.copyOf(parts);
    }
}
