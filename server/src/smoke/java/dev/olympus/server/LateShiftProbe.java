package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A sealed first entrance and a second, interrupted shared stair in a disposable world. */
final class LateShiftProbe {
    private static final BlockPos START = new BlockPos(24, 56, 12);
    private static final BlockPos GAP = START.south(5).east(17).below(18);
    private static final BlockPos JUNCTION = START.south(5).east(40).below(40);
    private final boolean iron = "ironTurn".equals(System.getProperty("olympus.test.mineBay"));
    private final MineRoutes routes = new MineRoutes();
    private final MineTrail trail = new MineTrail();
    private Skill walk;
    private Prospect survey;
    private int branch;
    private int resume;
    private int ticks;
    private boolean ready;

    private void survey(ServerLevel level, EntityPlayerMPFake guide, BlockPos feet, int length) {
        var witness = new MineTrail();
        for (int i = 0; i <= length; i++) {
            // Keep the deep turn outside the smoke world's protected Y −55 plate.
            if (i > 0) feet = (i <= 40 ? feet.east() : i <= 98 ? feet.south() : feet.west()).below();
            level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 2);
            for (int j = 0; j <= 3; j++) level.setBlock(feet.above(j), Blocks.AIR.defaultBlockState(), 2);
            witness.record(feet);
        }
        guide.snapTo(Vec3.atBottomCenterOf(feet), 0, 0);
        guide.connection.resetPosition();
        routes.report(guide, witness);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null) return false;
        if (ticks++ == 0) {
            command.accept("mode Hades manual");
            command.accept("spawn Orion");
            server.tickRateManager().setTickRate(160);
        }
        var guide = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Orion");
        if (guide == null) return false;
        var level = server.overworld();
        if (!ready) {
            command.accept("mode Orion manual");
            survey(level, guide, START, 114);
            survey(level, guide, START.south(5), 114);
            for (int i = 1; i < 5; i++) {
                level.setBlock(START.south(i).below(), Blocks.STONE.defaultBlockState(), 2);
                for (int j = 0; j <= 3; j++) level.setBlock(START.south(i).above(j), Blocks.AIR.defaultBlockState(), 2);
            }
            for (int j = 0; j <= 3; j++) level.setBlock(START.above(j), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(GAP, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(GAP.below(), Blocks.STONE.defaultBlockState(), 2);
            if (iron) for (int i = 1; i <= 5; i++) {
                var at = JUNCTION.east(i);
                level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 2);
                for (int j = 0; j <= 3; j++) level.setBlock(at.above(j), Blocks.AIR.defaultBlockState(), 2);
            }
            guide.snapTo(Vec3.atBottomCenterOf(START.east(6).below(6)), 0, 0);
            guide.connection.resetPosition();
            p.snapTo(Vec3.atBottomCenterOf(START.south(2)), 0, 0);
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(iron ? Items.STONE_PICKAXE : Items.IRON_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE));
            p.setHealth(7.8f);
            p.getFoodData().setFoodLevel(15);
            ready = true;
            return false;
        }
        if (ticks < resume) return false;
        if (survey != null) {
            var status = Solo.tick(survey, p);
            if (status == Skill.Outcome.RUNNING) return false;
            survey.stop(p);
            if (status != Skill.Outcome.FAILED || !survey.detail().contains("deeper stair")
                    || !trail.avoidReturn(JUNCTION, Direction.SOUTH))
                throw new AssertionError("Missed iron turn " + survey.detail());
            survey = null;
            trail.blocked(JUNCTION, Direction.WEST);
            walk = new Walk(JUNCTION.east(++branch), 0.25, true);
            return false;
        }
        if (walk == null) {
            if (!p.onGround()) return false;
            walk = routes.descend(p, StockProbe.tasks().claims(), trail, iron && branch == 0 ? 16 : -58);
            if (walk == null) throw new AssertionError("Missed the surveyed stair");
        }
        var result = Solo.tick(walk, p);
        if (result == Skill.Outcome.RUNNING) return false;
        walk.stop(p);
        if (iron && branch == 0) {
            if (result != Skill.Outcome.SUCCESS || !JUNCTION.equals(p.blockPosition())) throw new AssertionError(walk.detail());
            survey = new Prospect(StockProbe.tasks(), Direction.SOUTH, false, trail, Prospect.Goal.IRON);
            return false;
        }
        if (iron && branch <= 5) {
            if (result != Skill.Outcome.SUCCESS || !JUNCTION.east(branch).equals(p.blockPosition()))
                throw new AssertionError("Missed iron gallery");
            trail.record(p.blockPosition());
            if (++branch <= 5) walk = new Walk(JUNCTION.east(branch), 0.25, true);
            else {
                // Isolate the handoff after an iron-pick upgrade.
                p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                resume = ticks + 250;
                walk = null;
            }
            return false;
        }
        if (iron && (trail.avoidReturn(JUNCTION, Direction.SOUTH) || !trail.avoidReturn(JUNCTION, Direction.WEST)))
            throw new AssertionError("A genuine obstruction should outlive the iron shift");
        if (result != Skill.Outcome.SUCCESS || p.getBlockY() != -58 || trail.length() != 115
                || p.getHealth() < 7.8f || p.getInventory().countItem(Items.COBBLESTONE) != 0
                || !level.getBlockState(GAP).is(Blocks.COBBLESTONE) || !level.getBlockState(START).is(Blocks.STONE)
                || !FieldTools.redundant(p, "iron_pickaxe"))
            throw new AssertionError("Missed the alternate at " + p.blockPosition() + " " + walk.detail());
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(Items.IRON_PICKAXE) && stack.getDamageValue() != 0) throw new AssertionError("Fresh cuts");
        Olympus.LOG.info("LATE_STAIR ticks={} treads={} repaired=1 hp={} cuts=0 ironTrip={}",
                ticks, trail.length(), p.getHealth(), iron);
        return true;
    }
}
