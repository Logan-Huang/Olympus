package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;

/** Disposable village supplies and a live, retaliating golem. Only the isolated setup supplies items. */
public final class VillageProbe {
    private int ticks, phase;
    private BlockPos start, bale, box, owned, pillar;
    private Skill work;
    private IronGolem golem;
    private float health;
    private int initialIron;
    private boolean high;

    public boolean tick(MinecraftServer server, ServerPlayer worker, java.util.function.Consumer<String> command) {
        var p = (EntityPlayerMPFake) worker;
        var tasks = StockProbe.tasks();
        var vision = tasks.claims().vision;
        var level = server.overworld();
        var bag = p.getInventory();
        check(++ticks < 2400 && p.isAlive(), "timed out in phase " + phase);
        if (start == null) {
            server.tickRateManager().setTickRate(80);
            start = p.blockPosition();
            bale = start.east(3);
            owned = start.north(2);
            box = start.south(3);
            level.setBlockAndUpdate(owned, Blocks.CHEST.defaultBlockState());
            ((ChestBlockEntity)level.getBlockEntity(owned)).setItem(0, new ItemStack(Items.DIAMOND, 7));
            level.setBlockAndUpdate(bale, Blocks.HAY_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(start.west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            return false;
        }
        if (work == null) {
            vision.observe(p);
            work = vision.villages.plan(p, tasks, true);
            if (phase == 0) {
                check(work == null, "took a private chest or unrelated hay");
                if (ticks < 45) return false;
                level.setBlockAndUpdate(start.south(2).west(2), Blocks.BELL.defaultBlockState());
                phase++;
                return false;
            }
            if (work == null) return false;
            Olympus.LOG.info("VILLAGE phase={} work={}", phase, work.detail());
        }
        if (ticks % 100 == 0) Olympus.LOG.info("VILLAGE tick={} phase={} work={} at={} golem={}", ticks, phase,
                work.detail(), p.position(), golem == null ? "-" : golem.position() + " hp=" + golem.getHealth());
        if (phase == 3) {
            if (p.onGround() && p.getY() == start.getY() + 3) {
                high = true;
                pillar = p.blockPosition().below(3);
            }
            if (golem.getHealth() < health) {
                check(high && p.getY() == start.getY() + 3 && p.getMainHandItem().is(Items.STONE_AXE), "unsafe hit");
                check(health - golem.getHealth() >= 8 || !golem.isAlive(), "uncharged axe");
                health = golem.getHealth();
            }
        }
        var outcome = work.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        work.stop(p);
        check(outcome == Skill.Outcome.SUCCESS, "phase " + phase + " failed " + work.detail() + " at " + p.position());
        work = null;
        if (phase == 1) {
            check(level.getBlockState(bale).isAir() && bag.countItem(Items.BREAD) == 3, "missing bread");
            level.setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
            var chest = (ChestBlockEntity)level.getBlockEntity(box);
            chest.setLootTable(BuiltInLootTables.VILLAGE_TOOLSMITH);
            chest.setLootTableSeed(817);
        } else if (phase == 2) {
            var chest = (ChestBlockEntity)level.getBlockEntity(box);
            check(chest.getLootTable() == null && chest.isEmpty(), "village loot left behind");
            check(p.containerMenu == p.inventoryMenu, "open menu");
            check(((ChestBlockEntity)level.getBlockEntity(owned)).getItem(0).getCount() == 7, "private chest changed");
            bag.clearContent();
            bag.add(new ItemStack(Items.STONE_AXE));
            golem = EntityTypes.IRON_GOLEM.create(level, EntitySpawnReason.EVENT);
            golem.snapTo(Vec3.atBottomCenterOf(p.blockPosition().north(4).east(3)), 0, 0);
            check(level.addFreshEntity(golem), "golem spawn");
            check(VillageIron.plan(p, tasks.claims()) == null, "attempted without blocks");
            bag.add(new ItemStack(Items.DIRT, 3));
            golem.setPlayerCreated(true);
            check(VillageIron.plan(p, tasks.claims()) == null, "player-made golem was eligible");
            golem.setPlayerCreated(false);
            golem.setCustomName(net.minecraft.network.chat.Component.literal("Guard"));
            check(VillageIron.plan(p, tasks.claims()) == null, "named golem was eligible");
            golem.setCustomName(null);
            check(vision.villages.plan(p, tasks, false) == null, "combat disabled");
            var hunt = VillageIron.plan(p, tasks.claims());
            check(hunt != null && VillageIron.plan(p, tasks.claims()) == null, "exclusive golem claim");
            var atlas = new Agent("Atlas", "Atlas");
            tasks.start(atlas, p, java.util.UUID.randomUUID(), hunt, result -> {});
            command.accept("combat Atlas false");
            check(!tasks.busy(atlas), "combat switch did not stop golem hunt");
            command.accept("combat Atlas true");
            health = golem.getHealth();
            initialIron = bag.countItem(Items.IRON_INGOT);
        } else {
            check(!golem.isAlive() && high && p.getHealth() == p.getMaxHealth(), "golem duel");
            check(bag.countItem(Items.IRON_INGOT) > initialIron, "iron not picked up");
            for (int i = 0; i < 3; i++) check(level.getBlockState(pillar.above(i)).isAir(), "pillar left behind");
            Olympus.LOG.info("VILLAGE_PASS ticks={} bread=3 chest=true private=untouched iron={} hp={}",
                    ticks, bag.countItem(Items.IRON_INGOT) - initialIron, p.getHealth());
            return true;
        }
        phase++;
        return false;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
