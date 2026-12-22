package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Take obsidian that has more lava under it without losing it. A drop can be picked up only after half a second, and by
 * then it has fallen out of reach of somebody standing on top: about three in four burn. So open one block, cool the lava
 * under it with the bucket, stand in the hole on the new floor, and take the blocks around it from the side. Their drops
 * land at the feet. The block to climb out on, and the two beside it, stay.
 */
final class ObsidianPit implements Skill {
    private enum Step { APPROACH, OPEN, LOOK, COOL, SCOOP, ENTER, TAKE, LEAVE }
    private static final int CATCH = 16;

    private final BlockPos pit, ledge;
    private final Direction along;
    private final List<BlockPos> around;
    private final int wanted;
    private final Navigator walker = new Navigator().detour().poised();
    /** Three blocks from the floor to the rock overhead are room enough to hop out. */
    private final Navigator climber = new Navigator(true).detour().poised();
    private Step step = Step.APPROACH;
    private BlockCut cut;
    private int ticks, wait, tries, waited, taken, creeping;
    private int stones;
    private boolean centred;
    private FacePlace stone;
    private String walked = "";
    private String detail = "walking out on the cooled lava", why = "";

    /** @param ledge the block next to the pit to work from and to climb out on */
    ObsidianPit(BlockPos pit, BlockPos ledge, List<BlockPos> around, int wanted) {
        this.pit = pit.immutable();
        this.ledge = ledge.immutable();
        this.along = Direction.getNearest(pit.getX() - ledge.getX(), 0, pit.getZ() - ledge.getZ(), Direction.NORTH);
        this.around = List.copyOf(around);
        this.wanted = wanted;
    }

    BlockPos pit() { return pit; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLava() || ++ticks > 4000)
            return fail("could not work over the lava: " + step + " at " + p.blockPosition().toShortString() + " pit " + pit.toShortString()
                    + " ledge " + ledge.toShortString() + " " + walked + (why.isEmpty() ? "" : ", " + why));
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED) {
                if (++tries > 6) return leave("could not cut the obsidian");
            } else {
                wait = CATCH;
                if (step == Step.OPEN) step = Step.LOOK;
                else taken++;
            }
            return Outcome.RUNNING;
        }
        if (wait > 0) {
            wait--;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var level = p.level();
        switch (step) {
            case APPROACH -> {
                if (!walk(p, ledge.above(), 0.17)) return Outcome.RUNNING;
                step = Step.OPEN;
            }
            case OPEN -> {
                if (!level.getBlockState(pit).is(Blocks.OBSIDIAN)) {
                    step = Step.LOOK;
                    return Outcome.RUNNING;
                }
                var point = Vec3.atCenterOf(pit).add(0, 0.499, 0);
                if (!Sight.hits(Sight.ray(p, point), pit)) return fail("cannot see " + pit.toShortString());
                detail = "opening the cooled lava";
                cut = new BlockCut(pit, point);
            }
            case LOOK -> {
                if (!level.getFluidState(pit).isEmpty()) return fail("lava ran into the hole");
                if (!level.getBlockState(pit).isAir()) return fail("the hole is not open");
                var floor = Sight.ray(p, Vec3.atBottomCenterOf(pit).add(along.getUnitVec3().scale(0.2)).add(0, -0.15, 0), Sight.RANGE, ClipContext.Fluid.ANY);
                if (floor == null || floor.getType() != HitResult.Type.BLOCK) return fail("cannot see the floor of the hole");
                step = level.getFluidState(pit.below()).isEmpty() ? Step.ENTER : Step.COOL;
            }
            case COOL -> {
                detail = "cooling the lava under the hole";
                var wall = pit.relative(along);
                if (slot(p, Items.WATER_BUCKET) < 0 || !Craft.select(p, slot(p, Items.WATER_BUCKET))) return fail("no water to cool the hole with");
                if (FacePlace.aimFace(p, wall, along.getOpposite()) == null || !p.mayUseItemAt(pit, along.getOpposite(), p.getMainHandItem()))
                    return fail("cannot pour into the hole");
                use(p);
                if (!p.getMainHandItem().is(Items.BUCKET) || !level.getBlockState(pit).is(Blocks.WATER)) return fail("pour unconfirmed");
                wait = 6;
                waited = 0;
                step = Step.SCOOP;
            }
            case SCOOP -> {
                if (!scoop(p)) return ++waited < 60 ? Outcome.RUNNING : fail("cannot reach the poured water");
                wait = 8;
                waited = 0;
                step = Step.ENTER;
            }
            case ENTER -> {
                if (!level.getFluidState(pit).isEmpty()) return ++waited < 80 ? Outcome.RUNNING : fail("the hole does not drain");
                if (level.getBlockState(pit.below()).getCollisionShape(level, pit.below()).isEmpty()) return fail("the hole has no floor");
                detail = "stepping into the hole";
                if (!p.blockPosition().equals(pit) ? !walk(p, pit, 0.17) : !centre(p)) return Outcome.RUNNING;
                step = Step.TAKE;
            }
            case TAKE -> {
                // A side nobody could see into was lava after all. It needs a second and a half for each block.
                if (LavaWatch.visible(p, pit, 2, pit.getY()) != null) return leave("lava is running in");
                if (p.getInventory().countItem(Items.OBSIDIAN) >= wanted) return leave("");
                for (var pos : around) {
                    if (!level.getBlockState(pos).is(Blocks.OBSIDIAN)) continue;
                    var face = EndCut.face(pos, p.getEyePosition());
                    if (p.getEyePosition().distanceTo(face) > 4.4 || !Sight.hits(Sight.ray(p, face), pos)) continue;
                    detail = "mining obsidian from the side (" + p.getInventory().countItem(Items.OBSIDIAN) + " carried)";
                    cut = new BlockCut(pos, face);
                    return Outcome.RUNNING;
                }
                return leave("");
            }
            case LEAVE -> {
                detail = "climbing out of the hole";
                // Off centre the body leans over the next hole, and no walk starts from there.
                if (p.blockPosition().equals(pit) && !centred && !(centred = centre(p))) return Outcome.RUNNING;
                if (stone != null) {
                    if (stone.tick(p) != Outcome.RUNNING) stone = null;
                    return Outcome.RUNNING;
                }
                // Nothing to climb on any more. A stone in its place does as well.
                if (p.blockPosition().equals(pit) && level.getBlockState(ledge).getCollisionShape(level, ledge).isEmpty()
                        && stones++ < 4 && (stone = FacePlace.against(p, ledge)) != null) return Outcome.RUNNING;
                if (!walk(p, ledge.above(), 0.3)) return Outcome.RUNNING;
                Olympus.LOG.info("event=nether_portal stage=pit agent={} at={} taken={} carried={} note={}", p.getScoreboardName(),
                        pit.toShortString(), taken, p.getInventory().countItem(Items.OBSIDIAN), why.isEmpty() ? "done" : why);
                return taken > 0 ? Outcome.SUCCESS : fail(why.isEmpty() ? "nothing to take there" : why);
            }
        }
        return step == null ? Outcome.FAILED : Outcome.RUNNING;
    }

    /** @return arrived and standing still. Gives up by going home, or by failing when even that does not work. */
    private boolean walk(EntityPlayerMPFake p, BlockPos cell, double radius) {
        var at = Vec3.atBottomCenterOf(cell);
        if (p.blockPosition().equals(cell) && Math.abs(p.getX() - at.x) <= radius + 0.03 && Math.abs(p.getZ() - at.z) <= radius + 0.03) {
            walker.stop(p);
            climber.stop(p);
            return p.getDeltaMovement().horizontalDistanceSqr() < 1e-4;
        }
        var way = step == Step.LEAVE ? climber : walker;
        var result = way.tick(p, at, radius);
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return false;
        way.stop(p);
        walked = "walk " + result;
        if (++tries > 12) ticks = 100_000;
        wait = 5;
        return false;
    }

    /** Creep to the middle of the hole, crouching so as not to step over an edge. */
    private boolean centre(EntityPlayerMPFake p) {
        var off = Vec3.atBottomCenterOf(pit).subtract(p.position()).horizontal();
        var input = Survival.inputs(p);
        if (off.length() <= 0.07 || ++creeping > 60) {
            input.stopMovement();
            input.setSneaking(false);
            if (p.getDeltaMovement().horizontalDistanceSqr() > 1e-4) return false;
            creeping = 0;
            return true;
        }
        input.setSneaking(true);
        Navigator.steer(p, off.normalize(), true);
        return false;
    }

    private boolean scoop(EntityPlayerMPFake p) {
        int slot = slot(p, Items.BUCKET);
        if (slot < 0 || !Craft.select(p, slot)) return false;
        for (double up : new double[]{0.8, 0.5, 0.2}) {
            if (Sight.aim(p, pit, Vec3.atBottomCenterOf(pit).add(0, up, 0), ClipContext.Fluid.SOURCE_ONLY) == null) continue;
            use(p);
            return p.getMainHandItem().is(Items.WATER_BUCKET);
        }
        return false;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }

    private Outcome leave(String reason) {
        why = reason;
        step = Step.LEAVE;
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /** The water comes along if one click does it. The job looks for a hole again afterwards. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (step == Step.SCOOP) scoop(p);
        stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        walker.stop(p);
        climber.stop(p);
        if (creeping > 0) Survival.inputs(p).setSneaking(false);
        creeping = 0;
    }
}
