package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Only one player grades a surveyed site. Reobserve each exposed surface before and after. */
final class Grade extends JobSteps {
    record Change(BlockPos feet, boolean cut) {}
    private final List<Change> changes;
    private final Tasks tasks;
    private int index;
    private boolean verify;
    private boolean approached;
    private BlockPos lastDrop;
    private int elapsed;
    private boolean checking;
    private Skill brush;
    private int trims;
    private int sidesteps;
    private final java.util.Set<BlockPos> plot = new java.util.HashSet<>();
    private final java.util.Set<BlockPos> cuts = new java.util.HashSet<>();
    // Skip-and-return on a hillside: one awkward cut or fill waits behind the rest of the plot.
    static final int DEFERRALS = 3;
    private final java.util.Map<BlockPos, Integer> deferrals = new java.util.HashMap<>();

    // Visible soil can be inspected through a non-colliding plant but an actual
    // swing stops on its outline. Only trim the cover of a surveyed work cell.
    private Skill clearGrass(EntityPlayerMPFake player, BlockPos soil, Vec3 aim) {
        var hit = Sight.ray(player, aim);
        if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) return null;
        var pos = hit.getBlockPos();
        if (!plot.contains(pos) || !Protection.permits(player, pos) || tasks.claims().building(pos)
                || !player.isWithinBlockInteractionRange(pos, 0) || soil.equals(pos)) return null;
        var state = player.level().getBlockState(pos);
        if (!NavigationTerrain.cover(state)) return null;
        var inside = hit.getLocation().subtract(hit.getDirection().getUnitVec3().scale(0.001));
        if (!BlockPos.containing(inside).equals(pos) || Sight.aim(player, pos, inside) == null) return null;
        return new Excavate(tasks.claims(), pos, state, inside);
    }
    private final boolean layered;
    private final int fills;
    /** Changes finished before this grader started again. */
    private final int before;
    private boolean rest;

    Grade(Tasks tasks, List<Change> changes) { this(tasks, changes, 0); }

    /** The same plot once more, without what is already level. */
    Grade again() { return new Grade(tasks, changes.subList(index, changes.size()), before + index); }

    private Grade(Tasks tasks, List<Change> changes, int before) {
        this.tasks = tasks;
        this.before = before;
        this.changes = new java.util.ArrayList<>(changes.stream()
                .sorted(java.util.Comparator.comparing(Change::cut)
                        .thenComparingInt(c -> c.feet().getY()).reversed()).toList());
        for (var change : changes) {
            if (change.cut()) cuts.add(change.feet());
            var cover = change.cut() ? change.feet().above() : change.feet().below();
            plot.add(cover);
            plot.add(cover.above());
        }
        layered = this.changes.stream().filter(Change::cut).map(c -> c.feet().getY()).distinct().limit(2).count() > 1;
        fills = (int) this.changes.stream().filter(c -> !c.cut()).count();
    }

    Skill helper(EntityPlayerMPFake p, BuildLayout layout, BlockPos origin, int worker) {
        int shortfall = layout.plankCount(worker);
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.is(net.minecraft.tags.ItemTags.LOGS)) shortfall -= 4 * stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) shortfall -= stack.getCount();
        }
        if (shortfall > 0 && Farm.ready(p) && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10
                && p.getInventory().getFreeSlot() >= 0)
            return new Gather(tasks.claims(), Math.min(4, Math.ceilDiv(shortfall, 4)), null, 16);
        return stepClear(p, layout, origin, worker);
    }

    // A helper can finish a walk or a timber trip standing on the next cut.
    // Check a short visible sidestep before aiming at a distant wing.
    Skill stepClear(EntityPlayerMPFake p, BuildLayout layout, BlockPos origin, int worker) {
        if (!plot.contains(p.blockPosition())) return null;
        var terrain = new NavigationTerrain(p);
        for (int radius = 1; radius <= 3; radius++) {
            for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var next = p.blockPosition().relative(dir, radius);
                var cell = new NavigationRoute.Cell(next.getX(), next.getZ());
                var floor = terrain.at(cell);
                if (!floor.usable() || !floor.jumpClear() || floor.y() != Math.rint(floor.y())
                        || Math.abs(floor.y() - p.getBlockY()) > 1 || terrain.leaves(cell)) continue;
                var landing = next.atY((int) floor.y());
                if (!plot.contains(landing) && Protection.permits(p, landing) && Protection.permits(p, landing.below()))
                    return new Walk(landing, 0.28);
            }
        }
        int wing = worker == 1 ? 0 : layout.local().width() - 1;
        for (int dz = -2; dz >= -5; --dz) {
            var pos = SiteSurvey.at(origin, layout, wing, 0, dz);
            var floor = terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (!floor.usable() || !floor.jumpClear() || floor.y() != Math.rint(floor.y())) continue;
            var landing = pos.atY((int) floor.y());
            if (!plot.contains(landing) && Protection.permits(p, landing)) return new Walk(landing, 0.28);
        }
        return null;
    }

    int graded() { return before + index; }

    @Override String name() { return "leveling ground " + graded() + "/" + (before + changes.size()); }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++elapsed > 1400 + changes.size() * 95) {
            fail("grading deadline");
            return Outcome.FAILED;
        }
        return super.tick(player);
    }

    /** Postpone the current change. False once it has waited enough, so the caller fails. */
    private boolean postpone(EntityPlayerMPFake p, String reason) {
        var change = changes.get(index);
        int count = deferrals.merge(change.feet(), 1, Integer::sum);
        if (count > DEFERRALS) return false;
        int end = GradeOrder.layerEnd(index, changes.size(), this::layer);
        rest = end == index;
        changes.remove(index);
        changes.add(end, change);
        verify = approached = checking = false;
        trims = sidesteps = 0;
        brush = null;
        Olympus.LOG.info("event=grade_deferred agent={} feet={} attempt={} reason={}", p.getGameProfile().name(),
                change.feet().toShortString(), count, reason);
        return true;
    }

    private int layer(int i) { return changes.get(i).cut() ? changes.get(i).feet().getY() : Integer.MIN_VALUE; }

    private Skill retry(EntityPlayerMPFake p, String reason) {
        return postpone(p, reason) ? new StudioFloor.Pause(10) : fail(reason);
    }

    // A failed approach, swing or drop changed nothing. Come back to that soil later.
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (index >= changes.size() || !(failed instanceof Excavate || failed instanceof Walk || failed instanceof Place || failed instanceof CaveLid)) return false;
        if (failed instanceof Walk && failed.detail().contains("UNSAFE")) return false;
        return postpone(p, failed.detail());
    }

    @Override void completed(EntityPlayerMPFake p, Skill skill) {
        if (skill == brush) brush = null;
        else if (skill instanceof Excavate || skill instanceof Place || skill instanceof CaveLid) verify = true;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (index == changes.size()) return null;
        if (rest) {
            // Nothing else is left in this layer. A teammate on the soil needs a moment to step off.
            rest = false;
            return new StudioFloor.Pause(40);
        }
        if (!approached && !verify && (layered || changes.size() > 8)) {
            // Peel the bank from the nearest exposed edge. Do not target the soil
            // supporting our own feet. Deliver the fill after collecting the cuts.
            int next = index;
            double best = Double.POSITIVE_INFINITY;
            for (int i = index; i < changes.size() && changes.get(i).cut() == changes.get(index).cut(); i++) {
                var point = changes.get(i).feet();
                if (point.getY() != changes.get(index).feet().getY()) break; // Finish each exposed layer first.
                if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(point.above()))) continue;
                double distance = GradeOrder.cost(p.position().distanceToSqr(Vec3.atCenterOf(point)),
                        deferrals.getOrDefault(point, 0));
                if (distance < best) {
                    next = i;
                    best = distance;
                }
            }
            java.util.Collections.swap(changes, index, next);
        }
        var change = changes.get(index);
        var feet = change.feet();
        var cell = new NavigationRoute.Cell(feet.getX(), feet.getZ());
        var terrain = NavigationTerrain.grade(p);
        var surface = terrain.at(cell);
        // A fresh retry replays the complete survey, even if both cuts on
        // another column were paid for. Accept only a visible, permitted
        // landing at an actual height in this column's survey.
        var retained = feet;
        if (layered && change.cut()) {
            while (surface.usable() && surface.y() < retained.getY() && cuts.contains(retained.below()))
                retained = retained.below();
        }
        if (!verify && surface.level(retained.getY()) && surface.jumpClear() && !terrain.leaves(cell)
                && Protection.permits(p, retained.below()) && !tasks.claims().building(retained.below())) {
            Olympus.LOG.info("event=graded agent={} change={} feet={} retained=true", p.getGameProfile().name(),
                    change.cut() ? "cut" : "fill", feet.toShortString());
            index++;
            approached = false;
            trims = sidesteps = 0;
            checking = false;
            return next(p);
        }
        // The soil was the roof of a cave. The level ground is made of the next block of earth instead.
        if (change.cut() && !(surface.usable() && surface.y() >= feet.getY()) && CaveLid.open(p, feet.below())
                && p.level().getBlockState(feet).isAir() && p.getInventory().countItem(Items.DIRT) > 0) {
            verify = false;
            return new CaveLid(tasks.claims(), null, feet.below());
        }
        if (verify) {
            if (!surface.usable() || surface.y() != feet.getY() || !surface.jumpClear()) {
                // The next column may obscure the newly exposed floor. Walk to a visible
                // adjacent ledge once, never dig farther while awaiting verification.
                if (!checking && surface == NavigationRoute.Surface.UNKNOWN) {
                    checking = true;
                    var step = beside(p, feet, terrain);
                    if (step != null) return step;
                }
                return retry(p, "could not verify level support");
            }
            if (!Protection.permits(p, feet.below()) || terrain.leaves(cell)) return fail("unsafe exposed footing");
            if (change.cut()) lastDrop = feet;
            Olympus.LOG.info("event=graded agent={} change={} feet={}", p.getGameProfile().name(),
                    change.cut() ? "cut" : "fill", feet.toShortString());
            index++;
            verify = approached = checking = false;
            trims = sidesteps = 0;
            if (change.cut() && p.getInventory().countItem(Items.DIRT) < fills) {
                lastDrop = null;
                return new Walk(feet, 0.45);
            }
            return next(p);
        }
        int y = feet.getY() + (change.cut() ? 1 : -1);
        var target = change.cut() ? feet : feet.below();
        if (change.cut() && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(feet.above()))) {
            if (approached) return retry(p, "standing on the next cut");
            approached = true;
            var step = beside(p, feet, terrain);
            return step == null ? retry(p, "no safe step off bank") : step;
        }
        if (!change.cut() && sidesteps < 2 && NavigationTerrain.cover(p.level().getBlockState(target))
                && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(feet))) {
            // The grass in the hole can't be cut while a shoulder hangs over it.
            sidesteps++;
            var step = beside(p, feet, terrain, 0.17);
            if (step != null) return step;
        }
        if (!approached && (!surface.usable() || !p.isWithinBlockInteractionRange(target, 0))) {
            approached = true;
            // The lip of a shallow depression hides its floor from across the yard.
            if (change.cut()) {
                var step = beside(p, feet, terrain);
                if (step != null) return step;
            }
            return new Walk(feet, change.cut() ? 2.5 : 1.25);
        }
        if (!surface.usable() || surface.y() != y || !surface.jumpClear() || !Protection.permits(p, target)
                || terrain.leaves(cell) || tasks.claims().building(target)) return retry(p, "changed or protected site");
        if (!p.isWithinBlockInteractionRange(target, 0)) return retry(p, "out of reach");
        if (change.cut()) {
            var point = Vec3.atCenterOf(target).add(0, 0.45, 0);
            // Range to a block's nearest corner can pass when the actual crosshair hit
            // is too far away. Move in before attempting the first swing and check again.
            if (Sight.aim(p, target, point) == null) {
                if (trims < 4 && (brush = clearGrass(p, target, point)) != null) {
                    ++trims;
                    return brush;
                }
                Vec3 edge = null;
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var corner = point.add(side.getUnitVec3().scale(0.41));
                    if (Sight.aim(p, target, corner) != null) {
                        edge = corner;
                        break;
                    }
                }
                if (edge == null) {
                    if (++sidesteps > 2) return retry(p, "lost sight of soil at " + feet.toShortString());
                    var step = beside(p, feet, terrain);
                    if (step != null) return step;
                    if (approached) return retry(p, "no clear angle on soil at " + feet.toShortString());
                    approached = true;
                    return new Walk(feet, 1.75);
                }
                point = edge;
            }
            var soil = p.level().getBlockState(target);
            if (!Excavate.soil(soil)) return fail("only exposed soil may be trimmed");
            // Navigation checked the clear space above this exposed surface. Torches
            // are walkable, but their support may not be removed as landscaping.
            if (!Protection.permits(p, target.above()) || !Protection.permits(p, target.above(2)))
                return fail("protected cover");
            var cover = p.level().getBlockState(target.above());
            if (!cover.isAir() && !NavigationTerrain.cover(cover)) return retry(p, "occupied surface");
            return new Excavate(tasks.claims(), target, soil, point);
        }
        if (p.getInventory().countItem(Items.DIRT) == 0) {
            // A postponed cut can still be holding the dirt for this fill.
            if (lastDrop == null) return retry(p, "need dirt for the foundation");
            var pickup = lastDrop;
            lastDrop = null;
            approached = false;
            return new Walk(pickup, 0.55);
        }
        return tasks.place("dirt", target);
    }

    private static Walk beside(EntityPlayerMPFake p, BlockPos feet, NavigationTerrain terrain) {
        return beside(p, feet, terrain, 0.22);
    }

    private static Walk beside(EntityPlayerMPFake p, BlockPos feet, NavigationTerrain terrain, double radius) {
        BlockPos best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var near = feet.relative(side);
            var floor = terrain.at(new NavigationRoute.Cell(near.getX(), near.getZ()));
            if (!floor.usable() || !floor.jumpClear() || floor.y() < feet.getY() || floor.y() > feet.getY() + 1
                    || floor.y() != Math.rint(floor.y())) continue;
            near = near.atY((int) floor.y());
            if (!Protection.permits(p, near) || !Protection.permits(p, near.below())) continue;
            double cost = p.position().distanceToSqr(Vec3.atBottomCenterOf(near));
            if (cost > 0.1 && cost < distance) {
                best = near;
                distance = cost;
            }
        }
        return best == null ? null : new Walk(best, radius);
    }
}
