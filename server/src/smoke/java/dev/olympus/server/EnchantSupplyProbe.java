package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable phase 210. Both residents choose their jobs through the armor planner. */
final class EnchantSupplyProbe {
    private final Agent host = new Agent("Atlas", "Atlas"), guest = new Agent("Hermes", "Hermes");
    private final ArmorSupply supply = new ArmorSupply();
    private final MineTrail trail = new MineTrail();
    private int stage, ticks;
    private Skill job;
    private BlockPos table;
    private int lapis;
    private String goal;
    private boolean salvaging;

    boolean tick(MinecraftServer server, Consumer<String> command, EntityPlayerMPFake p, Tasks tasks, BlockPos start) {
        var level = server.overworld();
        if (++ticks == 1) {
            command.accept("mode Atlas manual");
            command.accept("spawn Hermes");
            server.tickRateManager().setTickRate(120);
            suit(p);
            var inv = p.getInventory();
            inv.add(new ItemStack(Items.CHEST));
            inv.add(new ItemStack(Items.CRAFTING_TABLE));
            inv.add(new ItemStack(Items.OBSIDIAN, 2));
            inv.add(new ItemStack(Items.DIAMOND, 2));
            inv.add(new ItemStack(Items.LEATHER));
            inv.add(new ItemStack(Items.SUGAR_CANE, 2));
            var cane = start.north(2);
            level.setBlockAndUpdate(cane.below().north(), Blocks.WATER.defaultBlockState());
            level.setBlockAndUpdate(cane, Blocks.SUGAR_CANE.defaultBlockState());
            level.setBlockAndUpdate(cane.above(), Blocks.SUGAR_CANE.defaultBlockState());
            level.setBlockAndUpdate(start.north().west(2), Blocks.LAPIS_ORE.defaultBlockState());
            // A placed block beside the work area is never a supply.
            level.setBlockAndUpdate(start.south(2).east(), Blocks.OBSIDIAN.defaultBlockState());
            return false;
        }
        var other = (EntityPlayerMPFake) server.getPlayerList().getPlayer(guest.id());
        if (other == null) return false;
        if (stage == 0) {
            command.accept("mode Hermes manual");
            other.snapTo(Vec3.atBottomCenterOf(start.east(4)), 90, 0);
            other.connection.resetPosition();
            suit(other);
            level.addFreshEntity(new ItemEntity(level, other.getX(), other.getY() + 0.1, other.getZ() - 2.5,
                    new ItemStack(Items.OBSIDIAN, 2), 0, 0, 0));
            other.getInventory().add(new ItemStack(Items.LAPIS_BLOCK));
            stage++;
        }
        var active = stage <= 2 || stage == 5 || stage == 6 ? p : other;
        if (!active.isAlive() || ticks > 3200)
            throw new AssertionError("Stalled stage " + stage + " at " + active.position() + " " + goal
                    + " stock=" + MenuActions.inventory(active));
        if (job == null) {
            if (!active.onGround()) return false;
            if (stage == 1) job = tasks.place("chest", start.east(2));
            else if (stage == 3 && other.getInventory().countItem(Items.OBSIDIAN) == 0) {
                job = tasks.claims().salvage.plan(other, tasks.claims(), false);
                if (job == null) return false;
                salvaging = true;
            }
            else if (stage == 4) job = new Walk(start.east(18), 0.7);
            else if (stage == 6) job = new Walk(start.south(5), 0.7);
            else {
                var plan = supply.plan(active == p ? host : guest, active, tasks, trail, 0, 0, false);
                if (plan == null) return false;
                goal = plan.goal().objective();
                job = plan.action();
                Olympus.LOG.info("ENCHANT_DECISION actor={} step={} at={} goal={}", active.getScoreboardName(), ticks,
                        active.blockPosition().toShortString(), goal);
            }
            if (job == null) throw new AssertionError("Unable to start stage " + stage);
        }
        if (stage == 5) lapis = Math.max(lapis, p.getInventory().countItem(Items.LAPIS_LAZULI));
        var result = job.tick(active);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(active);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError("Stage " + stage + " " + goal + " " + job.detail());
        job = null;
        if (salvaging) {
            salvaging = false;
            if (other.getInventory().countItem(Items.OBSIDIAN) != 2) throw new AssertionError("No obsidian pickup");
            return false;
        }
        if (stage <= 4 || stage == 6) {
            if ((stage == 2 || stage == 3) && tasks.storage().entries().getFirst().credited().getOrDefault("obsidian", 0) != (stage - 1) * 2)
                throw new AssertionError("Missing obsidian credit");
            stage++;
            return false;
        }
        if (!active.getItemBySlot(EquipmentSlot.CHEST).isEnchanted()) return false;
        var inv = active.getInventory();
        if (!active.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || active.experienceLevel >= 20 || active.containerMenu != active.inventoryMenu
                || !MenuActions.canUseMenu(active) || inv.countItem(Items.DIAMOND_PICKAXE) != 1)
            throw new AssertionError("Armor, experience or equipment mismatch");
        if (stage == 5) {
            table = Stations.remembered(p, Blocks.ENCHANTING_TABLE).pos();
            var stats = p.getStats();
            if (stats.getValue(Stats.BLOCK_MINED, Blocks.LAPIS_ORE) != 1
                    || stats.getValue(Stats.BLOCK_MINED, Blocks.SUGAR_CANE) != 1
                    || !level.getBlockState(start.north(2)).is(Blocks.SUGAR_CANE)
                    || stats.getValue(Stats.ITEM_CRAFTED, Items.BOOK) != 1
                    || stats.getValue(Stats.ITEM_CRAFTED, Items.ENCHANTING_TABLE) != 1
                    || inv.countItem(Items.DIAMOND) != 0 || inv.countItem(Items.LEATHER) != 0
                    || inv.countItem(Items.SUGAR_CANE) != 0 || inv.countItem(Items.OBSIDIAN) != 0
                    || inv.countItem(Items.CRAFTING_TABLE) != 1 || inv.countItem(Items.LAPIS_LAZULI) >= lapis
                    || tasks.storage().entries().getFirst().credited().containsKey("obsidian"))
                throw new AssertionError("Missing real craft, harvest or shared withdrawal");
            stage++;
            return false;
        }
        if (!level.getBlockState(start.south(2).east()).is(Blocks.OBSIDIAN)
                || !table.equals(Stations.remembered(other, Blocks.ENCHANTING_TABLE).pos())
                || inv.countItem(Items.LAPIS_BLOCK) != 0 || inv.countItem(Items.LAPIS_LAZULI) >= 9)
            throw new AssertionError("No shared table or lapis payment");
        Olympus.LOG.info("SHARED_ENCHANT ticks={} table={} levels={}/{} minedLapis={} guestLapis={} armor=2 books=1 cane=1 obsidian=4",
                ticks, table.toShortString(), p.experienceLevel, other.experienceLevel, lapis, inv.countItem(Items.LAPIS_LAZULI));
        return true;
    }

    private static void suit(EntityPlayerMPFake p) {
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        p.getInventory().add(new ItemStack(Items.DIAMOND_PICKAXE));
        p.setExperienceLevels(20);
    }
}
