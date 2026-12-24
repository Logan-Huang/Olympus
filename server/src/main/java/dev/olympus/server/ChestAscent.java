package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Last resort for a loaded miner stranded without a usable return route.
 * Follow only the first exposed ceiling. Recheck after each cut and lift. */
final class ChestAscent extends JobSteps {
    private static final int LIMIT = 64;
    private final Claims claims;
    private final BlockPos start;
    private int lip, cuts;

    private ChestAscent(Claims claims, BlockPos start) {
        this.claims = claims;
        this.start = start;
        lip = start.getY();
    }

    static ChestAscent start(EntityPlayerMPFake p, Claims claims) {
        if (p.level() != p.level().getServer().overworld() || p.getBlockY() >= 50 && !CaveAscent.minePassage(p)
                || !Prospect.packHeavy(p) || !ready(p, claims)) return null;
        var roof = overhead(p);
        if (!natural(p, claims, roof) || roof.getBlockPos().getY() - p.getBlockY() >= LIMIT
                || Pillar.blocks(p) < roof.getBlockPos().getY() - p.getBlockY() + 1) return null;
        return new ChestAscent(claims, p.blockPosition().immutable());
    }

    private static boolean ready(EntityPlayerMPFake p, Claims claims) {
        var feet = p.blockPosition();
        return p.onGround() && Farm.ready(p) && !p.isInPowderSnow && !claims.inYard(feet)
                && !claims.building(feet) && Protection.permits(p, feet)
                && Pillar.material(p) >= 0 && Excavate.pick(p, Blocks.STONE.defaultBlockState()) >= 0;
    }

    private static BlockHitResult overhead(EntityPlayerMPFake p) {
        return Sight.ray(p, p.getEyePosition().add(0, Sight.VIEW, 0), Sight.VIEW, ClipContext.Fluid.ANY);
    }

    private static boolean natural(EntityPlayerMPFake p, Claims claims, BlockHitResult hit) {
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN) return false;
        var pos = hit.getBlockPos();
        if (claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.getFluidState().isEmpty() && (Excavate.stairRock(state) || state.is(Blocks.DIRT)
                || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.SNOW_BLOCK));
    }

    @Override String name() { return "Mining up to shared storage"; }

    @Override Skill next(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        if (!start.atY(feet.getY()).equals(feet) || feet.getY() < start.getY() || !ready(p, claims))
            return fail("Lost safe footing on the way to storage");
        if (!p.level().getEntitiesOfClass(net.minecraft.world.entity.item.FallingBlockEntity.class,
                p.getBoundingBox().expandTowards(0, 5, 0)).isEmpty())
            return fail("Falling material in the shaft");
        var hit = overhead(p);
        if (hit == null) return fail("Cannot see the shaft ceiling");
        // After opening the roof, finish the last two lifts to step onto its lip.
        if (hit.getType() == HitResult.Type.MISS) {
            if (feet.getY() >= lip) return null;
        } else {
            var pos = hit.getBlockPos();
            if (!natural(p, claims, hit) || pos.getY() - start.getY() >= LIMIT)
                return fail("Need another way around this ceiling");
            if (pos.getY() - feet.getY() <= 3) {
                if (++cuts > LIMIT) return fail("Shaft cut limit reached");
                lip = pos.getY() + 1;
                return Excavate.shaft(claims, pos, p.level().getBlockState(pos), Vec3.atCenterOf(pos));
            }
        }
        if (feet.getY() - start.getY() >= LIMIT) return fail("Shaft lift limit reached");
        return Pillar.shaft(feet, claims);
    }
}
