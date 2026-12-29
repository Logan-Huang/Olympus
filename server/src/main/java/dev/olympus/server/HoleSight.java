package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HolePlan.At;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The few blocks around a body in a hole, as its own eyes have shown them. A block is looked at once per glance and
 * remembered while it is out of view. What no ray has reached stays unknown.
 */
final class HoleSight implements HolePlan.Ground {
    /** Rays for one glance. A hole needs far fewer. */
    private static final int RAYS = 2500;
    private static final double[][] POINTS = {{0, 0, 0}, {0, .45, 0}, {0, -.45, 0}, {.45, 0, 0}, {-.45, 0, 0}, {0, 0, .45}, {0, 0, -.45},
            {.3, .3, .3}, {-.3, .3, .3}, {.3, .3, -.3}, {-.3, .3, -.3}};

    private final EntityPlayerMPFake p;
    private final ServerLevel level;
    private final Claims claims;
    private final HoleExit.Rules rules;
    private final Map<BlockPos, BlockState> remembered;
    private final Map<BlockPos, BlockState> glance = new HashMap<>();
    private final Map<BlockPos, Integer> cuts = new HashMap<>();
    private final ExitCosts exits;
    private final Set<BlockPos> refused;
    private Set<BlockPos> hole = Set.of(), dug = Set.of();
    private int rays, usual = HolePlan.NEVER;
    private boolean soaked;

    /** For a look at the shape of the ground alone. */
    HoleSight(EntityPlayerMPFake p) { this(p, null, null, new HashMap<>(), Set.of(), Map.of()); }

    /**
     * @param rules what may be cut and built on here
     * @param remembered what was seen before, kept up to date here
     * @param refused blocks that did not come out
     * @param disliked places to get out at that cost extra
     */
    HoleSight(EntityPlayerMPFake p, Claims claims, HoleExit.Rules rules, Map<BlockPos, BlockState> remembered,
              Set<BlockPos> refused, Map<BlockPos, Integer> disliked) {
        this.p = p;
        this.level = p.level();
        this.claims = claims;
        this.rules = rules;
        this.remembered = remembered;
        this.refused = refused;
        this.exits = new ExitCosts(refused, disliked);
    }

    /** Where the feet have been able to get to on this way out so far, and what has been cut. */
    HoleSight inside(Set<BlockPos> hole, Set<BlockPos> dug) {
        this.hole = hole;
        this.dug = dug;
        return this;
    }

    /** Running water beside a block is no reason to leave it. A pool or lava still is. */
    HoleSight soaked(boolean soaked) {
        this.soaked = soaked;
        return this;
    }

    /** The cell the feet are in. On a path or a field they stand a little below the next one up. */
    static BlockPos feet(EntityPlayerMPFake p) { return BlockPos.containing(p.getX(), p.getY() + 0.13, p.getZ()); }

    static BlockPos pos(At at) { return new BlockPos(at.x(), at.y(), at.z()); }
    static At at(BlockPos pos) { return new At(pos.getX(), pos.getY(), pos.getZ()); }

    @Override public HolePlan.Kind kind(At at) { return kind(pos(at)); }
    @Override public int cut(At at) { return cut(pos(at)); }
    @Override public boolean gift(At at) { return gift(pos(at)); }
    @Override public boolean loose(At at) { return loose(pos(at)); }
    @Override public int sink(At at) {
        var pos = pos(at);
        return TowerSteps.own(level, pos) ? measure(pos, true) : HolePlan.NEVER;
    }
    @Override public boolean place(At at) { return place(pos(at)); }
    @Override public int dislike(At at) { return exits.dislike(pos(at), null); }
    @Override public int strollCost(At start, At from, At to) { return exits.strollCost(start, from, to); }
    @Override public boolean inside(At at) { return hole.contains(pos(at)) || dug.contains(pos(at)); }

    BlockState state(BlockPos pos) {
        if (glance.containsKey(pos)) return glance.get(pos);
        var state = look(pos);
        if (state != null) remembered.put(pos.immutable(), state);
        else state = remembered.get(pos);
        glance.put(pos.immutable(), state);
        return state;
    }

    private BlockState look(BlockPos pos) {
        if (rays > RAYS || !level.isInWorldBounds(pos) || covered(pos)) return null;
        for (var point : POINTS) {
            rays++;
            var to = new Vec3(pos.getX() + .5 + point[0], pos.getY() + .5 + point[1], pos.getZ() + .5 + point[2]);
            // Grass and flowers hide nothing.
            var hit = Sight.soil(p, to);
            if (hit == null) return null;
            if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos)) return level.getBlockState(pos);
        }
        return null;
    }

    /** Every face turned this way lies against a full block or against something that is out of view itself. */
    private boolean covered(BlockPos pos) {
        var eye = p.getEyePosition();
        for (var side : Direction.values()) {
            double off = switch (side.getAxis()) {
                case X -> eye.x - pos.getX();
                case Y -> eye.y - pos.getY();
                case Z -> eye.z - pos.getZ();
            };
            if (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? off <= 1 : off >= 0) continue;
            var next = pos.relative(side);
            // From here on towards the eye, so this ends.
            if (BlockPos.containing(eye).equals(next)) return false;
            var state = state(next);
            if (state != null && !state.isSolidRender()) return false;
        }
        return !BlockPos.containing(eye).equals(pos);
    }

    HolePlan.Kind kind(BlockPos pos) {
        var state = state(pos);
        if (state == null) return HolePlan.Kind.UNKNOWN;
        if (state.is(Blocks.WATER)) return HolePlan.Kind.WET;
        if (!state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.COBWEB)
                || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.MAGMA_BLOCK)
                // The plate of a trap. Nobody has to step on it to get out.
                || state.is(Blocks.STONE_PRESSURE_PLATE)) return HolePlan.Kind.BAD;
        if (state.is(BlockTags.WOODEN_DOORS)) return state.getValue(DoorBlock.OPEN) ? HolePlan.Kind.OPEN : HolePlan.Kind.DOOR;
        if (state.is(BlockTags.FENCE_GATES)) return state.getValue(FenceGateBlock.OPEN) ? HolePlan.Kind.OPEN : HolePlan.Kind.DOOR;
        var shape = state.getCollisionShape(level, pos);
        // Beside lava it will be full of it in a second.
        if (shape.isEmpty()) return lava(pos) ? HolePlan.Kind.BAD : HolePlan.Kind.OPEN;
        double top = shape.max(Direction.Axis.Y);
        return top <= 0.51 ? HolePlan.Kind.LOW : top <= 1.001 ? HolePlan.Kind.FIRM : HolePlan.Kind.TALL;
    }

    private boolean lava(BlockPos pos) {
        for (var side : Direction.values()) {
            if (side == Direction.DOWN) continue;
            var state = state(pos.relative(side));
            if (state != null && state.is(Blocks.LAVA)) return true;
        }
        return false;
    }

    int cut(BlockPos pos) {
        var known = cuts.get(pos);
        if (known != null) return known;
        int ticks = measure(pos, false);
        cuts.put(pos.immutable(), ticks);
        return ticks;
    }

    /** @param step it is taken out from above, by whoever stands on it */
    private int measure(BlockPos pos, boolean step) {
        if (claims == null || refused.contains(pos) || !Protection.permits(p, pos)) return HolePlan.NEVER;
        var state = state(pos);
        if (state == null) return wetBelowMap(pos) || claims.building(pos) ? HolePlan.NEVER : usual() + risk(pos);
        if (!sound(state) || !(rules.mayCut(p, pos, state) || step && rules.mayTake(p, pos)) || besideFluid(pos)) return HolePlan.NEVER;
        // There was water behind it. Rather through a wall that has always been dry.
        return ticks(p, pos, state) + risk(pos) + (claims.dams.has(pos) ? 60 : 0);
    }

    /** Nobody of the crew has seen what lies behind it. With nothing to stop a leak, rather a longer way through known ground. */
    private int risk(BlockPos pos) {
        if (level != level.getServer().overworld()) return 0;
        for (var side : Direction.values())
            if (side != Direction.DOWN && state(pos.relative(side)) == null && claims.sighted(pos.getX() + side.getStepX(), pos.getZ() + side.getStepZ()) == null)
                // What comes from above comes on the own head.
                return (plain(p, stack -> true) < 0 ? 60 : 10) * (side == Direction.UP ? 2 : 1);
        return 0;
    }

    /** What the walls in view take. Earth out of view is taken to be the same and a little worse. */
    private int usual() {
        if (usual != HolePlan.NEVER) return usual;
        var feet = feet(p);
        int worst = 0;
        for (var side : Direction.Plane.HORIZONTAL) for (int up = 0; up < 2; up++) {
            var pos = feet.relative(side).above(up);
            var state = state(pos);
            if (state != null && sound(state) && rules.mayCut(p, pos, state)) worst = Math.max(worst, ticks(p, pos, state));
        }
        return usual = worst == 0 ? 60 : worst + 4;
    }

    boolean place(BlockPos pos) {
        return claims != null && Protection.permits(p, pos) && rules.mayPlace(p, pos) && !refused.contains(pos);
    }

    boolean gift(BlockPos pos) {
        var state = state(pos);
        if (state == null) return false;
        if (Excavate.soil(state) && !state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)) return room();
        return (state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.NETHERRACK)
                || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE)) && best(p, state) >= 0 && room();
    }

    private Boolean room;
    private boolean room() {
        if (room == null) room = p.getInventory().getFreeSlot() >= 0;
        return room;
    }

    boolean loose(BlockPos pos) {
        var state = state(pos);
        return state != null && (Excavate.loose(state) || state.is(Blocks.SUSPICIOUS_SAND) || state.is(Blocks.SUSPICIOUS_GRAVEL));
    }

    record ExitCosts(Set<BlockPos> refused, Map<BlockPos, Integer> disliked) {
        int strollCost(At start, At from, At to) {
            var feet = pos(to);
            if (disliked.isEmpty() || start.y() != from.y() || start.y() != to.y()) return dislike(feet, null);
            // On a previous landing all four flat neighbours may be excluded.
            // Allow only steps away from that column, including a turn before leaving its radius.
            var origin = pos(start);
            return dislike(feet, origin.distSqr(feet) > origin.distSqr(pos(from)) ? origin : null);
        }

        int dislike(BlockPos feet, BlockPos leaving) {
            int cost = refused.contains(feet) ? HolePlan.REFUSED : 0;
            for (var entry : disliked.entrySet()) {
                var exit = entry.getKey();
                if (!exit.closerThan(feet, 1.5)) continue;
                if (leaving != null && entry.getValue() == HolePlan.REFUSED
                        && (exit.equals(leaving) || exit.above().equals(leaving))) continue;
                cost += entry.getValue();
            }
            return cost;
        }
    }

    /** Water or lava seen next to it, now or by anybody of the crew before. It would come in. */
    private boolean besideFluid(BlockPos pos) {
        if (wetBelowMap(pos)) return true;
        for (var side : Direction.values()) {
            var next = pos.relative(side);
            var state = state(next);
            if (state == null || state.getFluidState().isEmpty()) continue;
            if (!soaked || !stream(state)) return true;
        }
        return false;
    }

    /** The crew's map holds the last seen top of each column. A pool is taken to be a few blocks deep. */
    private boolean wetBelowMap(BlockPos pos) {
        if (level != level.getServer().overworld()) return false;
        if (pool(pos.getX(), pos.getZ(), pos.getY() - 1)) return true;
        for (var side : Direction.Plane.HORIZONTAL)
            if (pool(pos.getX() + side.getStepX(), pos.getZ() + side.getStepZ(), pos.getY())) return true;
        return false;
    }

    private boolean pool(int x, int z, int y) {
        var cell = claims.sighted(x, z);
        if (cell == null || !cell.block().equals("lava") && !cell.block().equals("water") || y > cell.y() || y < cell.y() - 4) return false;
        // The map cannot tell a lake from the stream that somebody stands in. The own eyes can.
        return !soaked || !stream(state(new BlockPos(x, cell.y(), z)));
    }

    static boolean stream(BlockState state) { return state != null && state.is(Blocks.WATER) && !state.getFluidState().isSource(); }

    /** Whether water is in sight against this gap from a side or from above. Aims just through each face of the gap. */
    boolean leaks(BlockPos gap) {
        boolean leaks = false;
        for (var side : Direction.values()) {
            if (side == Direction.DOWN) continue;
            var next = gap.relative(side);
            var face = Vec3.atCenterOf(gap).add(side.getUnitVec3().scale(0.55));
            var there = level.getBlockState(next);
            // The stone goes back in before the next look. Water not kept in mind here was met again from the next cell, ten times in a row.
            if (Sight.hits(Sight.ray(p, face, Sight.RANGE, ClipContext.Fluid.ANY), next) && comes(there)) {
                remembered.put(next.immutable(), there);
                leaks = true;
            }
            var seen = state(next);
            if (seen != null && comes(seen)) leaks = true;
        }
        return leaks;
    }

    /** More of the stream the feet are in anyway does no harm. */
    private boolean comes(BlockState state) { return state.is(Blocks.WATER) && !(soaked && p.isInWater() && stream(state)); }

    int rays() { return rays; }

    // What may be broken, and how long it takes.

    /** Whoever asks, these stay: containers, doors, water and what only a diamond gets through. */
    static boolean sound(BlockState state) {
        return !state.isAir() && !state.hasBlockEntity() && state.getFluidState().isEmpty() && !state.is(Blocks.OBSIDIAN)
                && !state.is(BlockTags.DOORS) && !state.is(BlockTags.FENCE_GATES) && !state.is(BlockTags.TRAPDOORS);
    }

    /** Ground, rock, ice and snow as the world made them, and wild growth. Never anything somebody made. */
    static boolean natural(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        if (!sound(state) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE)) return false;
        return earth(p, pos, state) || state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                || state.is(BlockTags.OVERWORLD_NATURAL_LOGS);
    }

    static boolean earth(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        return BlockCut.cuttable(p, pos, state) && !state.is(Blocks.NETHER_WART) || Excavate.ore(state) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.SNOW) || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE) || state.is(Blocks.MUD)
                || state.is(Blocks.MYCELIUM) || state.is(Blocks.MUDDY_MANGROVE_ROOTS) || state.is(Blocks.BASALT) || state.is(Blocks.BLACKSTONE)
                || state.is(Blocks.SOUL_SAND) || state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.WARPED_NYLIUM)
                || state.is(Blocks.END_STONE) || state.is(Blocks.NETHER_QUARTZ_ORE);
    }

    static int ticks(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        float hardness = state.getDestroySpeed(p.level(), pos);
        if (hardness < 0) return HolePlan.NEVER;
        int slot = best(p, state);
        var tool = slot < 0 ? ItemStack.EMPTY : p.getInventory().getItem(slot);
        return HolePlan.effort(hardness, Math.max(1, tool.getDestroySpeed(state)), !state.requiresCorrectToolForDrops() || slot >= 0 && tool.isCorrectToolForDrops(state));
    }

    /** The slot with the tool that helps with this block. Below zero when a bare hand does as well. */
    static int best(EntityPlayerMPFake p, BlockState state) {
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.isDamageableItem() || stack.getMaxDamage() - stack.getDamageValue() <= 2) continue;
            if (state.requiresCorrectToolForDrops() && !stack.isCorrectToolForDrops(state)) continue;
            float s = stack.getDestroySpeed(state);
            if (s <= speed) continue;
            speed = s;
            best = i;
        }
        return best;
    }

    // What may be put down.

    private static final net.minecraft.world.item.Item[] PLAIN = {Items.DIRT, Items.COARSE_DIRT, Items.NETHERRACK, Items.COBBLESTONE,
            Items.COBBLED_DEEPSLATE, Items.ANDESITE, Items.DIORITE, Items.GRANITE, Items.TUFF, Items.GRAVEL, Items.SAND, Items.RED_SAND, Items.STONE};

    /** The carried block with the least better use: earth, rubble, sand, then boards and at last a log. */
    static int plain(EntityPlayerMPFake p, Predicate<ItemStack> spend) {
        for (var item : PLAIN) for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(item) && stack.getComponentsPatch().isEmpty() && spend.test(stack)) return i;
        }
        for (var tag : java.util.List.of(net.minecraft.tags.ItemTags.PLANKS, net.minecraft.tags.ItemTags.LOGS)) for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(tag) && stack.getComponentsPatch().isEmpty() && spend.test(stack)) return i;
        }
        return -1;
    }

    static int supply(EntityPlayerMPFake p, Predicate<ItemStack> spend) {
        int slot = plain(p, spend);
        if (slot < 0) return 0;
        boolean wood = worth(p, slot) > 5;
        int count = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !spend.test(stack)) continue;
            if (wood ? stack.is(net.minecraft.tags.ItemTags.PLANKS) || stack.is(net.minecraft.tags.ItemTags.LOGS)
                    : java.util.Arrays.stream(PLAIN).anyMatch(stack::is)) count += stack.getCount();
        }
        return count;
    }

    static int worth(EntityPlayerMPFake p, int slot) {
        if (slot < 0) return 0;
        var stack = p.getInventory().getItem(slot);
        return stack.is(net.minecraft.tags.ItemTags.LOGS) ? 40 : stack.is(net.minecraft.tags.ItemTags.PLANKS) ? 20 : 0;
    }

    /** A point on this block that a crosshair can rest on from here, or null. */
    static Vec3 aim(EntityPlayerMPFake p, BlockPos pos) {
        for (var point : POINTS) {
            var to = new Vec3(pos.getX() + .5 + point[0], pos.getY() + .5 + point[1], pos.getZ() + .5 + point[2]);
            if (Sight.hits(Sight.ray(p, to, Sight.RANGE), pos)) return to;
        }
        // Low and high on each side, for a block half behind another.
        for (var side : Direction.values()) for (double a : new double[]{-.35, .35}) for (double b : new double[]{-.35, .35}) {
            var face = Vec3.atCenterOf(pos).add(side.getUnitVec3().scale(.499));
            var to = switch (side.getAxis()) {
                case X -> face.add(0, a, b);
                case Y -> face.add(a, 0, b);
                case Z -> face.add(a, b, 0);
            };
            if (Sight.hits(Sight.ray(p, to, Sight.RANGE), pos)) return to;
        }
        return null;
    }

    /** What the crosshair meets first on the way to this block: grass or a flower in front of it, to be brushed away. */
    static BlockPos before(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.NONE);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(pos)) return null;
        var state = p.level().getBlockState(hit.getBlockPos());
        return plant(state) ? hit.getBlockPos() : null;
    }

    static boolean plant(BlockState state) {
        return BlockCut.litter(state) || NavigationTerrain.cover(state) || state.is(BlockTags.FLOWERS) || state.is(Blocks.VINE)
                || state.is(Blocks.MOSS_CARPET) || state.is(Blocks.PALE_MOSS_CARPET);
    }
}
