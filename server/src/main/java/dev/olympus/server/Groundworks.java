package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

/** A bounded, owner-designated module. Walk a clear lane beside the row and inspect each visible cell. */
final class Groundworks extends JobSteps {
    private final Claims claims;
    private final WorksPlan plan;
    private final BlockPos start;
    private final Direction bearing;
    private int verified;
    private boolean surveyed;
    private BlockPos stance;

    Groundworks(Claims claims, WorksPlan plan, BlockPos start, String dir) {
        if (!WorksPlan.BEARINGS.contains(dir)) throw new IllegalArgumentException("Expected cardinal direction");
        this.claims = claims;
        this.plan = plan;
        this.start = start.immutable();
        this.bearing = Direction.byName(dir);
    }

    private static Map<String, Integer> stock(EntityPlayerMPFake player) {
        var result = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < 36; ++i) {
            var item = player.getInventory().getItem(i);
            if (item.isEmpty() || !item.getComponentsPatch().isEmpty()) continue;
            var id = BuiltInRegistries.ITEM.getKey(item.getItem());
            if (id.getNamespace().equals("minecraft")) result.merge(id.getPath(), item.getCount(), Integer::sum);
        }
        return result;
    }

    private static boolean matches(String spec, String id) {
        return switch (spec) {
            case "planks", "stairs", "fence" -> HouseEnvelope.family(id, "_" + spec);
            case "log" -> HouseEnvelope.log(id);
            default -> spec.equals(id);
        };
    }

    int progress() { return verified; }

    String missing(EntityPlayerMPFake player) {
        if (plan.kind().equals("road") && Cultivate.tool(player, false, plan.length()) < 0) return "shovel";
        if (plan.kind().equals("garden") && Cultivate.tool(player, true, plan.length()) < 0) return "hoe";
        var inventory = stock(player);
        for (var need : plan.demand().entrySet()) {
            if (need.getKey().equals("path")) continue;
            int carried = inventory.entrySet().stream().filter(item -> matches(need.getKey(), item.getKey()))
                    .mapToInt(Map.Entry::getValue).sum();
            if (carried < need.getValue()) return (need.getValue() - carried) + " " + need.getKey();
        }
        return null;
    }

    private static boolean surface(EntityPlayerMPFake player, BlockPos feet) {
        var floor = feet.below();
        var point = Vec3.atBottomCenterOf(feet).add(0, -0.01, 0);
        var hit = Sight.ray(player, point);
        return Sight.hits(hit, floor) && hit.getDirection() == Direction.UP && Protection.permits(player, floor)
                && Protection.permits(player, feet) && player.level().getBlockState(floor)
                .isFaceSturdy(player.level(), floor, Direction.UP);
    }

    @Override Skill next(EntityPlayerMPFake player) {
        boolean bridge = plan.kind().equals("bridge");
        boolean balcony = plan.kind().equals("balcony");
        if (!surveyed) {
            if (!Farm.ready(player) || !player.onGround()) return fail("unsafe to start");
            String needed = missing(player);
            if (needed != null) return fail("missing " + needed);
            if (bridge) {
                if (!surface(player, start.relative(bearing.getOpposite()))
                        || !surface(player, start.relative(bearing, plan.length()))) return fail("need two visible level banks");
            } else if (!surface(player, start)) return fail("need a visible starting surface");
            for (var step : plan.steps()) {
                var target = cell(step.along(), step.depth()).above(step.height());
                if (!Protection.permits(player, target) || !Protection.permits(player, target.above())) {
                    return fail("site outside permitted area");
                }
            }
            surveyed = true;
            if (balcony) return new BalconySurvey();
        }
        if (verified == plan.steps().size()) {
            if (balcony && stance != null) {
                stance = null;
                return new LadderAccess.Climb(cell(plan.length() / 2, 3), bearing.getCounterClockWise(), 2);
            }
            if (bridge && stance != null) {
                stance = null;
                return new Walk(start.relative(bearing, plan.length()), 0.22);
            }
            return null;
        }
        var step = plan.steps().get(verified);
        var feet = cell(step.along(), step.depth());
        var access = feet.relative(bridge ? bearing.getOpposite() : bearing.getClockWise());
        if (!access.equals(stance) || !player.onGround()) {
            stance = access;
            return new Walk(access, 0.19);
        }
        if (!Farm.ready(player) || !player.onGround() || player.position().distanceTo(Vec3.atBottomCenterOf(access)) > 0.29) {
            return fail("work lane changed");
        }
        var target = feet.above(step.height());
        if (balcony && step.material().equals("dirt")) {
            var board = stock(player).keySet().stream().filter(id -> matches("planks", id)).findFirst().orElse(null);
            if (board == null) return fail("lost scaffold decking");
            return new TemporarySupport(claims, target, board);
        }
        if (plan.kind().equals("road") || plan.kind().equals("garden")) {
            return new Cultivate(claims, target, plan.kind().equals("garden"));
        }
        String item = stock(player).keySet().stream().filter(id -> matches(step.material(), id)).findFirst().orElse(null);
        if (item == null) return fail("lost " + step.material());
        if (bridge) return new BridgeReach(claims, target, bearing, item);
        var place = new Place(claims, item, target).timber(false);
        if (balcony && item.equals("ladder")) place.ladder(bearing.getCounterClockWise());
        if (plan.kind().equals("bench")) place.slope(bearing.getCounterClockWise());
        return place;
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        int before = verified;
        if (child instanceof TemporarySupport) verified += 2;
        else if (child instanceof Place || child instanceof BridgeReach || child instanceof Cultivate) verified++;
        if (verified > before && verified == plan.steps().size()) receipt(player);
    }

    /** What stands now is repaired after a blast. Beds of a garden change every day and are none of that. */
    private void receipt(EntityPlayerMPFake player) {
        if (plan.kind().equals("garden")) return;
        var cells = new LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        for (var step : plan.steps()) {
            var pos = cell(step.along(), step.depth()).above(step.height());
            var state = player.level().getBlockState(pos);
            // The support under a balcony is gone again.
            if (!CellMatch.gone(state)) cells.put(pos, state);
        }
        SiteDamage.finished(player.level(), switch (plan.kind()) {
            case "road" -> "Footpath";
            case "wall" -> "Town wall";
            case "lamps" -> "Street lights";
            default -> Character.toUpperCase(plan.kind().charAt(0)) + plan.kind().substring(1);
        }, cells);
    }

    private BlockPos cell(int along, int depth) {
        return start.relative(bearing, along).relative(bearing.getClockWise(), depth);
    }

    /** Observe the flat deck footprint, headroom and both work lanes before spending any stock. */
    private final class BalconySurvey implements Skill {
        private int index;
        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (!Farm.ready(player) || !player.onGround()) return Outcome.FAILED;
            for (int n = 0; n < 3 && index < plan.length() * 5; n++, index++) {
                var feet = cell(index % plan.length(), index / plan.length());
                if (!surface(player, feet)) return Outcome.FAILED;
                for (int y = 0; y <= 3; ++y) {
                    var pos = feet.above(y);
                    if (!Protection.permits(player, pos)) return Outcome.FAILED;
                    var ray = Sight.ray(player, Vec3.atCenterOf(pos));
                    if (ray == null || ray.getType() != HitResult.Type.MISS || !player.level().getBlockState(pos).isAir()) {
                        return Outcome.FAILED;
                    }
                }
            }
            return index == plan.length() * 5 ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        @Override public void stop(EntityPlayerMPFake player) {}
        @Override public String detail() { return "need a visible clear level deck and two work lanes"; }
    }

    @Override public String skillName() { return plan.kind(); }
    @Override String name() { return plan.kind() + " " + verified + " of " + plan.steps().size(); }
}
