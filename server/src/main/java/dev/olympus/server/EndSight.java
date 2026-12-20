package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Recognize an End city or ship by sight. Each tick casts a bounded set of eye rays and counts only
 * the blocks those rays hit. A ship is known by its dragon head, or by obsidian among purpur, which no
 * city tower uses.
 */
final class EndSight {
    static final int RAYS_PER_TICK = 12;
    private static final int[] PITCHES = {-40, -24, -14, -6, 0, 8, 18, 32};
    static final int SWEEP = 36 * PITCHES.length;


    /** What a look-around is for. A gateway or the exit portal is found by its bedrock frame first. */
    enum Want { SHIP, GATEWAY, PORTAL }

    private final Want want;
    private BlockPos gateway, portal, bedrock;
    private double gatewayDistance = Double.MAX_VALUE, portalDistance = Double.MAX_VALUE,
            bedrockDistance = Double.MAX_VALUE;

    EndSight() { this(Want.SHIP); }

    EndSight(Want want) { this.want = want; }

    BlockPos gateway() { return gateway; }

    /** After moving, allow one more fine pass. */
    void refocus() {
        focused = false;
        fineness = 0;
    }

    /** From the same spot, allow another fine pass at half the ray spacing (twice at most). */
    void lookHarder() {
        focused = false;
        fineness = Math.min(2, fineness + 1);
    }

    BlockPos portal() { return portal; }

    /** Every exit-portal block a ray has hit, for finding the rim beside one. */
    java.util.Set<BlockPos> portals() { return java.util.Collections.unmodifiableSet(portals); }

    private final java.util.Set<BlockPos> portals = new java.util.HashSet<>();

    private final Map<String, Integer> counts = new HashMap<>();
    private final java.util.Set<BlockPos> seen = new java.util.HashSet<>();
    private BlockPos head;
    private Direction bow;
    private BlockPos nearest;
    private double nearestDistance = Double.MAX_VALUE;
    private int cursor;
    private boolean focusing;
    private boolean focused;
    private final java.util.Set<BlockPos> frame = new java.util.HashSet<>();
    private float focusYaw, focusPitch;
    private int focusColumns, focusRows, focusCursor;
    private float focusStep = 0.5f;
    private int fineness;
    /** The fine pass covers what was seen within this many degrees of the nearest block. */
    static final float FOCUS_SPAN = 70;
    static final float FOCUS_HEIGHT = 45;
    static final int FOCUS_RAYS = 16000;

    static boolean palette(String id) { return EndRules.palette(id); }

    static boolean purpur(String id) { return EndRules.purpur(id); }

    static EndRules.Find classify(Map<String, Integer> counts) { return EndRules.classify(counts); }

    EndRules.Find find() { return classify(counts); }

    BlockPos head() { return head; }

    Direction bow() { return bow; }

    BlockPos nearest() { return nearest; }

    int distinct() { return seen.size(); }

    /** Seen block counts for the log. */
    String summary() { return new java.util.TreeMap<>(counts).toString(); }

    void forget() {
        counts.clear();
        seen.clear();
        head = null;
        bow = null;
        nearest = null;
        nearestDistance = Double.MAX_VALUE;
        focusing = false;
        focused = false;
        cursor = 0;
    }

    /**
     * One bounded slice of looking around: a coarse full turn, then, if any city block was seen but no
     * dragon head, a fine pass over the angular box around what was seen. Returns true when a look-around
     * is complete.
     */
    boolean scan(EntityPlayerMPFake player) {
        var eye = player.getEyePosition();
        if (!focusing) {
            for (int i = 0; i < RAYS_PER_TICK; i++) {
                int index = cursor++ % SWEEP;
                float yaw = (index / PITCHES.length) * 10f + (index % PITCHES.length) * 1.4f;
                float pitch = PITCHES[index % PITCHES.length];
                var end = eye.add(Vec3.directionFromRotation(pitch, yaw).scale(Sight.VIEW - 1));
                observe(player, Sight.ray(player, end));
            }
            if (cursor % SWEEP >= RAYS_PER_TICK) return false;
            var anchor = want == Want.SHIP ? nearest : bedrock;
            boolean found = switch (want) {
                case SHIP -> head != null;
                case GATEWAY -> gateway != null;
                case PORTAL -> portal != null;
            };
            if (found || anchor == null || focused) return true;
            focused = true;
            focus(eye, anchor);
            return false;
        }
        for (int i = 0; i < RAYS_PER_TICK * 3; i++) {
            if (focusCursor >= focusColumns * focusRows) {
                focusing = false;
                return true;
            }
            int index = focusCursor++;
            float yaw = focusYaw + (index % focusColumns) * focusStep;
            float pitch = focusPitch + (index / focusColumns) * focusStep;
            var end = eye.add(Vec3.directionFromRotation(pitch, yaw).scale(Sight.VIEW - 1));
            observe(player, Sight.ray(player, end));
        }
        return false;
    }

    static float yaw(Vec3 eye, Vec3 to) {
        return (float) Math.toDegrees(Math.atan2(-(to.x - eye.x), to.z - eye.z));
    }

    static float pitch(Vec3 eye, Vec3 to) {
        return (float) -Math.toDegrees(Math.atan2(to.y - eye.y, Math.hypot(to.x - eye.x, to.z - eye.z)));
    }

    private void focus(Vec3 eye, BlockPos around) {
        var anchor = Vec3.atCenterOf(around);
        float baseYaw = yaw(eye, anchor), basePitch = pitch(eye, anchor);
        float minYaw = 0, maxYaw = 0, minPitch = basePitch, maxPitch = basePitch;
        double farthest = eye.distanceTo(anchor);
        var marks = new java.util.ArrayList<BlockPos>();
        if (want == Want.SHIP) marks.addAll(seen);
        // A gateway sits within two blocks above or below its bedrock; the portal is level with its rim.
        else for (var pos : frame) for (int dy = -2; dy <= 2; dy += 2) marks.add(pos.above(dy));
        for (var pos : marks) {
            var c = Vec3.atCenterOf(pos);
            float dy = Heading.difference(yaw(eye, c), baseYaw);
            float p = pitch(eye, c);
            if (Math.abs(dy) > FOCUS_SPAN / 2 || Math.abs(p - basePitch) > FOCUS_HEIGHT / 2) continue;
            minYaw = Math.min(minYaw, dy);
            maxYaw = Math.max(maxYaw, dy);
            minPitch = Math.min(minPitch, p);
            maxPitch = Math.max(maxPitch, p);
            farthest = Math.max(farthest, eye.distanceTo(c));
        }
        // About a third of a block between rays at the farthest seen block: a wall head is half a block.
        focusStep = (float) Math.max(0.12, Math.min(1.0, Math.toDegrees(0.33 / Math.max(1, farthest)) / (1 << fineness)));
        focusYaw = baseYaw + minYaw - 4;
        focusPitch = Math.max(-80, minPitch - 5);
        float width = maxYaw - minYaw + 8, height = Math.min(80, maxPitch + 5) - focusPitch;
        // Bound one pass to FOCUS_RAYS by widening the spacing.
        while ((width / focusStep) * (height / focusStep) > FOCUS_RAYS) focusStep *= 1.2f;
        focusColumns = Math.max(1, (int) Math.ceil(width / focusStep));
        focusRows = Math.max(1, (int) Math.ceil(height / focusStep));
        focusCursor = 0;
        focusing = true;
    }

    /** Look straight at a remembered block. Used to refine the ship when closer. */
    void check(EntityPlayerMPFake player, BlockPos pos) {
        observe(player, Sight.ray(player, Vec3.atCenterOf(pos)));
    }

    private void observe(EntityPlayerMPFake player, net.minecraft.world.phys.BlockHitResult hit) {
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;
        var pos = hit.getBlockPos().immutable();
        var state = player.level().getBlockState(pos);
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (!Protection.permits(player, pos)) return;
        double away = player.position().distanceToSqr(Vec3.atCenterOf(pos));
        if (state.is(Blocks.END_GATEWAY) && away < gatewayDistance) {
            gatewayDistance = away;
            gateway = pos;
        }
        if (state.is(Blocks.END_PORTAL)) {
            if (portals.size() < 256) portals.add(pos);
            if (away < portalDistance) {
                portalDistance = away;
                portal = pos;
            }
        }
        if (state.is(Blocks.BEDROCK)) {
            if (frame.size() < 512) frame.add(pos);
            if (away < bedrockDistance) {
                bedrockDistance = away;
                bedrock = pos;
            }
        }
        if (!palette(id)) return;
        if (seen.size() < 4096 && seen.add(pos)) counts.merge(id, 1, Integer::sum);
        if (state.is(Blocks.DRAGON_WALL_HEAD)) {
            head = pos;
            bow = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        if (purpur(id)) {
            double distance = player.position().distanceToSqr(Vec3.atCenterOf(pos));
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = pos;
            }
        }
    }

    /**
     * Ship layout relative to its dragon head. Vanilla places the head on the bow, facing forward, three
     * blocks above the hold ceiling; the elytra frame and two chests sit seven blocks aft in the hold.
     */
    record ShipPlan(BlockPos frame, BlockPos leftChest, BlockPos rightChest, BlockPos stance, BlockPos support,
                    BlockPos breachFeet, BlockPos breachHead, BlockPos inside, Direction into) {}

    static ShipPlan plan(BlockPos head, Direction bow, boolean starboard) {
        var layout = EndRules.ship(EndView.point(head), bow.getStepX(), bow.getStepZ(), starboard);
        return new ShipPlan(EndView.block(layout.frame()), EndView.block(layout.leftChest()),
                EndView.block(layout.rightChest()), EndView.block(layout.stance()), EndView.block(layout.support()),
                EndView.block(layout.breachFeet()), EndView.block(layout.breachHead()), EndView.block(layout.breachFeet()),
                Direction.getApproximateNearest(layout.intoX(), 0, layout.intoZ()));
    }
}
