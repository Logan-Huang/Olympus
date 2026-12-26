package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Phase 79. After a restart, the only known home is an unfinished build. */
final class SiteHaulProbe {
    private final SiteFloorProbe floor = "siteFloor".equals(System.getProperty("olympus.test.shaftReturn"))
            ? new SiteFloorProbe() : null;
    private final BlockPos start = new BlockPos(24, 51, 69);
    private final BlockPos destination = start.north(46).above(20);
    private Skill work;
    private boolean invited;
    private int ticks;

    boolean enabled() { return floor != null || "siteHaul".equals(System.getProperty("olympus.test.shaftReturn")); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Ares");
        }
        // Count from the moment he is there. A slow login must not skip the ground laid at tick 20.
        if (!(server.getPlayerList().getPlayerByName("AI.Ares") instanceof EntityPlayerMPFake p)) return false;
        ticks++;
        if (floor != null) return floor.tick(server, p, command, ticks);
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        var inv = p.getInventory();
        if (ticks == 20) {
            server.tickRateManager().setTickRate(90);
            for (int x = -5; x <= 5; x++) for (int z = -51; z <= 4; z++) for (int y = -1; y <= 36; y++) {
                var cell = start.offset(x,y,z);
                level.setBlock(cell, (y < 20 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
            for (int i = 0; i <= 2; i++) for (int dy = 0; dy <= 2; dy++)
                level.setBlock(start.north(i).above(i+dy), Blocks.AIR.defaultBlockState(), 2);
            // A branch surfacing in a soil pocket ends on dirt below
            // stone. The inventory has no slot for another stone drop.
            level.setBlock(start.north(2).above(), Blocks.DIRT.defaultBlockState(), 2);
            tasks.claims().reserveYard(new AABB(destination).inflate(2,0,2));
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            inv.setItem(1, new ItemStack(Items.DIAMOND,15));
            inv.setItem(2, new ItemStack(Items.DIRT,29));
            for (int slot = 3; slot < 36; slot++)
                inv.setItem(slot, new ItemStack(slot < 10 ? Items.COBBLED_DEEPSLATE : Items.COBBLESTONE,64));
        }
        if (ticks < 60) return false;
        if (work == null) {
            if (LoadedReturn.forSite(tasks,p,null,6) != null || LoadedReturn.forSite(tasks,p,start,6) != null
                    || LoadedReturn.forSite(tasks,p,start.north(193),6) != null)
                throw new AssertionError("Expected a nearby known destination outside arrival radius");
            work = LoadedReturn.forSite(tasks,p,tasks.claims().meetingPoint(),6);
            if (work == null) throw new AssertionError("Missing route to first work site");
        }
        var result = Solo.tick(work, p);
        if (ticks % 200 == 0) Olympus.LOG.info("SITE_HAUL tick={} at={} {}", ticks,p.position(),work.detail());
        if (result == Skill.Outcome.RUNNING && ticks < 3000) return false;
        work.stop(p);
        int cuts = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE);
        if (result != Skill.Outcome.SUCCESS || p.position().distanceToSqr(Vec3.atBottomCenterOf(destination)) > 36
                || !p.onGround() || p.getHealth() < 20 || cuts < 18 || inv.countItem(Items.DIAMOND) != 15
                || inv.countItem(Items.COBBLED_DEEPSLATE) != 448 || LoadedReturn.forSite(tasks,p,destination,6) != null)
            throw new AssertionError("Failed haul " + p.position() + " " + work.detail() + " cuts=" + cuts);
        Olympus.LOG.info("SITE_HAUL tick={} at={} cuts={} delivered=448 diamonds=15",ticks,p.position(),cuts);
        return true;
    }
}
