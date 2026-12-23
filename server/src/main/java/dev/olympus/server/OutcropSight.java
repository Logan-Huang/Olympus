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
    private final boolean plant;
    private final boolean flower;
    private final BlockPos from, to;
    private final Set<BlockPos> missed = new HashSet<>();
    private int index;
    private int bankFloor = Integer.MIN_VALUE;

    // Stay on the surveyed terrace. A coastal cut below it can flood and take the next drop.
    void bank(int yardY) { bankFloor = yardY - 2; }

    OutcropSight(Claims claims, String wanted, BlockPos from, BlockPos to) {
        this(claims, wanted, from, to, false);
    }

    OutcropSight(Claims claims, String wanted, BlockPos from, BlockPos to, boolean anyTimber) {
        this.anyTimber = anyTimber;
        this.claims = claims;
        this.wanted = wanted.equals("clay_ball") ? "clay" : wanted;
        plant = StudioHarvest.supports(wanted);
        flower = plant && !wanted.endsWith("_leaves") && !wanted.endsWith("_block") && !wanted.equals("sugar_cane");
        this.from = from;
        this.to = to;
    }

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

    int passes() { return wanted.endsWith("_log") ? 27 : flower ? 62 : wanted.endsWith("_leaves") ? 22 : 16; }

    /** Reacquire a teammate's sighting from our own eyes. A stale report cannot authorize a swing. */
    Find recheck(EntityPlayerMPFake p, ForageMap.Patch report) {
        var at = new BlockPos(report.x(), report.y(), report.z());
        if (p.blockPosition().distSqr(at) > Sight.VIEW * Sight.VIEW) return null;
        var center = Vec3.atBottomCenterOf(at).add(0, flower ? .25 : at.getY() < p.getBlockY() ? .98 : .5, 0);
        for (int n = 0; n < (flower ? 4 : 1); n++) {
            var point = flower ? center.add((n & 1) == 0 ? -.14 : .14, 0, (n & 2) == 0 ? -.14 : .14) : center;
            var found = inspect(p, Sight.ray(p, point));
            if (found != null) return found;
        }
        return null;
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
        int samples = flower ? 980 : wanted.endsWith("_leaves") ? 343 : 245;
        for (int n = pass * 16; n < (pass + 1) * 16 && n < samples; n++) {
            int i = flower ? n / 4 : n;
            var pos = p.blockPosition().offset(i % 7 - 3, i / 49 - 1, i / 7 % 7 - 3);
            // A ground ray skips the outline of grass, flowers, ferns and reeds.
            double height = !flower && pos.getY() < p.getBlockY() ? .98 : plant ? .25 : .5;
            var point = Vec3.atBottomCenterOf(pos).add(0, height, 0);
            if (flower) point = point.add((n & 1) == 0 ? -0.14 : 0.14, 0, (n & 2) == 0 ? -0.14 : 0.14);
            var found = inspect(p, plant ? Sight.ray(p, point) : Sight.soil(p, point));
            if (found != null) return found;
        }
        return null;
    }

    private Find inspect(EntityPlayerMPFake p, BlockHitResult hit) {
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = hit.getBlockPos();
        if (pos.getY() < bankFloor || missed.contains(pos) || pos.equals(p.blockPosition().below())) return null;
        var state = p.level().getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (Protection.permits(p, pos)) claims.vision.fieldSource(state, pos, p.level().getServer().getTickCount());
        // A natural crown announces an exact timber source. Gather will independently find and verify its trunk.
        boolean naturalWood = anyTimber && id.endsWith("_log") && HouseEnvelope.log(id);
        boolean crown = wanted.endsWith("_log") && (id.equals(StudioTimber.species(wanted) + "_leaves")
                || anyTimber && id.endsWith("_leaves") && CraftPlan.woods().contains(id.substring(0, id.length() - 7)))
                && !state.getOptionalValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT)
                .orElse(true);
        if (!wanted.equals(id) && !naturalWood && !crown && !(wanted.equals("terracotta") && id.equals("clay"))
                && !FieldMaterials.substitute(wanted).equals(id)) return null;
        if (from != null && to != null && pos.getX() >= from.getX() - 4 && pos.getX() <= to.getX() + 4
                && pos.getZ() >= from.getZ() - 4 && pos.getZ() <= to.getZ() + 4) return null;
        // A timber hint only starts Gather. That skill independently verifies a real tree, rejects
        // joinery, respects construction claims and never replants near homes.
        if (claims.inYard(pos) || claims.building(pos) || !wanted.endsWith("_log") && claims.nearSettlement(pos)
                || !Protection.permits(p, pos)) return null;
        if (plant && !(wanted.equals("sugar_cane") ? BookCane.upper(p, claims, pos) : StudioHarvest.wild(state)))
            return null;
        var aim = flower ? hit.getLocation().add(hit.getLocation().subtract(p.getEyePosition()).normalize().scale(0.01))
                : hit.getLocation().lerp(Vec3.atCenterOf(pos), 0.03);
        return BlockPos.containing(aim).equals(pos) ? new Find(pos.immutable(), state, aim) : null;
    }

    Excavate cut(EntityPlayerMPFake p, Find target) {
        if (wanted.endsWith("_log")) return null;
        var pos = target.pos();
        if (p.getEyePosition().distanceTo(target.point()) > 4.25 || !Sight.hits(Sight.ray(p, target.point()), pos)
                || pos.equals(p.blockPosition().below()) || !target.state().equals(p.level().getBlockState(pos))) return null;
        if (wanted.equals("sugar_cane"))
            return BookCane.upper(p, claims, pos) ? Excavate.reed(claims, pos, target.state()) : null;
        // An intact crown can have several layers of natural leaves above the one in reach.
        if (!plant || wanted.equals("grass_block") || wanted.equals("moss_block")) {
            var clear = Sight.soil(p, Vec3.atCenterOf(pos.above()));
            if (clear == null || clear.getType() != HitResult.Type.MISS) return null;
        }
        return Excavate.outcrop(claims, pos, target.state(), target.point());
    }
}
