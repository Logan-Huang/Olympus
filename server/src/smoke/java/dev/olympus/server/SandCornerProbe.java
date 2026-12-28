package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Two blocks of sand come down into the open corner of a wall after the crew has looked at the ground. The ground is as at a full store lodge of the 26th at
 * 179,63,222: a yard two blocks wide with a hole of one block beside the corner, and a bank of six behind it that closes both ends as well. At the south end one can let oneself down over a sill of three. There the ground list was empty at tick 1,000, the
 * sand lay in the lowest course by 1,600, and the house stood at 1,237 of 1,240 for good. Everybody with the brick was refused: from such a yard the upper block hides the lower one,
 * and the upper one was on no list. In {@code early} the west wall and the roof are still to be laid as well, in {@code late} nothing but that corner. The sand is put there by the
 * scene in the tick in which the last ground is off the list.
 * {@code cell} is the time from the sand until the brick is in its place, {@code health} the lowest of anybody. {@code -PlabReport=true} only prints the lines.
 */
public final class SandCornerProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int WIDE = 10, DEEP = 9, TOP = 5, CREW = 6, YARD = 2, BANK = 9, SETTLE = 40, BUDGET = 2_000, SOON = 400;
    private static final BlockPos CORNER = new BlockPos(WIDE - 1, 0, 4);
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "early,late,early,late,early,late").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> late = new ArrayList<>(), results = new ArrayList<>();
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, age, turn, sand = -1, cell = -1;
    private float health = 20;
    private boolean toured;

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (turn == CASES.size()) {
            results.forEach(line -> LOG.info("LAB_RESULT sandcorner {}", line));
            SiteStage.check(REPORT || late.isEmpty(), "Corners with sand in them: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        if (!toured) toured = tour();
        var level = server.overworld();
        if (toured && sand < 0 && now > 1 && build.groundwork() == 0) {
            SiteStage.check(level.getBlockState(origin.offset(CORNER)).isAir() && level.getBlockState(origin.offset(CORNER).above()).isAir(), "The corner was laid before the sand came");
            for (int y = 0; y < 2; y++) level.setBlock(origin.offset(CORNER).above(y), SiteStage.state("minecraft:sand"), 3);
            sand = now;
        }
        if (sand >= 0 && cell < 0 && level.getBlockState(origin.offset(CORNER)).is(SiteStage.state("minecraft:stone_bricks").getBlock())) cell = now - sand;
        for (var agent : crew) health = Math.min(health, SiteStage.player(server, agent).getHealth());
        if (now % 200 == 0) LOG.info("LAB_PROGRESS turn={} case={} age={} sand={} cell={} done={}/{} {}", turn, scene(), now, sand, cell, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        results.add("case=" + scene() + " sand=" + sand + " cell=" + (cell < 0 ? "never" : cell) + " built=" + (build.built() ? now : "never " + build.verified() + "/" + build.total()) + " health=" + health);
        LOG.info("LAB_PROGRESS {}", results.getLast());
        if (!build.built() || cell < 0 || cell > SOON || health < 20) late.add(results.getLast());
        if (!build.built()) build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        age = 0;
        sand = cell = -1;
        health = 20;
        toured = false;
        turn++;
        return false;
    }

    private String scene() { return CASES.get(turn); }

    private void stage(Consumer<String> command, MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        origin = new BlockPos(72 * turn, SiteStage.FLOOR, SiteStage.shift);
        var level = server.overworld();
        // The ground is level with the floor of the house. On the east side there are two blocks of yard and then the bank.
        for (int x = -6; x < WIDE + YARD + BANK; x++) for (int z = -6; z < DEEP + 6; z++) {
            boolean house = x >= 0 && x < WIDE && z >= 0 && z < DEEP, bank = x >= WIDE && (x >= WIDE + YARD || z < 0 || z >= DEEP);
            // The sill in the south, and steps up to it from the other side.
            int high = house ? 0 : !bank ? 1 : x >= WIDE + YARD || z < 0 ? 6 : Math.max(1, 4 - (z - DEEP));
            for (int y = 0; y < high; y++) {
                var pos = origin.offset(x, y, z);
                level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                if (x == WIDE && z == CORNER.getZ()) continue;
                level.setBlock(pos, SiteStage.state(y < 4 && bank ? "minecraft:stone" : "minecraft:dirt"), 2);
            }
        }
        house().forEach((at, id) -> { if (stands(at)) level.setBlock(origin.offset(at), SiteStage.state(id), 2); });
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            var pack = new LinkedHashMap<>(Map.of("stone_axe", 1, "stone_pickaxe", 1, "bread", 8, "dirt", 12, "stone_bricks", 5, "glass", 1));
            pack.put("oak_planks", 24);
            if (i == 1 || i == 4) pack.put("stone_shovel", 1);
            SiteStage.kit(p, pack);
            SiteStage.put(p, origin.offset(i < 3 ? -3 : 1 + 3 * (i - 3), 1, i < 3 ? 1 + 3 * i : -3));
        }
    }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("sandcorner", WIDE, TOP + 1, DEEP, house()));
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("sandcorner-" + turn + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    /** Whoever has laid the walls has seen them and the ground round them. */
    private boolean tour() {
        SchematicSight sight = ClickAudit.get(build, "sight");
        if (sight == null) return false;
        for (var at : BlockPos.betweenClosed(origin.offset(-4, -1, -4), origin.offset(WIDE + 3, TOP + 3, DEEP + 3))) sight.learn(at);
        return true;
    }

    private boolean stands(BlockPos at) {
        if (at.getX() == CORNER.getX() && at.getZ() == CORNER.getZ() && at.getY() < TOP) return false;
        return scene().equals("late") || at.getY() < 1 || at.getY() < TOP && at.getX() > 0;
    }

    private Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y <= TOP; y++) for (int x = 0; x < WIDE; x++) for (int z = 0; z < DEEP; z++) {
            boolean edge = x == 0 || x == WIDE - 1 || z == 0 || z == DEEP - 1, door = z == 0 && x == 4 && (y == 1 || y == 2);
            if (y == TOP) blocks.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (y == 0 || edge && !door) blocks.put(new BlockPos(x, y, z), y == 0 || y == TOP - 1 ? "minecraft:stone_bricks" : y == 2 && x == WIDE - 1 && z > 2 && z < 6 ? "minecraft:glass" : "minecraft:oak_planks");
        }
        return blocks;
    }
}
