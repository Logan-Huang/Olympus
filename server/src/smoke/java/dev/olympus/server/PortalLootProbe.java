package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import java.util.UUID;

/** Isolated fixtures only. The real scout scheduler must discover, walk to and loot the chest. */
public final class PortalLootProbe {
    private final Agent agent = new Agent("Atlas", "Atlas");
    private UUID id = UUID.randomUUID();
    private BlockPos start, portal, owned;
    private int ticks, resumed;
    private boolean visiting, loaded;

    public boolean tick(MinecraftServer server, ServerPlayer worker) {
        var p = (EntityPlayerMPFake) worker;
        var tasks = StockProbe.tasks();
        var world = server.overworld();
        check(++ticks < 900 && p.isAlive(), "portal search timed out: " + tasks.state(agent));
        if (start == null) {
            server.tickRateManager().setTickRate(80);
            start = p.blockPosition();
            portal = start.south(6);
            owned = start.west(2);
            world.setBlockAndUpdate(owned, Blocks.CHEST.defaultBlockState());
            ((ChestBlockEntity)world.getBlockEntity(owned)).setItem(0, new ItemStack(Items.DIAMOND, 7));
            world.setBlockAndUpdate(portal.east(2), Blocks.CRYING_OBSIDIAN.defaultBlockState());
            world.setBlockAndUpdate(portal, Blocks.CHEST.defaultBlockState());
            var box = (ChestBlockEntity) world.getBlockEntity(portal);
            box.setLootTable(BuiltInLootTables.RUINED_PORTAL);
            box.setLootTableSeed(716);
            wall(server, true);
            tasks.start(agent, p, id, new Skill() {
                @Override public String skillName() { return "forage"; }
                @Override public boolean canResumeAway() { return true; }
                @Override public boolean yieldForRetreat(EntityPlayerMPFake player) { return true; }
                @Override public Outcome tick(EntityPlayerMPFake player) {
                    if (visiting) resumed++;
                    return Outcome.RUNNING;
                }
                @Override public String detail() { return "scouting probe"; }
                @Override public void stop(EntityPlayerMPFake player) {}
            }, outcome -> {});
            return false;
        }
        var chest = (ChestBlockEntity)world.getBlockEntity(portal);
        check(tasks.current(agent, id), "scout was cancelled");
        check(((ChestBlockEntity)world.getBlockEntity(owned)).getItem(0).getCount() == 7, "private chest touched");
        tasks.claims().vision.observe(p);
        tasks.scoutStop(agent, id, p);
        if (ticks <= 60) {
            check(tasks.state(agent).equals("scouting probe") && chest.getLootTable() != null, "looted through wall");
            if (ticks == 60) wall(server, false);
            return false;
        }
        if (tasks.state(agent).contains("ruined portal")) visiting = true;
        if (loaded) {
            if (!visiting || tasks.onSupplyStop(p) || p.getBlockZ() < start.getZ() + 9) return false;
            check(chest.getLootTable() == null && !chest.isEmpty(), "pack limit ignored");
            check(!VillageSupplies.roomForLoot(p) && p.getInventory().getFreeSlot() >= 0,
                    "expected exactly one slot reserved for timber");
            check(p.containerMenu == p.inventoryMenu, "open menu while travelling");
            tasks.cancel(agent, p);
            Olympus.LOG.info("PORTAL_LOOT ticks={} resumed=true private=untouched occlusion=passed reserved=1", ticks);
            return true;
        }
        if (resumed == 0) return false;
        check(chest.getLootTable() == null && chest.isEmpty(), "ruined portal loot left behind");
        check(!p.getInventory().isEmpty() && p.containerMenu == p.inventoryMenu, "missing loot or open menu");
        check(p.blockPosition().distSqr(start) <= 1, "lost original waypoint");
        // A real outbound scout with two free slots can take loot and still collect wood.
        loaded = true;
        visiting = false;
        p.getInventory().clearContent();
        for (int i = 0; i < 34; i++) p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        portal = start.east(4).south(2);
        world.setBlockAndUpdate(portal, Blocks.CHEST.defaultBlockState());
        var second = (ChestBlockEntity) world.getBlockEntity(portal);
        second.setLootTable(BuiltInLootTables.RUINED_PORTAL);
        second.setLootTableSeed(716);
        id = UUID.randomUUID();
        tasks.start(agent, p, id, MaterialTrip.timber(tasks.claims(), p, 4, net.minecraft.core.Direction.SOUTH),
                outcome -> {});
        return false;
    }

    private void wall(MinecraftServer server, boolean closed) {
        for (int x = -1; x <= 1; x++) for (int y = 0; y < 3; y++)
            server.overworld().setBlockAndUpdate(start.offset(x, y, 3),
                    (closed ? Blocks.STONE : Blocks.AIR).defaultBlockState());
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
