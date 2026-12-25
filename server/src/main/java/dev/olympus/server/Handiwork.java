package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a traveller in the Nether has seen of somebody's work over there. A wall of blackstone with glowstone in it looks like
 * a find, so nothing is cut near a door, a torch, a chest or anything else that does not grow there, nor out of whatever hangs
 * together with one. Only what an eye ray has met counts. When there is more than fits in here, everything stays as it is.
 */
final class Handiwork {
    /** GROUND is the land itself. LOOSE is found in the wild and in walls alike. MADE was put there by a person or a resident. */
    enum Kind { GROUND, LOOSE, MADE }

    /** Blocks between a cut and the next made thing. */
    static final int KEEP = 12;
    static final int MARKS = 2048, CELLS = 4096;
    /** Rays are apart from each other, so a wall is known with gaps. Marks this near to each other are kept as one. */
    private static final int GAP = 2, CUBE = 16, SPREAD = 64;
    /** One look all round goes on while the hands work. It counts for a few steps from where it began. */
    private static final int[] PITCH = {-70, -50, -34, -22, -13, -6, 0, 6, 13, 22, 34, 50, 70};
    private static final int TURN = 4, RAYS = 360 / TURN * PITCH.length, PER_TICK = 48, NEAR = 17, STALE = 6;

    private static final Set<String> GROUND = Set.of("air", "cave_air", "void_air", "water", "lava", "fire", "soul_fire", "bedrock", "netherrack",
            "crimson_nylium", "warped_nylium", "soul_sand", "soul_soil", "gravel", "nether_quartz_ore", "nether_gold_ore", "ancient_debris",
            "crimson_roots", "warped_roots", "nether_sprouts", "weeping_vines", "weeping_vines_plant", "twisting_vines",
            "twisting_vines_plant", "brown_mushroom", "red_mushroom");
    /** Also the walls of fortresses, bastions and broken portals, and the raw stone a crew bridges with. */
    private static final Set<String> LOOSE = Set.of("basalt", "smooth_basalt", "polished_basalt", "blackstone", "gilded_blackstone", "magma_block",
            "glowstone", "shroomlight", "crimson_stem", "warped_stem", "nether_wart_block", "warped_wart_block", "crimson_fungus", "warped_fungus",
            "nether_wart", "bone_block", "dried_ghast", "nether_bricks", "nether_brick_fence", "nether_brick_stairs", "nether_brick_slab",
            "nether_brick_wall", "cracked_nether_bricks", "chiseled_nether_bricks", "blackstone_stairs", "blackstone_slab", "blackstone_wall",
            "polished_blackstone", "polished_blackstone_stairs", "polished_blackstone_slab", "polished_blackstone_wall", "polished_blackstone_bricks",
            "cracked_polished_blackstone_bricks", "chiseled_polished_blackstone", "polished_blackstone_brick_stairs", "polished_blackstone_brick_slab",
            "polished_blackstone_brick_wall", "spawner", "gold_block", "quartz_block", "smooth_quartz",
            "smooth_quartz_slab", "chain", "iron_chain", "lantern", "lodestone", "obsidian", "crying_obsidian",
            "nether_portal", "cobblestone", "cobbled_deepslate", "dirt");

    /** The End adds its own: chorus, the bars around the crystals and the way out. */
    private static final Set<String> END = Set.of("end_stone", "chorus_plant", "chorus_flower", "end_portal", "end_gateway", "dragon_egg", "iron_bars");

    private static final Set<String> LAMPS = Set.of("glowstone", "shroomlight");

    private final int keep, range;
    private final boolean end;
    /** Made things by cubes of space, one for every two blocks. */
    private final Map<BlockPos, List<BlockPos>> marks = new HashMap<>();
    private final Set<BlockPos> pairs = new HashSet<>();
    /** Known cells that may belong to a building, the oldest first, and those that do. */
    private final LinkedHashSet<BlockPos> loose = new LinkedHashSet<>();
    /** Those of them that give light, and those that make a wall. */
    private final Set<BlockPos> lamps = new HashSet<>(), walls = new HashSet<>();
    private final Set<BlockPos> owned = new HashSet<>();
    private final ArrayDeque<BlockPos> spreading = new ArrayDeque<>();
    private boolean full;
    private int rays;
    private Vec3 began, looked;

    Handiwork() { this(KEEP); }

    /** @param keep blocks between a cut and the next made thing */
    Handiwork(int keep) { this(keep, NEAR, false); }

    private Handiwork(int keep, int range, boolean end) {
        if (keep < 1 || keep + GAP > CUBE) throw new IllegalArgumentException("Bad distance");
        this.keep = keep;
        this.range = range;
        this.end = end;
    }

    /** In the End a trench is planned as a whole, so one look takes in all of it. */
    static Handiwork end() { return new Handiwork(KEEP, 40, true); }

    /** Four torches hang on the pillar in the middle of the island. Any other was brought. */
    static Kind endKind(String block, int x, int z) {
        return END.contains(block) || block.equals("wall_torch") && Math.abs(x) <= 2 && Math.abs(z) <= 2 ? Kind.GROUND : kind(block);
    }

    /** Whatever is not known to be there by nature was put there. */
    static Kind kind(String block) { return GROUND.contains(block) ? Kind.GROUND : LOOSE.contains(block) ? Kind.LOOSE : Kind.MADE; }

    /**
     * Light grows on ceilings and in the crowns of the great fungi. With rock or brick beside it at the same height it was set
     * into a wall, and often it is seen long before the door is.
     */
    void seen(BlockPos at, Kind kind, String block) {
        boolean lamp = LAMPS.contains(block), wall = !lamp && wall(block);
        if ((lamp || wall) && !full && !owned.contains(at)) for (var side : Direction.Plane.HORIZONTAL) {
            var other = at.relative(side);
            if (!(lamp ? walls : lamps).contains(other)) continue;
            seen(lamp ? at : other, Kind.MADE);
            break;
        }
        seen(at, kind);
        if (loose.contains(at)) {
            if (lamp) lamps.add(at.immutable());
            if (wall) walls.add(at.immutable());
        }
    }

    private static boolean wall(String block) { return block.contains("blackstone") || block.contains("basalt") || block.contains("nether_brick"); }

    void seen(BlockPos at, Kind kind) {
        if (kind == Kind.GROUND || full || owned.contains(at)) return;
        var pos = at.immutable();
        if (kind == Kind.MADE) {
            if (pairs.size() >= MARKS) full = true;
            else if (pairs.add(new BlockPos(pos.getX() >> 1, pos.getY() >> 1, pos.getZ() >> 1)))
                marks.computeIfAbsent(cube(pos), c -> new ArrayList<>()).add(pos);
            forget(pos);
            own(pos);
            return;
        }
        if (loose.contains(pos)) return;
        if (!owned.isEmpty()) for (var other : BlockPos.betweenClosed(pos.offset(-GAP, -GAP, -GAP), pos.offset(GAP, GAP, GAP))) if (owned.contains(other)) {
            own(pos);
            return;
        }
        if (loose.size() >= CELLS) {
            forget(loose.iterator().next());
        }
        loose.add(pos);
    }

    private boolean forget(BlockPos pos) {
        lamps.remove(pos);
        walls.remove(pos);
        return loose.remove(pos);
    }

    private void own(BlockPos pos) {
        if (owned.size() >= CELLS) full = true;
        else if (owned.add(pos)) spreading.add(pos);
    }

    /** A bounded part of finding out what hangs together. */
    void settle() {
        for (int i = 0; i < SPREAD && !spreading.isEmpty(); i++) {
            var from = spreading.poll();
            for (var other : BlockPos.betweenClosed(from.offset(-GAP, -GAP, -GAP), from.offset(GAP, GAP, GAP)))
                if (forget(other)) own(other.immutable());
        }
    }

    boolean settled() { return spreading.isEmpty(); }

    /** This block stays where it is. */
    boolean keeps(BlockPos pos) {
        if (full || owned.contains(pos)) return true;
        if (marks.isEmpty()) return false;
        // A mark may stand for one that is a little nearer.
        double far = (keep + GAP) * (double) (keep + GAP);
        var here = cube(pos);
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
            for (var mark : marks.getOrDefault(here.offset(x, y, z), List.of())) if (mark.distSqr(pos) <= far) return true;
        return false;
    }

    private static BlockPos cube(BlockPos pos) {
        return new BlockPos(Math.floorDiv(pos.getX(), CUBE), Math.floorDiv(pos.getY(), CUBE), Math.floorDiv(pos.getZ(), CUBE));
    }

    // ---- With the traveller's own eyes ----

    void seen(BlockPos pos, BlockState state) {
        String block = CellMatch.path(state.getBlock());
        seen(pos, end ? endKind(block, pos.getX(), pos.getZ()) : kind(block), block);
    }

    /** Somebody's block, by what has been seen so far or by the records of the settlement. */
    boolean keeps(ServerPlayer p, BlockPos pos, BlockState state) {
        seen(pos, state);
        return keeps(pos) || BlastDamage.owned(p.level(), pos);
    }

    /** Once a tick. */
    void look(ServerPlayer p) {
        settle();
        var eye = p.getEyePosition();
        if (rays == 0 || began.distanceToSqr(eye) > STALE * STALE) {
            rays = 0;
            began = eye;
        }
        for (int i = 0; i < PER_TICK && rays < RAYS; i++, rays++) {
            var way = Vec3.directionFromRotation(PITCH[rays % PITCH.length], rays / PITCH.length * TURN);
            var hit = Sight.ray(p, eye.add(way.scale(range)), range, ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.BLOCK) seen(hit.getBlockPos(), p.level().getBlockState(hit.getBlockPos()));
        }
        if (rays < RAYS) return;
        rays = 0;
        looked = began;
    }

    /** Whether it has looked all round from here. Nothing is cut before that. */
    boolean ready(ServerPlayer p) { return settled() && looked != null && looked.distanceToSqr(p.getEyePosition()) <= STALE * STALE; }
}
