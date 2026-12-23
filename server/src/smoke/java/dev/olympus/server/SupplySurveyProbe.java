package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

/** A scout must see two clues, walk around a frame and only then discover its chest. */
public final class SupplySurveyProbe {
    private BlockPos origin, wall, chest;
    private int ticks;
    private Skill survey;
    private boolean sawChest, exposed;

    public boolean tick(MinecraftServer server, ServerPlayer worker) {
        var p = (EntityPlayerMPFake)worker;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        var finds = tasks.claims().vision.villages;
        check(++ticks <= 1800 && p.isAlive(), "timeout at " + p.position());
        if (origin == null) {
            server.tickRateManager().setTickRate(80);
            origin = p.blockPosition();
            wall = origin.south(38);
            chest = wall.south(2);
            for (int x = -2; x <= 2; x++) for (int y = 0; y < 4; y++)
                level.setBlockAndUpdate(wall.offset(x, y, 0), Blocks.OBSIDIAN.defaultBlockState());
            level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            var box = (ChestBlockEntity) level.getBlockEntity(chest);
            box.setLootTable(BuiltInLootTables.RUINED_PORTAL);
            box.setLootTableSeed(716);
            return false;
        }
        var box = (ChestBlockEntity)level.getBlockEntity(chest);
        if (survey == null) {
            check(!Sight.sees(p, chest) && box.getLootTable() != null, "hidden chest visible at spawn");
            if (ticks == 61) {
                for (int x = -2; x <= 2; x++)
                    level.setBlockAndUpdate(wall.offset(x, 1, 0), Blocks.NETHERRACK.defaultBlockState());
            }
            // The production sight sampler runs in AgentManager, even in manual mode.
            survey = finds.plan(p, tasks, false);
            if (ticks <= 61) check(survey == null, "followed an ordinary obsidian wall");
            if (survey == null) return false;
            check(survey instanceof SupplySurvey && finds.plan(p, tasks, false) == null, "duplicate investigation");
            Olympus.LOG.info("DISCOVERY investigating tick={} range=38", ticks);
        }
        if (Sight.sees(p, chest)) sawChest = true;
        if (!sawChest) check(box.getLootTable() != null, "opened chest through a wall");
        var result = survey.tick(p);
        if (ticks % 100 == 0) Olympus.LOG.info("DISCOVERY tick={} at={} work={}", ticks, p.position(), survey.detail());
        if (result == Skill.Outcome.RUNNING) return false;
        survey.stop(p);
        check(result == Skill.Outcome.SUCCESS && sawChest && box.getLootTable() == null && box.isEmpty()
                && !p.getInventory().isEmpty() && p.containerMenu == p.inventoryMenu, "failed visit at " + p.position());
        check(p.blockPosition().distSqr(origin) >= 32 * 32, "did not approach");
        if (!exposed) {
            check(finds.investigate(p, tasks, 72) == null, "repeat investigation");
            Olympus.LOG.info("DISCOVERY behind frame ticks={}", ticks);
            // A visibly reported chest beyond the old 32-block radius needs no other clues.
            exposed = true;
            origin = p.blockPosition();
            chest = origin.getX() >= wall.getX() ? origin.east(40) : origin.west(40);
            level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            var second = (ChestBlockEntity)level.getBlockEntity(chest);
            second.setLootTable(BuiltInLootTables.RUINED_PORTAL);
            second.setLootTableSeed(851);
            check(Sight.sees(p, chest), "second chest obstructed");
            finds.seen(p, chest, level.getBlockState(chest), server.getTickCount());
            survey = finds.plan(p, tasks, false);
            check(survey instanceof VillageSupplies, "ignored distant supply report");
            return false;
        }
        Olympus.LOG.info("DISCOVERY_PASS ticks={} hidden=true range=38 exposed=40 loot=true", ticks);
        return true;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Structure discovery " + detail);
    }
}
