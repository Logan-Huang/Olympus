package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A single visible ledge at arm's reach. Never start a tunnel, remove a floor or assume a drop. */
final class ExposedOre implements Skill {
    private final Claims claims;
    private final BlockPos pos;
    private final Excavate cut;
    private final Item product;
    private final int before;
    private final Navigator navigator = new Navigator();
    private int waiting;
    private String detail;

    private ExposedOre(Claims claims, BlockPos pos, BlockState state, Item product, int before) {
        this.claims = claims;
        this.pos = pos;
        this.product = product;
        this.before = before;
        cut = new Excavate(claims, pos, state, Vec3.atCenterOf(pos));
        detail = cut.detail();
    }

    static Item product(BlockState state) {
        if (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)) return Items.RAW_IRON;
        if (state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE)) return Items.RAW_COPPER;
        if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) return Items.COAL;
        if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) return Items.DIAMOND;
        if (state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE)) return Items.REDSTONE;
        if (state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE)) return Items.RAW_GOLD;
        if (state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)) return Items.LAPIS_LAZULI;
        throw new IllegalArgumentException("Unsupported exposed ore");
    }

    /** Preserve room for the maximum ordinary drop. An enchanted tool may
     * change both item and quantity, so it still needs an open slot. */
    static boolean canStack(EntityPlayerMPFake p, BlockState state) {
        int slot = Excavate.pick(p, state);
        if (slot < 0 || p.getInventory().getItem(slot).isEnchanted()) return false;
        var item = product(state);
        int amount = item == Items.LAPIS_LAZULI ? 9 : item == Items.REDSTONE || item == Items.RAW_COPPER ? 5 : 1;
        return MenuActions.hasRoom(p, new net.minecraft.world.item.ItemStack(item, amount));
    }

    static ExposedOre find(EntityPlayerMPFake p, Claims claims) {
        var offsets = new QuarryScan();
        for (int i = 0; i < 24; i++) {
            var d = offsets.next();
            var pos = p.blockPosition().offset(d.x(), 0, d.z());
            var ledge = at(p, claims, pos);
            if (ledge != null) return ledge;
        }
        return null;
    }

    static ExposedOre at(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        if (!p.isWithinBlockInteractionRange(pos, 0) || pos.getY() < p.getBlockY()
                || pos.getY() > p.getBlockY() + 1 || !Sight.sees(p, pos)) return null;
        var state = p.level().getBlockState(pos);
        if (!Excavate.ore(state)) return null;
        var inv = p.getInventory();
        Item drop = product(state);
        int held = inv.countItem(drop);
        int cap = drop == Items.COAL ? 12 : drop == Items.DIAMOND ? 8
                : drop == Items.RAW_IRON ? 27 - inv.countItem(Items.IRON_INGOT)
                : drop == Items.RAW_COPPER ? 24 - inv.countItem(Items.COPPER_INGOT) : 64;
        int tool = Excavate.pick(p, state);
        if (held >= cap || tool < 0 || !clear(p, claims, pos)) return null;
        var pick = inv.getItem(tool);
        if (pick.getMaxDamage() - pick.getDamageValue() < 6
                || pick.getEnchantments().keySet().stream().anyMatch(e -> e.is(Enchantments.SILK_TOUCH))) return null;
        return new ExposedOre(claims, pos, state, drop, held);
    }

    private static boolean clear(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        var top = pos.above();
        if (claims.inYard(pos) || claims.building(pos) || claims.building(top)
                || !Protection.permits(p, pos) || !Protection.permits(p, top)) return false;
        var ray = Sight.ray(p, Vec3.atCenterOf(top));
        return ray != null && ray.getType() == HitResult.Type.MISS && p.level().getBlockState(top).isAir()
                && !Place.occupied(p, top);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!Farm.ready(p)) return fail("unsafe ledge");
        if (waiting == 0) {
            if (!clear(p, claims, pos)) return fail("ledge changed");
            var result = cut.tick(p);
            if (result == Outcome.FAILED) return fail(cut.detail());
            if (result == Outcome.RUNNING) return result;
            waiting = 1;
            detail = "collecting the exposed ore";
            return Outcome.RUNNING;
        }
        if (p.getInventory().countItem(product) > before) {
            detail = "collected " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(product).getPath();
            return Outcome.SUCCESS;
        }
        if (++waiting > 100 || claims.inYard(pos)) return fail("missing ore pickup");
        var drops = new java.util.ArrayList<ItemEntity>();
        p.level().getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(ItemEntity.class),
                new AABB(pos).inflate(1.5), ItemEntity::isAlive, drops, 16);
        for (var item : drops) {
            if (!item.getItem().is(product) || !Salvage.unclaimed(item) || item.isInvisibleTo(p)
                    || !NavigationTerrain.loaded(p.level(), pos, item.blockPosition()) || !p.hasLineOfSight(item)
                    || !Protection.permits(p, item.blockPosition())) continue;
            if (item.hasPickUpDelay() || p.getBoundingBox().inflate(1, .5, 1).intersects(item.getBoundingBox())) {
                navigator.stop(p);
                return Outcome.RUNNING;
            }
            var where = item.blockPosition();
            var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(where.getX(), where.getZ()));
            if (!floor.usable() || Math.abs(floor.y() - p.getY()) > .2) return fail("unsafe pickup");
            var result = navigator.tick(p, item.position(), .55);
            return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED
                    ? Outcome.RUNNING : fail("unreachable pickup");
        }
        return waiting < 20 ? Outcome.RUNNING : fail("no visible pickup");
    }

    private Outcome fail(String message) { detail = message; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        navigator.stop(p);
        cut.stop(p);
    }
}
