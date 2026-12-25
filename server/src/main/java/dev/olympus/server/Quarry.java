package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Harvest only exposed stone ledges. Each stone has its own normal Gather claim, break and pickup. */
final class Quarry implements Skill {
    private final Claims claims;
    private final int count;
    private final Pickups pickups = new Pickups();
    private int ticks;
    private BlockPos origin;
    private QuarryScan scan;
    private Gather gather;
    private BlockPos target;
    private Outcome outcome = Outcome.RUNNING;
    private String reason;
    private boolean exhausted;
    private boolean missingDrop;
    private boolean part;
    private final java.util.Set<BlockPos> inaccessible = new java.util.HashSet<>();
    boolean missingDrop() { return missingDrop; }

    boolean exhausted() { return exhausted; }

    boolean slate() { return source == Blocks.DEEPSLATE; }

    /** Stone still owed on this order, for resuming it after a night's sleep. */
    int remaining() { return count - pickups.cuts; }

    boolean betweenCuts() { return gather == null; }

    // A delayed drop can land on its own or merge with the next cut's drop.
    // Rebase on actual stock, but credit only one cut per successful Gather.
    static final class Pickups {
        private int held;
        private int cuts;

        int cuts() { return cuts; }

        boolean observe(int now) {
            if (now < held) return false;
            held = now;
            return true;
        }

        boolean collect(int now) {
            if (now <= held) return false;
            held = now;
            cuts++;
            return true;
        }
    }

    private final net.minecraft.world.item.Item product;
    private final net.minecraft.world.level.block.Block source;

    Quarry(Claims claims, int count) { this(claims, count, false); }

    Quarry(Claims claims, int count, boolean slate) {
        product = slate ? Items.COBBLED_DEEPSLATE : Items.COBBLESTONE;
        source = slate ? Blocks.DEEPSLATE : Blocks.STONE;
        if (count < 1 || count > 64) throw new IllegalArgumentException("Expected 1 to 64 cobblestone");
        this.claims = claims;
        this.count = count;
    }

    /** Brings home what the pickaxe and the pack are good for. The rest stays open, see {@link #remaining}. */
    Quarry part() {
        part = true;
        return this;
    }

    /**
     * Stones to take now, or 0 when there is nothing to begin with.
     *
     * @param uses stones that the carried pickaxes last for
     * @param room stones that fit into the pack
     * @param part whether fewer than wanted are welcome too
     */
    static int take(int wanted, int uses, int room, boolean part) {
        int able = Math.min(uses, room);
        return able >= wanted ? wanted : part ? able : 0;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (++ticks > 120 + 500 * count) return fail(player, "timeout");
        if (!MenuActions.canUseMenu(player) || player.containerMenu != player.inventoryMenu || player.isPassenger()
                || player.isInWater() || player.isInLava() || player.isOnFire() || player.getHealth() <= 6
                || player.getFoodData().getFoodLevel() <= 0) return fail(player, "unsafe or busy");
        var inventory = player.getInventory();
        if (gather == null) {
            if (!player.onGround()) return Outcome.RUNNING;
            if (scan == null) {
                if (take(player, remaining(), part) == 0) {
                    if (!part || pickups.cuts == 0) return fail(player, "need pickaxe durability and storage");
                    reason = "all that the pickaxe and the pack are good for";
                    return outcome = Outcome.SUCCESS;
                }
                origin = player.blockPosition().immutable();
                scan = new QuarryScan();
            }
            if (!pickups.observe(inventory.countItem(product))) return fail(player, "inventory changed");
            if (!choose(player)) {
                exhausted = scan.exhausted();
                return exhausted ? fail(player, "no exposed unclaimed stone") : Outcome.RUNNING;
            }
        }
        // While the block is still present, abort if another player steps onto it or adds a support load.
        if (Sight.sees(player, target) && (!player.level().getBlockState(target).is(source)
                || !clearTop(player, target))) return fail(player, "ledge changed or occupied");
        var result = gather.tick(player);
        if (result == Outcome.FAILED) {
            // The walk can hide a distant ledge behind a tree or the slope itself.
            // Never retry a break, unpaid drop, unsafe player or changed inventory here.
            if (gather.inaccessible() && inaccessible.size() < 6 && inaccessible.add(target)
                    && inventory.countItem(product) == pickups.held) {
                Olympus.LOG.info("event=quarry_replan agent={} avoid={} reason={}",
                        player.getGameProfile().name(), target.toShortString(), gather.detail());
                release(player);
                scan = null;
                return Outcome.RUNNING;
            }
            missingDrop = gather.lostPickup();
            return fail(player, gather.detail());
        }
        if (result == Outcome.RUNNING) return result;
        release(player);
        if (!pickups.collect(inventory.countItem(product))) {
            return fail(player, "pickup count changed");
        }
        if (remaining() == 0) outcome = Outcome.SUCCESS;
        scan = null;
        return outcome;
    }

    private boolean choose(EntityPlayerMPFake player) {
        for (int i = 0; i < QuarryScan.PER_TICK && !scan.exhausted(); i++) {
            var offset = scan.next();
            var pos = origin.offset(offset.x(), 0, offset.z());
            if (inaccessible.contains(pos) || claims.pits.owns(pos) || claims.building(pos) || claims.inYard(pos) || Craters.homeGround(player.level(), pos)
                    || pos.getY() != player.getBlockY() || !Sight.sees(player, pos) || !Protection.permits(player, pos)
                    || !player.level().getBlockState(pos).is(source)) continue;
            // At most one detailed approach inspection per tick.
            if (!clearTop(player, pos) || !safeApproach(player, pos)) return false;
            var child = new Gather(claims, 1, pos);
            if (!claims.acquire(player, pos, child)) return false;
            target = pos;
            gather = child;
            return true;
        }
        return false;
    }

    private static boolean clearTop(EntityPlayerMPFake player, BlockPos pos) {
        var above = pos.above();
        var ray = Sight.ray(player, Vec3.atCenterOf(above));
        if (ray == null || ray.getType() != HitResult.Type.MISS || !Protection.permits(player, above)
                || !player.level().getBlockState(above).isAir()) return false;
        var space = new AABB(above);
        return !player.getBoundingBox().intersects(space) && player.level().getEntities(player, space,
                e -> e.isAlive() && e.isPickable() && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty();
    }

    private static boolean safeApproach(EntityPlayerMPFake player, BlockPos pos) {
        var terrain = new NavigationTerrain(player);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var adjacent = pos.relative(side);
            var surface = terrain.at(new NavigationRoute.Cell(adjacent.getX(), adjacent.getZ()));
            if (surface.usable() && Math.abs(surface.y() - pos.getY()) < 0.01) return true;
        }
        return false;
    }

    /** Whether the pickaxes and the pack are good for this many. */
    boolean supplied(EntityPlayerMPFake player, int needed) { return take(player, needed, false) > 0; }

    private int take(EntityPlayerMPFake player, int wanted, boolean part) {
        var stone = source.defaultBlockState();
        var drop = new ItemStack(product);
        int capacity = 0;
        int durability = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) capacity += drop.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(stack, drop)) capacity += stack.getMaxStackSize() - stack.getCount();
            if (!stack.is(ItemTags.PICKAXES) || !stack.isCorrectToolForDrops(stone)) continue;
            // Gather selects the fastest pickaxe, so reject a loadout that could silently mine stone instead.
            if (stack.getEnchantments().keySet().stream().anyMatch(key -> key.is(Enchantments.SILK_TOUCH))) return 0;
            if (stack.isDamageableItem()) durability += stack.getMaxDamage() - stack.getDamageValue();
        }
        return take(wanted, durability, capacity, part);
    }

    private Outcome fail(EntityPlayerMPFake player, String message) {
        reason = message;
        outcome = Outcome.FAILED;
        release(player);
        return outcome;
    }

    private void release(EntityPlayerMPFake player) {
        if (gather != null) {
            gather.stop(player);
            gather = null;
        }
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail(player, "cancelled");
    }

    @Override public String detail() {
        String suffix = reason != null ? reason : gather != null ? gather.detail() : remaining() == 0 ? "done" : "scan";
        return "quarry " + pickups.cuts() + "/" + count + " " + suffix;
    }
}
