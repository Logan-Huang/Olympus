package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import static dev.olympus.server.Progression.count;

/** Work from a dry bank. A bucket can travel between two independent
 * sightings. An obsidian block loses its provenance on any interruption. */
final class ObsidianCast implements Skill {
    static final class Receipt {
        final BlockPos pos;
        private Receipt(BlockPos pos) { this.pos = pos; }
    }

    private final Claims claims;
    private final BlockPos target;
    private BlockPos bank;
    private final boolean pour;
    private BlockCut cut;
    private int before, wait, lastTick, approach, aligning;
    private boolean stopped;
    private String detail;

    private ObsidianCast(Claims claims, BlockPos target, boolean pour) {
        this.claims = claims;
        this.target = target.immutable();
        this.pour = pour;
        detail = pour ? "casting one obsidian in shallow water" : "collecting one bucket of lava";
    }

    static EnchantSupply.Order plan(EntityPlayerMPFake p, Tasks tasks) {
        var claims = tasks.claims();
        if (!ready(p, claims) || FieldKit.pickFund(p) > 0) return null;
        var bank = p.blockPosition().below();
        if (count(p, Items.LAVA_BUCKET) > 0) {
            for (var d : Direction.Plane.HORIZONTAL) {
                var pos = bank.relative(d);
                if (basin(p, claims, pos))
                    return new EnchantSupply.Order("Cast obsidian for enchanting", new ObsidianCast(claims, pos, true));
            }
            return null;
        }
        boolean bucket = count(p, Items.BUCKET) > 0;
        if (!bucket && count(p, Items.IRON_INGOT) < 6) return null;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int distance = dx * dx + dz * dz;
            if (distance < 8 || distance > 13) continue;
            var pos = bank.offset(dx, 0, dz);
            if (!pool(p, claims, pos)) continue;
            if (bucket) return new EnchantSupply.Order("Collect lava for obsidian", new ObsidianCast(claims, pos, false));
            var table = Workshop.withinReach(p, Blocks.CRAFTING_TABLE, at -> available(p, claims, at));
            if (table != null) return new EnchantSupply.Order("Craft a bucket for obsidian",
                    new Workbench(claims, new Craft("bucket", 1), table, null));
            if (count(p, Items.CRAFTING_TABLE) == 0) return null;
            for (var d : Direction.Plane.HORIZONTAL) {
                var spot = p.blockPosition().relative(d);
                if (spot.below().distSqr(pos) < 13 || !stone(p, claims, spot.below())
                        || !available(p, claims, spot) || Place.support(p, spot, true) == null
                        || !p.level().getBlockState(spot).isAir() || Place.occupied(p, spot)) continue;
                return new EnchantSupply.Order("Craft a bucket for obsidian",
                        Workshop.BenchJob.bucket(tasks, p.blockPosition(), spot));
            }
            return null;
        }
        return null;
    }

    private static boolean ready(EntityPlayerMPFake p, Claims claims) {
        return p.level() == p.level().getServer().overworld() && p.onGround() && Farm.ready(p)
                && p.getDeltaMovement().horizontalDistanceSqr() < 0.0025 && !p.isShiftKeyDown()
                && p.getHealth() >= 16 && p.getFoodData().getFoodLevel() >= 14
                && p.getInventory().getFreeSlot() >= 0
                && p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                && p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                && p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS)
                && !claims.nearSettlement(p.blockPosition()) && stone(p, claims, p.blockPosition().below());
    }

    private static boolean available(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        return Protection.permits(p, pos) && !claims.building(pos) && !claims.nearSettlement(pos);
    }

    private static Vec3 top(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).add(0, 0.999, 0);
    }

    private static boolean stone(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        if (!Sight.hits(Sight.ray(p, top(pos)), pos) || !available(p, claims, pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.TUFF)
                || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE) || state.is(Blocks.ANDESITE)
                || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK);
    }

    private static Vec3 surface(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).add(0, 0.88, 0);
    }

    private static boolean source(EntityPlayerMPFake p, Claims claims, BlockPos pos, Block fluid) {
        if (!Sight.hits(Sight.ray(p, surface(pos), Sight.RANGE, ClipContext.Fluid.ANY), pos)
                || !available(p, claims, pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.is(fluid) && state.getFluidState().isSource();
    }

    /** No lone sources, falls, cauldrons, channels or edges. */
    private static boolean pool(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        if (!source(p, claims, pos, Blocks.LAVA)) return false;
        for (var d : Direction.Plane.HORIZONTAL)
            if (!source(p, claims, pos.relative(d), Blocks.LAVA)) return false;
        return true;
    }

    /** A visible bottom and three sources ensure immediate cooling and refill.
     * The other side must be our dry foothold. Never pour onto the bank. */
    private static boolean basin(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        var bank = p.blockPosition().below();
        if (bank.getY() != pos.getY() || bank.distManhattan(pos) != 1
                || !p.level().getGameRules().get(GameRules.WATER_SOURCE_CONVERSION)
                || !source(p, claims, pos, Blocks.WATER) || !stone(p, claims, pos.below())
                || Place.occupied(p, pos)) return false;
        for (var d : Direction.Plane.HORIZONTAL) {
            var side = pos.relative(d);
            if (!side.equals(bank) && !source(p, claims, side, Blocks.WATER)) return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        int now = p.level().getServer().getTickCount();
        if (stopped || !available(p, claims, target) || !available(p, claims, target.above())
                || !claims.acquire(p, target, this)) return fail("bank unavailable");
        if (cut != null) return harvest(p, now);
        if (pour) {
            if (bank == null) bank = p.blockPosition().below();
            if (++aligning > 40 || !Farm.ready(p) || !p.onGround() || !bank.equals(p.blockPosition().below())
                    || !stone(p, claims, bank) || !source(p, claims, target, Blocks.WATER))
                return fail("unstable bank");
            if (p.position().distanceToSqr(Vec3.atBottomCenterOf(bank.above())) > 0.01) {
                EndMove.hold(p, bank.above());
                return Outcome.RUNNING;
            }
            Survival.inputs(p).stopMovement().setSneaking(false);
            if (p.isShiftKeyDown() || p.getDeltaMovement().horizontalDistanceSqr() > 0.0004) return Outcome.RUNNING;
        }
        if (!ready(p, claims)) return fail("unsafe bank");
        if (FieldKit.pickFund(p) > 0 || !(pour ? basin(p, claims, target) : pool(p, claims, target)))
            return fail("source or equipment changed");
        for (var d : Direction.values())
            if (!claims.acquire(p, target.relative(d), this)) return fail("source in use");
        int slot = Farm.slot(p, pour ? Items.LAVA_BUCKET : Items.BUCKET);
        if (slot < 0 || !Craft.select(p, slot)) return fail("need the bucket");
        var hit = pour ? Sight.aim(p, target.below(), top(target.below()))
                : Sight.aim(p, target, surface(target), ClipContext.Fluid.SOURCE_ONLY);
        if (hit == null || hit.getDirection() != Direction.UP
                || !p.mayUseItemAt(hit.getBlockPos().above(), Direction.UP, p.getMainHandItem()))
            return fail("source out of reach");
        int empty = count(p, Items.BUCKET), full = count(p, Items.LAVA_BUCKET);
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        int change = pour ? 1 : -1;
        if (count(p, Items.BUCKET) != empty + change || count(p, Items.LAVA_BUCKET) != full - change)
            return fail("bucket exchange unconfirmed");
        if (!pour) return Outcome.SUCCESS;
        if (!Sight.hits(Sight.ray(p, top(target)), target) || !p.level().getBlockState(target).is(Blocks.OBSIDIAN))
            return fail("no witnessed conversion");
        cut = BlockCut.cast(new Receipt(target));
        before = count(p, Items.OBSIDIAN);
        lastTick = now;
        return Outcome.RUNNING;
    }

    /** Take the dry edge before the cut. Drops can drift out of reach even
     * before the vanilla pickup delay expires. Never step into the pool. */
    private Outcome harvest(EntityPlayerMPFake p, int now) {
        var origin = Vec3.atBottomCenterOf(bank.above());
        var delta = p.position().subtract(origin);
        var toward = Vec3.atCenterOf(target).subtract(Vec3.atCenterOf(bank));
        double edge = delta.dot(toward);
        if (now != lastTick + 1 || !Farm.ready(p) || !p.onGround() || !stone(p, claims, bank)
                || Math.abs(delta.y) > 0.02 || edge < -0.25 || edge > 0.8
                || Math.abs(delta.x * toward.z - delta.z * toward.x) > 0.35)
            return fail("lost safe reach for pickup");
        lastTick = now;
        if (wait > 0) {
            if (++wait > 95) return fail("pickup timed out");
            if (!source(p, claims, target, Blocks.WATER))
                return wait <= 12 ? Outcome.RUNNING : fail("water refill unconfirmed");
            if (count(p, Items.OBSIDIAN) > before || wait > 40) {
                if (delta.horizontalDistance() > 0.1) EndMove.hold(p, bank.above());
                else return count(p, Items.OBSIDIAN) > before ? Outcome.SUCCESS : fail("drop beyond dry reach");
            }
            return Outcome.RUNNING;
        }
        if (!Sight.hits(Sight.ray(p, top(target)), target) || !p.level().getBlockState(target).is(Blocks.OBSIDIAN))
            return fail("lost sight of the fresh block");
        var input = Survival.inputs(p);
        input.setSneaking(true);
        if (edge < 0.58) {
            if (++approach > 30) return fail("cannot reach the edge");
            Navigator.steer(p, toward, approach > 1);
            return Outcome.RUNNING;
        }
        input.setForward(0).setStrafing(0);
        var result = cut.tick(p);
        detail = cut.detail();
        if (result == Outcome.FAILED) return result;
        if (result == Outcome.SUCCESS) {
            detail = "collecting obsidian on the bank";
            wait = 1;
        }
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        stopped = true;
        if (bank != null) Survival.inputs(p).stopMovement().setSneaking(false);
        if (cut != null) cut.stop(p);
        claims.release(this);
    }
}
