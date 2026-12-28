package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A miner has walled themselves in beside water and is asked home. In six of the owner's cases seven people stood like that until the house was done, with full
 * health, a pickaxe and up to 198 stones. All cells lie eight blocks under the grass in natural stone, one after the other in one server:
 * <ul>
 * <li>{@code cell}: eight own stones around the body, and at the height of the head a pool on the east side. As bot25 stood at 208,55,145.</li>
 * <li>{@code roof}: dry feet, an own stone overhead and water on it. One job after the other ends at once.</li>
 * <li>{@code three}: pools on three sides of the feet, rock on the fourth.</li>
 * <li>{@code stair}: no job, and a spring at the head runs out of the own cut into a wide cave. That is no hole, so nobody came to help. As Hestia stood at
 * 185,21,109.</li>
 * <li>{@code lava}: the first cell, and the stone to the south was laid against lava. It stays.</li>
 * <li>{@code last}: that stone is all that is left, everything else is obsidian. It stays all the same.</li>
 * <li>{@code lake}: the first cell under a wide lake. Nobody gets out there, and nobody lets the lake in.</li>
 * <li>{@code tunnel}: no job. Two blocks were cut north into a cave lake, and it runs over the own feet and down the own stair. Own stones overhead, the lake over
 * them, air and a bank over that, dry rock to the east. As bot24 stood at 159,30,127 for 4,710 ticks, with full health and 157 stones.</li>
 * <li>{@code flooded}: the same under a cave that is full of water to its roof. They cut themselves air and find no way on: not solved, so only on request.</li>
 * <li>{@code pocket}: no job. Water two deep in a closed room with two blocks of air over it and no bank anywhere. The body swims, breathes and gets no farther.</li>
 * </ul>
 */
public final class WetCellProbe implements SiteLab {
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "cell,roof,three,stair,lava,last,lake,tunnel,pocket").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 1600), GOAL = 400, DEEP = 8, AROUND = 16, LAKE = 28;
    private static final Agent WHO = new Agent("Atlas", "Atlas");

    private final List<String> bad = new ArrayList<>();
    private int age = -400, turn, wet, dry, out, up, jobs, health, let, letting, most;

    @Override public int limit() { return 500 + CASES.size() * (BUDGET + 500); }

    private String kind() { return CASES.get(turn); }
    /** Held by the water with the way down open, and without a job. */
    private boolean wades() { return List.of("stair", "tunnel", "flooded").contains(kind()); }
    private BlockPos cell() { return new BlockPos(200 + 96 * turn, SiteStage.FLOOR - 1 - DEEP, 200); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        age++;
        if (age == -399 && turn == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            command.accept("spawn " + WHO.alias());
        }
        if (age == -300 && !SiteStage.here(server, List.of(WHO))) age--;
        if (age == -299) command.accept("mode " + WHO.alias() + " manual");
        if (age == -250) rock(level);
        if (age == -150) {
            HoleWatch.clear();
            var p = SiteStage.player(server, WHO);
            SiteStage.kit(p, Map.of("cobblestone", 190, "iron_pickaxe", 1, "stone_shovel", 1, "bread", 24));
            cell(level);
            SiteStage.put(p, cell());
            out = up = -1;
            wet = dry = jobs = 0;
            let = letting = most = 0;
            health = 20;
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            age = 0;
        }
        if (age < 1) return false;
        var p = SiteStage.player(server, WHO);
        var tasks = StockProbe.tasks();
        // Whoever is held by the water gets no new job, only the one it came with goes on.
        // bot24 had none when the lake came, and with one the hands are free for the next dam at once.
        boolean asked = List.of("tunnel", "flooded").contains(kind()) ? wet > 0 && dry >= 20 : jobs == 0 && !wades() && !kind().equals("pocket") || !p.isInWater();
        if (tasks.job(WHO) == null && age % 20 == 1 && up < 0 && asked) {
            jobs++;
            tasks.start(WHO, p, UUID.randomUUID(), new LoadedReturn(tasks, cell().offset(24, DEEP + 1, 0)), done -> {});
        }
        if (p.isInWater()) wet++;
        dry = p.isInWater() || !p.onGround() ? 0 : dry + 1;
        health = Math.min(health, (int) p.getHealth());
        int rise = p.getBlockY() - cell().getY();
        // Two higher, or a second on dry ground where the way down is open.
        if (out < 0 && (wades() ? wet > 0 && dry >= 20 : dry > 0 && rise >= 2)) out = age;
        if (up < 0 && rise >= DEEP) up = age;
        if (kind().equals("lake")) {
            // 98 cells a tick. How much of the lake was in at once, and for how long at a time.
            int in = leaked(level);
            letting = in == 0 ? 0 : letting + 1;
            let = Math.max(let, letting);
            most = Math.max(most, in);
        }
        if (TRACE && age % 5 == 0 && age <= 600) Olympus.LOG.info("LAB_TRACE case={} t={} at={} ground={} under={} air={} does={}", kind(), age, String.format(java.util.Locale.ROOT,
                "%.2f,%.2f,%.2f", p.getX() - cell().getX(), p.getY() - cell().getY(), p.getZ() - cell().getZ()), p.onGround(), p.isUnderWater(), p.getAirSupply(), tasks.report(WHO));
        if (age % 100 == 0) Olympus.LOG.info("LAB_WET case={} age={} at={} wet={} hp={} job={}", kind(), age, p.blockPosition().subtract(cell()).toShortString(), wet,
                (int) p.getHealth(), tasks.job(WHO) == null ? "idle" : tasks.job(WHO).detail());
        boolean lake = kind().equals("lake"), shut = lake || kind().equals("last");
        if (p.isAlive() && age < BUDGET && (up < 0 || age < up + 20)) return false;
        int leaked = lake ? leaked(level) : 0;
        boolean kept = !List.of("lava", "last").contains(kind()) || level.getBlockState(cell().offset(0, 1, 1)).is(Blocks.COBBLESTONE);
        Olympus.LOG.info("LAB_RESULT wet-cell turn={} case={} out={} up={} ticks={} wet={} jobs={} hp={} at={} leaked={} most={} longest={} lava={}", turn, kind(), out, up, age, wet, jobs, health,
                p.blockPosition().subtract(cell()).toShortString(), leaked, most, let, kept ? "shut" : "open");
        if (!p.isAlive() || health < 12 || leaked > 0 || !kept || !shut && (out < 0 || out > GOAL)) bad.add(kind());
        tasks.cancel(WHO, p);
        if (++turn < CASES.size()) {
            age = -298;
            return false;
        }
        if (!REPORT) SiteStage.check(bad.isEmpty(), "Still shut in, or let the water in: " + bad);
        return true;
    }

    /** Cells between the lake and the miner that have become wet. */
    private int leaked(ServerLevel level) {
        int count = 0;
        for (var at : BlockPos.betweenClosed(cell().offset(-3, 3, -3), cell().offset(3, DEEP - 4, 3))) if (!level.getFluidState(at).isEmpty()) count++;
        return count;
    }

    private void rock(ServerLevel level) {
        int wide = kind().equals("lake") ? LAKE : AROUND;
        for (int x = -wide - 16; x <= wide + 16; x += 8) for (int z = -wide - 16; z <= wide + 16; z += 8) level.getChunkAt(cell().offset(x, 0, z));
        for (int x = -wide; x <= wide; x++) for (int z = -wide; z <= wide; z++) for (int y = -3; y < DEEP; y++) {
            boolean water = kind().equals("lake") && y >= DEEP - 3;
            set(level, x, y, z, water ? Blocks.WATER.defaultBlockState() : Blocks.STONE.defaultBlockState());
        }
        if (kind().equals("lake")) for (int x = -LAKE; x <= LAKE; x++) for (int z = -LAKE; z <= LAKE; z++) set(level, x, DEEP, z, Blocks.AIR.defaultBlockState());
    }

    private void cell(ServerLevel level) {
        set(level, 0, 0, 0, Blocks.AIR.defaultBlockState());
        set(level, 0, 1, 0, Blocks.AIR.defaultBlockState());
        switch (kind()) {
            case "cell", "lake", "lava" -> {
                for (var side : Direction.Plane.HORIZONTAL) for (int y = 0; y <= 1; y++)
                    if (y == 0 || side != Direction.EAST) stone(level, side.getStepX(), y, side.getStepZ(), y == 0 || side != Direction.SOUTH || !kind().equals("lava"));
                stone(level, 0, 2, 0, true);
                if (kind().equals("lava")) set(level, 0, 1, 2, Blocks.LAVA.defaultBlockState());
                for (int x = 1; x <= 2; x++) set(level, x, 1, 0, Blocks.WATER.defaultBlockState());
                level.scheduleTick(cell().offset(1, 1, 0), Fluids.WATER, 1);
            }
            case "last" -> {
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -2; y <= 4; y++)
                    if (x != 0 || z != 0 || y < 0 || y > 1) set(level, x, y, z, Blocks.OBSIDIAN.defaultBlockState());
                stone(level, 0, 1, 1, false);
                set(level, 0, 1, 2, Blocks.LAVA.defaultBlockState());
            }
            case "roof" -> {
                stone(level, 0, 2, 0, true);
                set(level, 0, 3, 0, Blocks.WATER.defaultBlockState());
            }
            case "stair" -> {
                set(level, 1, 1, 0, Blocks.WATER.defaultBlockState());
                level.scheduleTick(cell().offset(1, 1, 0), Fluids.WATER, 1);
                for (int x = -14; x <= -1; x++) for (int z = -1; z <= 1; z++) for (int y = -1; y <= 1; y++) set(level, x, y, z, Blocks.AIR.defaultBlockState());
            }
            case "tunnel", "flooded" -> {
                for (int x = -7; x <= 1; x++) for (int z = -9; z <= 2; z++) for (int y = 3; y <= 5; y++) set(level, x, y, z, Blocks.WATER.defaultBlockState());
                if (kind().equals("tunnel")) for (int x = -7; x <= 5; x++) for (int z = -9; z <= 2; z++) for (int y = 5; y <= 7; y++) set(level, x, y, z, Blocks.AIR.defaultBlockState());
                for (int z = -2; z <= 0; z++) {
                    for (int y = 0; y <= 1; y++) set(level, 0, y, z, Blocks.AIR.defaultBlockState());
                    stone(level, 0, 2, z, true);
                }
                for (int down = 1; down <= 2; down++) for (int y = 0; y <= 2; y++) set(level, 0, y - down, down, Blocks.AIR.defaultBlockState());
                for (int z = 3; z <= 10; z++) for (int y = -2; y <= -1; y++) set(level, 0, y, z, Blocks.AIR.defaultBlockState());
                for (int y = 0; y <= 1; y++) {
                    set(level, 0, y, -3, Blocks.WATER.defaultBlockState());
                    level.scheduleTick(cell().offset(0, y, -3), Fluids.WATER, 1);
                }
            }
            case "pocket" -> {
                for (int x = -1; x <= 1; x++) for (int y = -1; y <= 2; y++) set(level, x, y, 0, y <= 0 ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState());
            }
            case "three" -> {
                for (var side : List.of(Direction.EAST, Direction.NORTH, Direction.SOUTH)) pool(level, side);
            }
            default -> throw new AssertionError("No such case: " + kind());
        }
    }

    /** Two by two blocks of still water at the height of the feet. Between three of them the cell is still water itself. */
    private void pool(ServerLevel level, Direction side) {
        for (int far = 1; far <= 2; far++) for (int along = 0; along <= 1; along++)
            set(level, side.getStepX() * far + side.getStepZ() * along, 0, side.getStepZ() * far + side.getStepX() * along, Blocks.WATER.defaultBlockState());
        level.scheduleTick(cell().relative(side), Fluids.WATER, 1);
    }

    /** One of the miner's own, as the crew remembers it: against water, or against lava. */
    private void stone(ServerLevel level, int x, int y, int z, boolean water) {
        set(level, x, y, z, Blocks.COBBLESTONE.defaultBlockState());
        StockProbe.tasks().claims().dams.laid(cell().offset(x, y, z), water, level.getServer().getTickCount());
    }

    private void set(ServerLevel level, int x, int y, int z, BlockState state) { level.setBlock(cell().offset(x, y, z), state, 2 | 16); }
}
