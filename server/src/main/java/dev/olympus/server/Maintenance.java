package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Opt in to general repairs. By default, replace only recent, witnessed creeper damage. */
final class Maintenance {
    private final Set<Agent> enabled = new HashSet<>();
    private final Set<Agent> disabled = new HashSet<>();
    private record Attempt(BlockPos pos, int tick) {}
    private final Map<Agent, Attempt> lastRepair = new HashMap<>();
    private final Map<Agent, Integer> cursor = new HashMap<>();
    private final Map<Agent, Integer> next = new HashMap<>();
    /** Cells of a building that a repair crew is working on. Whoever passes by leaves them to it. */
    java.util.function.Predicate<BlockPos> taken = pos -> false;

    String set(Agent agent, boolean value) {
        if (value) {
            enabled.add(agent);
            disabled.remove(agent);
        } else {
            enabled.remove(agent);
            disabled.add(agent);
        }
        return agent.alias() + " automatic shelter repairs " + (value ? "enabled in civilization mode" : "disabled");
    }

    boolean acceptsBlastWork(Agent agent) { return !disabled.contains(agent); }

    Skill inspect(Agent agent, EntityPlayerMPFake player, List<ProjectJournal.Entry> completed,
                  Tasks tasks, int tick) {
        if (disabled.contains(agent)
                || player.level() != player.level().getServer().overworld()) return null;
        var blast = blastRepair(agent, player, completed, tasks, tick);
        if (blast != null) return blast;
        var crater = Craters.offer(agent, player, tasks);
        if (crater != null) return crater;
        if (!enabled.contains(agent) || completed.isEmpty() || tick < next.getOrDefault(agent, 0)) return null;
        var project = completed.stream().min(java.util.Comparator.comparingDouble(p ->
                player.distanceToSqr(p.x() + p.width() / 2.0, p.y(), p.z() + p.depth() / 2.0))).orElseThrow();
        var cells = project.cells();
        var inventory = MenuActions.inventory(player);
        int start = cursor.computeIfAbsent(agent, ignored -> {
            int closest = 0;
            double distance = Double.POSITIVE_INFINITY;
            for (int i = 0; i < cells.size(); ++i) {
                var b = cells.get(i);
                if (b.role() != Blueprint.Role.WALL) continue;
                double d = player.distanceToSqr(project.x() + b.x() + 0.5, project.y() + b.y(), project.z() + b.z() + 0.5);
                if (d < distance) {
                    distance = d;
                    closest = i;
                }
            }
            return closest;
        });
        // At most four actual sight checks per review. Never inspect a chest, door, light or hidden cell.
        int checked = 0;
        for (int i = 0; i < cells.size() && checked < 4; i++) {
            int index = (start + i) % cells.size();
            cursor.put(agent, index + 1);
            var b = cells.get(index);
            if (b.role() != Blueprint.Role.WALL && b.role() != Blueprint.Role.ROOF && b.role() != Blueprint.Role.TRIM) continue;
            if (!HouseEnvelope.family(b.item(), "_planks")) continue;
            var target = new BlockPos(project.x() + b.x(), project.y() + b.y(), project.z() + b.z());
            if (!player.isWithinBlockInteractionRange(target, 0) || !Protection.permits(player, target)
                    || inventory.stream().noneMatch(s -> s.count() > 0 && s.id().equals(b.item()))) continue;
            checked++;
            if (!visibleGap(player, target)) continue;
            next.put(agent, tick + 1200);
            return tasks.place(b.item(), target);
        }
        return null;
    }

    private record Gap(BlockPos pos, String item, boolean held) {}

    private Skill blastRepair(Agent agent, EntityPlayerMPFake player, List<ProjectJournal.Entry> completed, Tasks tasks, int tick) {
        var nearby = BlastDamage.nearby(player.level(), player.blockPosition());
        if (nearby.isEmpty()) return null;
        var stock = MenuActions.inventory(player);
        var candidates = new ArrayList<Gap>();
        var projects = new ArrayList<>(completed);
        var unfinished = BlastDamage.unfinished(player.level());
        if (unfinished != null) projects.add(unfinished);
        var last = lastRepair.get(agent);
        for (var pos : nearby) {
            if (last != null && last.pos().equals(pos) && tick - last.tick() < 200 || taken.test(pos)) continue;
            var item = tasks.claims().halls().repairItem(pos);
            if (item != null && BlastDamage.matches(player.level(),pos,item))
                candidates.add(new Gap(pos,item,BlastRepair.affordable(stock,item)));
        }
        for (var house : projects) {
            if (nearby.stream().noneMatch(pos -> house.covers(pos.getX(), pos.getY(), pos.getZ()))) continue;
            var origin = new BlockPos(house.x(), house.y(), house.z());
            for (int index : house.verified()) {
                var block = house.cells().get(index);
                var pos = origin.offset(block.x(), block.y(), block.z());
                if (last != null && last.pos().equals(pos) && tick - last.tick() < 200 || taken.test(pos)) continue;
                if (pos.closerThan(player.blockPosition(), 20) && BlastDamage.matches(player.level(), pos, block.item()))
                    candidates.add(new Gap(pos, block.item(), BlastRepair.affordable(stock, block.item())));
            }
        }
        // Use carried materials first, then work from the foundation up.
        candidates.sort(Comparator.comparing((Gap gap) -> !gap.held())
                .thenComparingInt(gap -> gap.pos().getY())
                .thenComparingDouble(gap -> gap.pos().distSqr(player.blockPosition())));
        int rays = 0;
        int errands = 0;
        for (var gap : candidates) {
            if (++rays > 8) break;
            var pos = gap.pos();
            if (!BlastRepair.visible(player, pos)) continue;
            if (!gap.held() && ++errands > 2) break;
            var state = BlastDamage.before(player.level(), pos);
            var facing = state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING).orElse(null);
            if (gap.item().equals("ladder") && facing != null) facing = facing.getOpposite();
            var job = new BlastRepair(tasks, pos, gap.item(), facing);
            if (!job.reserve(player)) continue;
            if (!gap.held() && !job.supply(agent, player)) continue;
            lastRepair.put(agent, new Attempt(pos, tick));
            return job;
        }
        return null;
    }

    private static boolean visibleGap(EntityPlayerMPFake player, BlockPos target) {
        var floor = target.below();
        if (!Protection.permits(player, floor)) return false;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var edge = Vec3.atBottomCenterOf(target).add(0, -0.003, 0).add(direction.getUnitVec3().scale(0.32));
            var hit = Sight.ray(player, edge);
            if (Sight.hits(hit, floor) && hit.getDirection() == Direction.UP) {
                return player.level().getBlockState(target).isAir();
            }
        }
        return false;
    }
}
