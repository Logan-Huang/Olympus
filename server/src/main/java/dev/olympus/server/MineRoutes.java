package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Share successful descents. A remembered step is a walking goal, never authority to dig or move. */
final class MineRoutes {
    // Keep successful stairs available through later shifts. Every tread is
    // checked again from the player's eyes before taking a single step.
    private static final long RETENTION = 4 * 72_000L;
    private record Route(UUID witness, List<BlockPos> steps, long seen) {}
    private final LinkedHashMap<BlockPos, Route> routes = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Long> busyUntil = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Long> retry = new LinkedHashMap<>();

    void report(EntityPlayerMPFake p, MineTrail trail) {
        if (trail.returning() || trail.length() < 32 || trail.length() > 512
                || p.getBlockY() > 18) return;
        var path = trail.witnessedSteps();
        var from = path.getFirst();
        if (from.getY() < 48 || path.getLast().distSqr(p.blockPosition()) > 4) return;
        var previous = routes.get(from);
        if (previous != null && p.level().getGameTime() - previous.seen < RETENTION
                && previous.steps.getLast().getY() <= path.getLast().getY()) return;
        for (int i = 1; i < path.size(); i++) {
            if (!adjacent(path.get(i - 1), path.get(i))) return;
        }
        routes.putLast(from, new Route(p.getUUID(), path, p.level().getGameTime()));
        while (routes.size() > 24) busyUntil.remove(routes.pollFirstEntry().getKey());
    }

    static boolean adjacent(BlockPos a, BlockPos b) {
        return Math.abs(a.getY() - b.getY()) <= 1 && a.atY(b.getY()).distManhattan(b) == 1;
    }

    Skill descend(EntityPlayerMPFake p, Claims claims, MineTrail trail, int targetY) {
        long now = p.level().getGameTime();
        if (targetY < 0 && FieldKit.advancedPick(p)) trail.deepShift();
        // A wounded worker still cleared for prospecting should walk a dry
        // staircase before considering opening another shaft with the pick.
        if (p.getBlockY() < targetY + 12 || !Farm.ready(p) || p.getFoodData().getFoodLevel() <= 11
                || retry.getOrDefault(p.getUUID(), 0L) > now) return null;
        var way = select(p, trail, targetY, null);
        return way == null ? null : new Follow(way, claims, trail, targetY);
    }

    private record Way(Route route, List<BlockPos> steps) {}

    private Way select(EntityPlayerMPFake p, MineTrail trail, int targetY, Route failed) {
        long now = p.level().getGameTime();
        var here = p.blockPosition();
        var detour = targetY < 0 && here.getY() == 16 && trail.active()
                ? trail.witnessedSteps() : List.<BlockPos>of();
        Way selected = null;
        double best = Double.MAX_VALUE;
        for (var route : routes.values()) {
            var steps = route.steps;
            var entrance = steps.getFirst();
            if (route == failed || now - route.seen > RETENTION || busyUntil.getOrDefault(entrance, 0L) > now
                    || steps.getLast().getY() > here.getY() - 12) continue;
            int index = steps.indexOf(here);
            if (index < 0 && !detour.isEmpty() && steps.getLast().getY() < 0) {
                steps = rejoin(here, detour, steps);
                if (steps == null) continue;
                index = 0;
            }
            if (index < 0 && (trail.active() || here.distSqr(entrance) > 80 * 80
                    || Math.abs(here.getY() - entrance.getY()) > 18)) continue;
            // Prefer a direct descent over a very long detour through
            // another miner's old horizontal iron branch.
            int end = Math.max(0, index);
            while (end < steps.size() - 1 && steps.get(end).getY() > targetY) end++;
            double cost = (index < 0 ? Math.sqrt(here.distSqr(entrance)) : 0)
                    + 2 * Math.max(0, steps.get(end).getY() - targetY)
                    + 0.45 * (end - Math.max(0, index));
            if (cost < best && !rejected(steps, Math.max(0, index), targetY, trail)) {
                best = cost;
                selected = new Way(route, steps.subList(Math.max(0, index), steps.size()));
            }
        }
        return selected;
    }

    // The iron pick may have been made in a side gallery. Walk the
    // miner's own recent level treads back to the junction, then follow
    // the shared descent. Do not route across unrecorded ground.
    private static List<BlockPos> rejoin(BlockPos here, List<BlockPos> path, List<BlockPos> stairs) {
        if (!here.equals(path.getLast())) return null;
        for (int i = path.size() - 2; i >= Math.max(0, path.size() - 33); i--) {
            var at = path.get(i);
            if (at.getY() != 16 || !adjacent(at, path.get(i + 1))) break;
            int junction = stairs.indexOf(at);
            if (junction < 0) continue;
            var combined = new java.util.ArrayList<>(path.subList(i + 1, path.size()).reversed());
            combined.addAll(stairs.subList(junction, stairs.size()));
            return combined;
        }
        return null;
    }

    // A successful walk down an old stair says nothing about the face
    // that made this miner climb back up. Respect the miner's own blocked
    // turns until the target level, including bends far beyond the entrance.
    private static boolean rejected(List<BlockPos> steps, int start, int targetY, MineTrail trail) {
        for (int i = start; i + 1 < steps.size(); i++) {
            var from = steps.get(i);
            if (from.getY() <= targetY) break;
            var to = steps.get(i + 1);
            var side = to.getX() > from.getX() ? Direction.EAST : to.getX() < from.getX() ? Direction.WEST
                    : to.getZ() > from.getZ() ? Direction.SOUTH : Direction.NORTH;
            if (trail.avoidReturn(from, side)) return true;
        }
        return false;
    }

    private final class Follow extends JobSteps {
        private Way way;
        private final Claims claims;
        private final MineTrail trail;
        private final int target;
        private int index;
        private boolean started;
        private boolean alternate;
        private boolean repaired;
        private float departureHealth;

        Follow(Way way, Claims claims, MineTrail trail, int target) {
            this.way = way;
            this.claims = claims;
            this.trail = trail;
            this.target = target;
        }

        @Override String name() { return "following the shared mine staircase to Y " + target; }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            // An inaccessible hillside entrance needn't force a new mine.
            // Switch once, and only while still outside with no trail to lose.
            if (alternate || trail.active() || !p.onGround() || !Farm.ready(p)
                    || p.getFoodData().getFoodLevel() <= 11 || p.getHealth() < departureHealth) return false;
            var alternateWay = select(p, trail, target, way.route);
            if (alternateWay == null) return false;
            Olympus.LOG.info("event=mine_diverted agent={} from={} to={}", p.getScoreboardName(),
                    way.route.steps.getFirst().toShortString(), alternateWay.route.steps.getFirst().toShortString());
            way = alternateWay;
            started = false;
            alternate = true;
            return true;
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!p.onGround() || !Farm.ready(p) || p.getHealth() < Math.min(10, departureHealth)
                    || p.getFoodData().getFoodLevel() <= 8 || Prospect.packHeavy(p))
                return fail("unsafe descent");
            var here = p.blockPosition();
            if (!started) {
                started = true;
                departureHealth = p.getHealth();
                busyUntil.put(way.route.steps.getFirst(), p.level().getGameTime() + 400);
                if (!here.equals(way.steps.get(index)))
                    return new Walk(way.steps.get(index), 0.28).surfaceTrip(here);
            }
            if (!here.equals(way.steps.get(index))) return fail("missed shared step");
            trail.record(p, here);
            trail.departure(p.getInventory().countItem(Items.DIAMOND));
            if (index == way.steps.size() - 1 || here.getY() <= target) {
                Olympus.LOG.info("event=mine_reused agent={} shared={} feet={} treads={}", p.getScoreboardName(),
                        !way.route.witness.equals(p.getUUID()), here.toShortString(), trail.length());
                return null;
            }
            var next = way.steps.get(index + 1);
            if (!Protection.permits(p, next) || claims.building(next) || claims.inYard(next)
                    || LavaWatch.visible(p, next, 2) != null) return fail("shared stair unsafe");
            var view = new NavigationTerrain(p, false, true);
            var floor = view.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (!floor.level(next.getY())) {
                // A crossing gallery can take out a single tread. Repair
                // exactly its witnessed support, then inspect the landing
                // again on the next tick. Never replace existing terrain.
                var step = next.below();
                String rock = Farm.slot(p, Items.COBBLESTONE) >= 0 ? "cobblestone"
                        : Farm.slot(p, Items.COBBLED_DEEPSLATE) >= 0 ? "cobbled_deepslate" : null;
                double x = next.getX() + 0.5, z = next.getZ() + 0.5;
                if (!repaired && rock != null && floor != NavigationRoute.Surface.DANGER
                        && !claims.inYard(step) && !claims.building(step) && Protection.permits(p, step)
                        && view.clear(x, next.getY() + 0.2, z) && view.clear(x, next.getY() + 1.85, z)
                        && !Place.occupied(p, next) && Place.support(p, step, false) != null
                        && p.level().getBlockState(step).isAir()) {
                    repaired = true;
                    return new Place(claims, rock, step);
                }
                // Don't dispatch the next shift to the same broken stair
                // while a different witnessed descent is available.
                busyUntil.put(way.route.steps.getFirst(), p.level().getGameTime() + 6000);
                Olympus.LOG.info("event=mine_step_changed agent={} feet={} target={} floor={}",
                        p.getScoreboardName(), p.position(), next.toShortString(), floor.y());
                return fail("shared stair changed");
            }
            index++;
            // At >0.3 from centre, a ray down to the next tread can
            // clip the current lip and make a perfectly good step vanish.
            return new Walk(next, 0.28, true);
        }

        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            retry.put(p.getUUID(), p.level().getGameTime() + (done() ? 200 : 800));
            while (retry.size() > Roster.SLOTS.size()) retry.pollFirstEntry();
        }
    }
}
