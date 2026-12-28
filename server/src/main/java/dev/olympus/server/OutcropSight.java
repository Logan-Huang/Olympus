package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Look at visible surfaces while walking. Recheck the crosshair and space above before cutting. */
final class OutcropSight {
    record Find(BlockPos pos, BlockState state, Vec3 point) {}

    private final Claims claims;
    private final String wanted;
    private final boolean anyTimber;
    private final WildSource wild;
    private final boolean plant;
    private final boolean flower, crown, thin;
    private final BlockPos from, to;
    private final Set<BlockPos> missed = new HashSet<>();
    private int index;
    private int bankFloor = Integer.MIN_VALUE;

    /** The grove felled last. From then on only trees of another one count, see {@link Groves}. */
    private BlockPos felled;
    /** Where this trip found no tree at all, {@link Groves#MOST} at most. Without all of them it went to and fro between two. */
    private final java.util.List<BlockPos> bare = new java.util.ArrayList<>();

    void elsewhere(BlockPos grove) { felled = grove; }

    /** How many bare spots there have been with this one. */
    int bare(BlockPos grove) {
        felled = null;
        bare.add(grove);
        return bare.size();
    }

    /** Not to be looked at again: the spot is bare, or no other grove than the one felled last. */
    boolean left(int x, int z) {
        for (var spot : bare) if (Groves.same(x - spot.getX(), z - spot.getZ())) return true;
        return felled != null && !Groves.next(x - felled.getX(), z - felled.getZ());
    }

    // Stay on the surveyed terrace. A coastal cut below it can flood and take the next drop.
    void bank(int yardY) { bankFloor = yardY - 2; }

    OutcropSight(Claims claims, String wanted, BlockPos from, BlockPos to) {
        this(claims, wanted, from, to, false);
    }

    OutcropSight(Claims claims, String wanted, BlockPos from, BlockPos to, boolean anyTimber) {
        this.anyTimber = anyTimber;
        this.claims = claims;
        this.wanted = wanted.equals("clay_ball") ? "clay" : wanted;
        wild = WildSource.of(wanted);
        plant = wild != null;
        // Bamboo is as slender as a flower and as crooked. Cane fills its cell.
        flower = plant && (wild.shape() == WildSource.Shape.LOW || wanted.equals("bamboo"));
        crown = plant && wild.shape() == WildSource.Shape.CROWN;
        thin = wanted.equals("snowball");
        this.from = from;
        this.to = to;
    }

    /** Nothing within so many blocks of a finished house counts. */
    void keepOff(int margin) { this.margin = margin; }
    private int margin;

    void skip(Find find) {
        if (missed.size() >= 96) missed.clear();
        missed.add(find.pos());
    }

    Find sweep(EntityPlayerMPFake p, float bearing) {
        var eye = p.getEyePosition();
        for (int i = 0; i < 6; i++) {
            int j = index++ % 96;
            int pitch = switch (j / 24) { case 0 -> 10; case 1 -> 2; case 2 -> 35; default -> -10; };
            var ray = Vec3.directionFromRotation(pitch, bearing + j % 24 * 15);
            var hit = plant || pitch == 2 || pitch < 0 ? Sight.ray(p, eye.add(ray.scale(64)))
                    : Sight.soil(p, eye.add(ray.scale(20)));
            var found = inspect(p, hit);
            if (found != null) return found;
        }
        return null;
    }

    int passes() { return wanted.endsWith("_log") ? 27 : flower ? 62 : crown ? 22 : 16; }

    /** Reacquire a teammate's sighting from our own eyes. A stale report cannot authorize a swing. */
    Find recheck(EntityPlayerMPFake p, ForageMap.Patch report) {
        var at = new BlockPos(report.x(), report.y(), report.z());
        if (p.blockPosition().distSqr(at) > Sight.VIEW * Sight.VIEW) return null;
        var center = Vec3.atBottomCenterOf(at).add(0, thin ? .06 : flower ? .25 : at.getY() < p.getBlockY() ? .98 : .5, 0);
        for (int n = 0; n < (flower ? 4 : 1); n++) {
            var point = flower ? center.add((n & 1) == 0 ? -.14 : .14, 0, (n & 2) == 0 ? -.14 : .14) : center;
            var found = inspect(p, Sight.ray(p, point));
            if (found != null) return found;
        }
        return null;
    }

    /** The cut of a cell next to the last one, when the same material shows there and is in reach. Two rays for each cell. */
    Excavate beside(EntityPlayerMPFake p, BlockPos at) {
        for (double height : new double[] {.98, .5}) {
            var find = inspect(p, Sight.soil(p, Vec3.atBottomCenterOf(at).add(0, height, 0)));
            var cut = find == null || !find.pos().equals(at) ? null : cut(p, find);
            if (cut != null) return cut;
        }
        return null;
    }

    /** The same from the top, and through the water over it. */
    Excavate shoal(EntityPlayerMPFake p, BlockPos at) {
        var find = inspect(p, Sight.solid(p, Vec3.atBottomCenterOf(at).add(0, .98, 0), Sight.RANGE), true);
        return find == null || !find.pos().equals(at) ? null : cut(p, find, true);
    }

    /** Flowers are offset within their cell. Check four low outline points without exceeding sixteen rays a tick. */
    Find near(EntityPlayerMPFake p, int pass) {
        if (wanted.endsWith("_log")) {
            // Check the full visible treeline before choosing a long-distance bearing. A single
            // trunk at twenty blocks can fall between the wider sweeps used during travel.
            var eye = p.getEyePosition();
            int pitch = pass < 9 ? 0 : pass < 18 ? -8 : 8;
            for (int n = pass * 16; n < (pass + 1) * 16; n++) {
                var ray = Vec3.directionFromRotation(pitch, n % 144 * 2.5F);
                var found = inspect(p, Sight.ray(p, eye.add(ray.scale(Sight.VIEW)), Sight.VIEW));
                if (found != null) return found;
            }
            return null;
        }
        int samples = flower ? 980 : crown ? 343 : 245;
        for (int n = pass * 16; n < (pass + 1) * 16 && n < samples; n++) {
            int i = flower ? n / 4 : n;
            var pos = p.blockPosition().offset(i % 7 - 3, i / 49 - 1, i / 7 % 7 - 3);
            // A ground ray skips the outline of grass, flowers, ferns and reeds.
            double height = thin ? .06 : !flower && pos.getY() < p.getBlockY() ? .98 : plant ? .25 : .5;
            var point = Vec3.atBottomCenterOf(pos).add(0, height, 0);
            if (flower) point = point.add((n & 1) == 0 ? -0.14 : 0.14, 0, (n & 2) == 0 ? -0.14 : 0.14);
            var found = inspect(p, plant ? Sight.ray(p, point) : Sight.soil(p, point));
            if (found != null) return found;
        }
        return null;
    }

    /** A look at the kind alone, before anything about its place. Not for timber. */
    boolean wants(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return plant ? wild.on(id) : wanted.equals(id) || wanted.equals("terracotta") && id.equals("clay") || FieldMaterials.substitute(wanted).equals(id);
    }

    Find inspect(EntityPlayerMPFake p, BlockHitResult hit) { return inspect(p, hit, false); }

    /** @param wet water over it is no obstacle */
    private Find inspect(EntityPlayerMPFake p, BlockHitResult hit, boolean wet) {
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = hit.getBlockPos();
        if (pos.getY() < bankFloor || missed.contains(pos) || pos.equals(p.blockPosition().below())
                || left(pos.getX(), pos.getZ())) return null;
        // Nobody walks to the bottom of a river. The look came through the cell in front of this face.
        if (!plant && !wet && !p.level().getFluidState(pos.relative(hit.getDirection())).isEmpty()) return null;
        var state = p.level().getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (Protection.permits(p, pos)) claims.vision.fieldSource(state, pos, p.level().getServer().getTickCount());
        // A natural crown announces an exact timber source. Gather will independently find and verify its trunk.
        boolean naturalWood = anyTimber && id.endsWith("_log") && HouseEnvelope.log(id);
        boolean canopy = wanted.endsWith("_log") && (id.equals(StudioTimber.species(wanted) + "_leaves")
                || anyTimber && id.endsWith("_leaves") && CraftPlan.woods().contains(id.substring(0, id.length() - 7)))
                && !state.getOptionalValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT)
                .orElse(true);
        if (!wants(state) && !naturalWood && !canopy) return null;
        if (from != null && to != null && pos.getX() >= from.getX() - 4 && pos.getX() <= to.getX() + 4
                && pos.getZ() >= from.getZ() - 4 && pos.getZ() <= to.getZ() + 4) return null;
        // A timber hint only starts Gather. That skill independently verifies a real tree, rejects
        // joinery, respects construction claims and never replants near homes.
        if (claims.inYard(pos) || claims.building(pos) || !wanted.endsWith("_log") && claims.nearSettlement(pos) || margin > 0 && claims.besideHouse(pos, margin)
                || !Protection.permits(p, pos)) return null;
        if (plant && !harvestable(p, pos, state)) return null;
        // The middle of a cell lies above a layer of snow.
        var aim = flower || thin ? hit.getLocation().add(hit.getLocation().subtract(p.getEyePosition()).normalize().scale(0.01))
                : hit.getLocation().lerp(Vec3.atCenterOf(pos), 0.03);
        return BlockPos.containing(aim).equals(pos) ? new Find(pos.immutable(), state, aim) : null;
    }

    /** Cane and bamboo keep their root and grow back. A cactus comes off at the ground, where nothing is left that its pieces could fall on. */
    private boolean harvestable(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        if (wanted.equals("sugar_cane")) return BookCane.upper(p, claims, pos);
        if (!StudioHarvest.wild(state, wanted)) return false;
        if (wild.shape() != WildSource.Shape.STALK) return true;
        boolean standing = p.level().getBlockState(pos.below()).is(state.getBlock());
        return wanted.equals("cactus") != standing;
    }

    Excavate cut(EntityPlayerMPFake p, Find target) { return cut(p, target, false); }

    private Excavate cut(EntityPlayerMPFake p, Find target, boolean wet) {
        if (wanted.endsWith("_log")) return null;
        var pos = target.pos();
        if (p.getEyePosition().distanceTo(target.point()) > 4.25 || !Sight.hits(Sight.ray(p, target.point()), pos)
                || pos.equals(p.blockPosition().below()) || !target.state().equals(p.level().getBlockState(pos))) return null;
        if (wanted.equals("sugar_cane"))
            return BookCane.upper(p, claims, pos) ? Excavate.reed(claims, pos, target.state()) : null;
        // An intact crown can have several layers of natural leaves above the one in reach.
        if (!plant || wild.shape() == WildSource.Shape.BLOCK) {
            var over = Vec3.atCenterOf(pos.above());
            var clear = wet ? Sight.solid(p, over, Sight.RANGE) : Sight.soil(p, over);
            if (clear == null || clear.getType() != HitResult.Type.MISS) return null;
        }
        return Excavate.outcrop(claims, pos, target.state(), target.point(), plant ? wanted : null);
    }
}
