package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/**
 * Break one seen block with the ordinary start, swing and finish packets and the best carried tool.
 * Portal work may cut obsidian, gravel, plain ground and its own scaffold, and ripe nether wart.
 * Never a lit portal's frame, a container, bedrock or fluid.
 */
final class BlockCut implements Skill {
    private final BlockPos pos;
    private final Vec3 point;
    private BlockState seen;
    private boolean ownCast;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private int ticks;
    private String detail;
    private Claims foliage;
    private java.util.function.BiPredicate<BlockPos, BlockState> bare;

    BlockCut(BlockPos pos, Vec3 point) {
        this.pos = pos.immutable();
        this.point = point;
        detail = "cut " + pos.toShortString();
    }

    /** Aim at the top of the block under the feet: the scaffold comes down one block at a time. */
    static BlockCut under(BlockPos pos) {
        return new BlockCut(pos, Vec3.atCenterOf(pos).add(0, 0.499, 0));
    }

    /** An individually reserved, visible village bale. Never add hay to general terrain cuts. */
    static BlockCut bale(BlockPos pos) {
        var cut = new BlockCut(pos, Vec3.atCenterOf(pos));
        cut.bale = true;
        return cut;
    }
    private boolean bale;

    /** Only the visible masonry on a reserved stair around a confirmed pyramid mosaic. */
    static BlockCut pyramid(BlockPos pos, Vec3 point) {
        var cut = new BlockCut(pos, point);
        cut.pyramid = true;
        return cut;
    }
    private boolean pyramid;

    /** Wild leaves, trunks and loose ground cover only, for someone climbing down out of a tree or digging in. */
    static BlockCut foliage(BlockPos pos, Vec3 point, Claims claims) {
        var cut = new BlockCut(pos, point);
        cut.foliage = claims;
        return cut;
    }

    /** Loose growth lying on the ground, which a hand brushes away and which hides the block under it. */
    static boolean litter(BlockState state) {
        return state.is(Blocks.LEAF_LITTER) || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN);
    }

    static boolean wild(EntityPlayerMPFake p, BlockPos pos, BlockState state, Claims claims) {
        boolean leaf = state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true);
        return (leaf || litter(state) || state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) && state.getFluidState().isEmpty()
                && !claims.inYard(pos) && !claims.building(pos) && Protection.permits(p, pos);
    }

    /** Any natural block or plant, also without the tool that would keep it: somebody has to get out of a hole. */
    static BlockCut bare(BlockPos pos, Vec3 point, java.util.function.BiPredicate<BlockPos, BlockState> rule) {
        var cut = new BlockCut(pos, point);
        cut.bare = rule;
        return cut;
    }

    private boolean allowed(EntityPlayerMPFake p, BlockState state) {
        if (pyramid) return PyramidTrip.masonry(state);
        if (bale) return state.is(Blocks.HAY_BLOCK);
        return bare != null ? bare.test(pos, state) : foliage != null ? wild(p, pos, state, foliage) : cuttable(p, pos, state);
    }

    /** Only a witnessed, just-converted source. Its floor, water on three sides
     * and dry bank were visible before pouring. No lookup behind the new block. */
    static BlockCut cast(ObsidianCast.Receipt receipt) {
        var cut = under(receipt.pos);
        cut.seen = Blocks.OBSIDIAN.defaultBlockState();
        cut.ownCast = true;
        return cut;
    }

    static boolean ground(BlockState state) {
        return Excavate.soil(state) || state.is(Blocks.DIRT_PATH) || state.is(Blocks.NETHERRACK)
                || state.is(Blocks.SOUL_SOIL) || state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE) || state.is(Blocks.SAND)
                || state.is(Blocks.RED_SAND) || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.TUFF)
                // Under every beach and desert, and the shells of caves.
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.CALCITE)
                || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.CLAY) || state.is(Blocks.SMOOTH_BASALT);
    }

    static boolean cuttable(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        if (state.is(Blocks.OBSIDIAN)) {
            // Never take a block out of a lit portal's frame.
            for (var side : Direction.values())
                if (p.level().getBlockState(pos.relative(side)).is(Blocks.NETHER_PORTAL)) return false;
            return true;
        }
        if (state.is(Blocks.NETHER_WART)) return state.getValue(NetherWartBlock.AGE) >= NetherWartBlock.MAX_AGE;
        // The hills of the badlands are terracotta. Anywhere else somebody laid it.
        return state.is(Blocks.GRAVEL) || ground(state) || state.is(BlockTags.TERRACOTTA)
                && p.level().getBiome(pos).is(net.minecraft.tags.BiomeTags.IS_BADLANDS);
    }

    private static int toolFor(EntityPlayerMPFake player, BlockState state, boolean ownCast) {
        var inventory = player.getInventory();
        int best = -1, spare = -1;
        float speed = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || state.requiresCorrectToolForDrops() && !stack.isCorrectToolForDrops(state)) continue;
            if (ownCast && (!FieldTools.ordinary(stack)
                    || stack.getMaxDamage() - stack.getDamageValue() <= MiningReserve.ORE_RESERVE)) continue;
            if (stack.isDamageableItem() && stack.getMaxDamage() - stack.getDamageValue() <= 2) continue;
            // As in Excavate: the last of a diamond pickaxe is for obsidian while a lesser one can cut this.
            if (stack.is(net.minecraft.world.item.Items.DIAMOND_PICKAXE) && FieldKit.usesLeft(stack) < FieldKit.PICK_RESERVE
                    && state.requiresCorrectToolForDrops() && !state.is(BlockTags.NEEDS_DIAMOND_TOOL)) {
                spare = i;
                continue;
            }
            float s = stack.getDestroySpeed(state);
            if (s > speed) {
                speed = s;
                best = i;
            }
        }
        if (best < 0) best = spare;
        if (best < 0 && !state.requiresCorrectToolForDrops()) {
            best = inventory.getFreeSlot();
            // A full pack still breaks soft blocks with whatever plain item is in hand.
            if (best < 0) best = inventory.getSelectedSlot();
        }
        return best;
    }

    /** The tool that helps, or else the hand: an empty slot, or anything that does not wear out. */
    private static int helpful(EntityPlayerMPFake player, BlockState state) {
        int slot = HoleSight.best(player, state);
        if (slot >= 0) return slot;
        var inventory = player.getInventory();
        if (!inventory.getSelectedItem().isDamageableItem()) return inventory.getSelectedSlot();
        slot = inventory.getFreeSlot();
        for (int i = 0; slot < 0 && i < 36; i++) if (!inventory.getItem(i).isDamageableItem()) slot = i;
        return slot < 0 ? inventory.getSelectedSlot() : slot;
    }

    static boolean hasTool(EntityPlayerMPFake player, BlockState state) {
        return !state.requiresCorrectToolForDrops() || toolFor(player, state, false) >= 0;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        int limit = bare != null ? 900 : seen != null && seen.is(Blocks.OBSIDIAN) ? 600 : 240;
        if (++ticks > limit || !player.isAlive() || player.containerMenu != player.inventoryMenu
                || player.isPassenger() || !Protection.permits(player, pos)) return fail("unsafe cut");
        var current = player.level().getBlockState(pos);
        if (seen == null) {
            if (!allowed(player, current)) return fail("not a block to cut at " + pos.toShortString());
            seen = current;
        }
        var hit = Sight.aim(player, pos, point);
        if (hit == null) return fail("cannot aim at " + pos.toShortString());
        if (current != seen) return fail("block changed");
        if (side == null) {
            int slot = bare != null ? helpful(player, seen) : toolFor(player, seen, ownCast);
            if (slot < 0 || !Craft.select(player, slot)) return fail("need the right tool");
            tool = player.getMainHandItem().copy();
            side = hit.getDirection();
            boolean instant = seen.getDestroyProgress(player, player.level(), pos) >= 1;
            send(player, Action.START_DESTROY_BLOCK);
            if (instant) {
                player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                side = null;
                return verify(player);
            }
        } else {
            if (!ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) return fail("tool changed");
            float speed = seen.getDestroyProgress(player, player.level(), pos);
            if (!Float.isFinite(speed) || speed <= 0) return fail("unbreakable");
            progress += speed;
        }
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) {
            detail = "cutting " + pos.toShortString();
            return Outcome.RUNNING;
        }
        send(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        return verify(player);
    }

    private Outcome verify(EntityPlayerMPFake player) {
        if (!player.level().getBlockState(pos).isAir()) return fail("break rejected");
        TrailWalk.changed(player.level(), pos);
        detail = "cut " + pos.toShortString();
        return Outcome.SUCCESS;
    }

    private void send(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, side, 0));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /** A cut restarts from nothing after an interruption, as a player's would. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        stop(player);
        ticks = 0;
        seen = null;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (side != null && !player.isRemoved()) send(player, Action.ABORT_DESTROY_BLOCK);
        side = null;
        progress = 0;
    }
}
