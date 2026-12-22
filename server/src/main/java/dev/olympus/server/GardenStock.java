package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PorchBeds.Detail;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/** Only real single flowers and leaf blocks. Seeds and saplings never qualify. */
final class GardenStock {
    private GardenStock() {}

    record Shoot(BlockPos pos, BlockState seen, Vec3 point) {}
    private static final Set<Block> FLOWERS = Set.of(Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER,
            Blocks.OXEYE_DAISY, Blocks.AZURE_BLUET, Blocks.BLUE_ORCHID, Blocks.ALLIUM,
            Blocks.RED_TULIP, Blocks.WHITE_TULIP, Blocks.ORANGE_TULIP, Blocks.PINK_TULIP);

    static boolean flower(BlockState state) { return FLOWERS.contains(state.getBlock()); }

    private static Detail type(BlockState state) {
        if (flower(state)) return Detail.FLOWER;
        return state.is(BlockTags.LEAVES) ? Detail.HEDGE : null;
    }

    static boolean natural(BlockState state) {
        return flower(state) || state.is(BlockTags.LEAVES)
                && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true);
    }

    static int shears(EntityPlayerMPFake p) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(Items.SHEARS) && !stack.isEnchanted() && stack.getDamageValue() < stack.getMaxDamage()) return i;
        }
        return -1;
    }

    static BlockItem carried(EntityPlayerMPFake p, Set<Detail> wanted) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !(stack.getItem() instanceof BlockItem item)) continue;
            var detail = type(item.getBlock().defaultBlockState());
            if (detail != null && wanted.contains(detail)) return item;
        }
        return null;
    }

    static Shoot find(EntityPlayerMPFake p, Claims claims, Set<Detail> wanted, List<ProjectJournal.Entry> homes) {
        if (wanted.isEmpty() || p.getInventory().getFreeSlot() < 0) return null;
        boolean clip = wanted.contains(Detail.HEDGE) && (shears(p) >= 0 || p.getInventory().countItem(Items.IRON_INGOT) >= 5);
        if (!clip && !wanted.contains(Detail.FLOWER)) return null;
        var pos = claims.vision.sprig(p, clip, wanted.contains(Detail.FLOWER), at -> {
            for (var home : homes) if (at.getX() >= home.x()-4 && at.getX() < home.x()+home.width()+4
                    && at.getZ() >= home.z()-4 && at.getZ() < home.z()+home.depth()+4) return false;
            return true;
        });
        if (pos == null || !PorchGardener.permitted(p, claims, pos)) return null;
        // Recheck a remembered sighting at the plant's height to account for low flower outlines.
        for (double height : new double[]{.3, .5, .15}) {
            var point = Vec3.atBottomCenterOf(pos).add(0,height,0);
            if (!Sight.hits(Sight.ray(p,point),pos)) continue;
            var seen = p.level().getBlockState(pos);
            if (natural(seen) && wanted.contains(type(seen)) && (clip || type(seen) == Detail.FLOWER))
                return new Shoot(pos,seen,point);
        }
        return null;
    }

    static final class Collect extends JobSteps {
        private final Tasks tasks;
        private final Shoot source;
        private boolean approached, crafted, cut, checked;
        private int before;

        Collect(Tasks tasks, Shoot source) { this.tasks = tasks; this.source = source; }
        @Override String name() { return "gathering garden supplies"; }

        @Override Skill next(EntityPlayerMPFake p) {
            var pos = source.pos();
            if (!Farm.ready(p) || !PorchGardener.permitted(p, tasks.claims(), pos)) return fail("unsafe cutting");
            if (!p.onGround()) return new BuildRow.Settle();
            if (!approached && p.position().distanceToSqr(Vec3.atCenterOf(pos)) > 2.5 * 2.5) {
                approached = true;
                return new Walk(pos.atY(p.getBlockY()),1.85).surfaceTrip(p.blockPosition());
            }
            if (type(source.seen()) == Detail.HEDGE && !cut && shears(p) < 0) {
                if (crafted || p.getInventory().countItem(Items.IRON_INGOT) < 5) return fail("missing shears");
                crafted = true;
                return tasks.craft("shears",1);
            }
            Item item = source.seen().getBlock().asItem();
            if (!cut) {
                before = p.getInventory().countItem(item);
                cut = true;
                return Excavate.sprig(tasks.claims(), source);
            }
            if (p.getInventory().countItem(item) > before) return null;
            if (!checked) {
                checked = true;
                return new Walk(pos.atY(p.getBlockY()), .72).surfaceTrip(p.blockPosition());
            }
            return new Skill() {
                private int ticks;
                @Override public Outcome tick(EntityPlayerMPFake player) {
                    if (player.getInventory().countItem(item) > before) return Outcome.SUCCESS;
                    return !Farm.ready(player) || ++ticks > 25 ? Outcome.FAILED : Outcome.RUNNING;
                }
                @Override public String detail() { return "checking for the cutting"; }
                @Override public void stop(EntityPlayerMPFake player) {}
            };
        }
    }

    static final class Plant implements Skill {
        private final Claims claims;
        private final BlockPos at;
        private final BlockItem item;

        Plant(Claims claims, BlockPos at, BlockItem item) {
            if (type(item.getBlock().defaultBlockState()) == null) throw new IllegalArgumentException("Expected garden stock");
            this.claims = claims;
            this.at = at;
            this.item = item;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var point = PorchGardener.plantingPoint(p, claims, at);
            if (!p.onGround() || !Farm.ready(p) || point == null
                    || Place.occupied(p,at) || !claims.acquire(p,at,this) || !claims.acquire(p,at.below(),this))
                return Outcome.FAILED;
            var floor = p.level().getBlockState(at.below());
            if (!floor.is(Blocks.DIRT) && !floor.is(Blocks.GRASS_BLOCK)) return Outcome.FAILED;
            var hit = Sight.aim(p,at.below(),point);
            if (hit == null || hit.getDirection() != Direction.UP || !Craft.select(p,Farm.slot(p,item))
                    || !p.mayUseItemAt(at,Direction.UP,p.getMainHandItem())) return Outcome.FAILED;
            int before = p.getInventory().countItem(item);
            UseBlock.click(p,hit);
            return p.level().getBlockState(at).is(item.getBlock()) && p.getInventory().countItem(item) == before-1
                    ? Outcome.SUCCESS : Outcome.FAILED;
        }

        @Override public String detail() { return "planting the border"; }
        @Override public void stop(EntityPlayerMPFake p) { claims.release(this); }
    }
}
