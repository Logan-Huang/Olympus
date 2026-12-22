package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable reconstruction of a branch whose saved return turn flooded. */
final class FloodedTreadProbe {
    private final String scenario = System.getProperty("olympus.test.shaftReturn", "");
    private final boolean backing = scenario.equals("floodedRetreat");
    private final String name = backing ? "Hephaestus" : "Ares";
    private final BlockPos bend = backing ? new BlockPos(174, -58, 195) : new BlockPos(107, -58, 196);
    private final BlockPos start = backing ? bend.east(2) : bend.west(2);
    private final MineTrail trail = new MineTrail();
    private int ticks, retries;
    private boolean invited, escaping;
    private Skill work;

    boolean enabled() { return backing || scenario.equals("floodedTread"); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + name);
        }
        if (!(server.getPlayerList().getPlayerByName("AI." + name) instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            level.getChunkAt(start);
            for (int i=5; i>=0; i--) trail.record(bend.north(i));
            trail.record(backing ? bend.east() : bend.west());
            trail.record(start);
            for (var tread : trail.witnessedSteps()) {
                level.setBlockAndUpdate(tread.below(), Blocks.DEEPSLATE.defaultBlockState());
                level.setBlockAndUpdate(tread, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(tread.above(), Blocks.AIR.defaultBlockState());
            }
            stream(level, bend);
            if (backing) {
                // Another lava pocket beside the opposite end of the branch.
                level.setBlockAndUpdate(start.east(), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(start.east().above(), Blocks.AIR.defaultBlockState());
                stream(level, start.east().south().above());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.setHealth(20);
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            var inv = p.getInventory();
            inv.setItem(0,new ItemStack(Items.DIAMOND_PICKAXE));
            inv.setItem(1,new ItemStack(Items.IRON_PICKAXE));
            inv.setItem(2,new ItemStack(Items.STONE_PICKAXE));
            inv.setItem(3,new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(4,new ItemStack(Items.OAK_PLANKS,backing ? 24 : 10));
            inv.setItem(5,new ItemStack(Items.STICK,backing ? 1 : 2));
            for (int i=6; i<(backing ? 25 : 31); i++) inv.setItem(i,new ItemStack(Items.COBBLED_DEEPSLATE,64));
        }
        if (ticks < 160) return false;
        if (!p.isAlive() || p.getHealth() < 20 || p.isOnFire() || p.isInLava() || !p.getOffhandItem().is(Items.SHIELD))
            throw new AssertionError("Unsafe flooded tread " + p.position());
        if (ticks > 1800) throw new AssertionError("Stalled " + p.position() + " " + work.detail());
        if (work == null) {
            if (!level.getBlockState(bend).is(Blocks.LAVA)
                    || backing && !level.getBlockState(start.east().south().above()).is(Blocks.LAVA))
                throw new AssertionError("Missing flooded turn");
            work = backing ? trail.backtrack(tasks,p) : trail.retrace(tasks,p,false,true).action();
        }
        var outcome = Solo.tick(work, p);
        if (escaping && p.onGround() && p.getBlockY() >= start.getY()+8) {
            work.stop(p);
            Olympus.LOG.info("FLOODED_TREAD tick={} retries={} at={}",ticks,retries,p.position());
            return true;
        }
        if (outcome == Skill.Outcome.RUNNING) return false;
        var why = work.detail();
        work.stop(p);
        Olympus.LOG.info("FLOODED_TREAD tick={} at={} {}",ticks,p.position(),why);
        if (escaping || ++retries>2 || outcome!=Skill.Outcome.FAILED) throw new AssertionError("Blocked " + why);
        work = null;
        if (trail.blockedReturn(retries,why)) {
            var rescue = CaveAscent.rescue(p,tasks,retries,true);
            if (rescue == null) throw new AssertionError("No alternate exit");
            work = rescue.reconnect(trail);
            escaping = true;
        }
        return false;
    }

    private static void stream(net.minecraft.server.level.ServerLevel level, BlockPos tip) {
        for (int i = 1; i <= 3; i++) {
            var at = tip.south(i);
            for (var wall : java.util.List.of(at.below(), at.west(), at.east()))
                level.setBlockAndUpdate(wall, Blocks.DEEPSLATE.defaultBlockState());
        }
        level.setBlockAndUpdate(tip.below(), Blocks.DEEPSLATE.defaultBlockState());
        level.setBlockAndUpdate(tip.south(4), Blocks.DEEPSLATE.defaultBlockState());
        for (int i = 3; i >= 0; i--)
            level.setBlockAndUpdate(tip.south(i), Blocks.LAVA.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, (3-i)*2));
    }
}
