package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Restore the surveyed cut list from the first run-six terrace. Disposable seed only. */
final class LayeredGradeProbe {
    private final List<Grade.Change> cuts = new ArrayList<>();
    private Grade grade;
    private boolean joined, retried;
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var world = server.overworld();
        if (!joined) {
            joined = true;
            world.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            world.setRespawnData(LevelData.RespawnData.of(world.dimension(), new BlockPos(-4, 94, 18), 0, 0));
            command.accept("spawn Atlas");
            return false;
        }
        var p = (EntityPlayerMPFake)server.getPlayerList().getPlayerByName("AI.Atlas");
        if (p == null || grade == null && !p.onGround()) return false;
        if (grade == null) {
            command.accept("mode Atlas manual");
            for (int z = 17; z <= 23; ++z) for (int x = -6; x <= -1; ++x) {
                if (x <= -4) add(x, 93, z);
                if (x <= -2 || z >= 22) add(x, 92, z);
            }
            add(3, 92, 17);
            if (cuts.size() != 59) throw new AssertionError("Wrong survey");
            for (var cut : cuts)
                if (!Excavate.soil(world.getBlockState(cut.feet()))) throw new AssertionError("Expected soil " + cut);
            grade = new Grade(StockProbe.tasks(), cuts);
        }
        ++ticks;
        if (!retried && grade.graded() >= 45) {
            grade.stop(p);
            retried = true;
            grade = new Grade(StockProbe.tasks(), cuts);
        }
        var result = Solo.tick(grade, p);
        if (result == Skill.Outcome.RUNNING && ticks < 6000) return false;
        grade.stop(p);
        if (!retried || result != Skill.Outcome.SUCCESS) throw new AssertionError(grade.detail());
        for (var cut : cuts)
            if (!world.getBlockState(cut.feet()).isAir() || world.getBlockState(cut.feet().atY(91)).isAir())
                throw new AssertionError("Unverified terrace " + cut);
        Olympus.LOG.info("LAYERED_GRADE_PASS cuts=59 interrupted=45 ticks={}", ticks);
        return true;
    }

    private void add(int x, int y, int z) { cuts.add(new Grade.Change(new BlockPos(x, y, z), true)); }
}
