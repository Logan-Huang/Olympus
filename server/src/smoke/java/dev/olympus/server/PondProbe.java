package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Somebody falls off a house into the two-deep pond beside it, twenty times each. As bot23 drowned with full health at 147,61,210, 39 of the crew's bricks in
 * the pack, eight steps from the next foreman.
 * <ul>
 * <li>{@code open}: nothing but the wall of the house along the water.</li>
 * <li>{@code lid}: a block of the building yard lies on the water in the next cell. The falls end at a different place of the own cell each time, so in some of
 * them a shoulder is under that block and the head is not.</li>
 * <li>{@code nook}: the same with a block on both sides, and one in front.</li>
 * <li>{@code hole}: a roof of rock on all of the water, and the one hole somebody has cut into it, with air for one head. As bot23 drowned under the own hole at
 * 142,57,139. Here twenty times under water beside the middle of that hole, ten of them with no more than two hundredths of a block under the edge: bot23 had one. Whoever
 * has the head in the air for a second is through.</li>
 * </ul>
 */
public final class PondProbe implements SiteLab {
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "open,lid,nook,hole").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int FALLS = 20, BUDGET = 700;
    private static final Agent WHO = new Agent("Atlas", "Atlas");

    private final List<String> bad = new ArrayList<>();
    private int age = -400, turn, fall, out, under, above, longest, air, drowned, slowest, dead;

    @Override public int limit() { return 500 + CASES.size() * (FALLS * (BUDGET + 60) + 500); }

    private String kind() { return CASES.get(turn); }
    /** The cell of the water's surface they fall into. */
    private BlockPos cell() { return new BlockPos(200 + 96 * turn, SiteStage.FLOOR - 1, 200); }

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
        if (age == -250) pond(level);
        var p = SiteStage.player(server, WHO);
        if (age < 0) return false;
        // After a death the next fall waits for the body to be back.
        if (age == 0 && (p == null || !p.isAlive())) age--;
        if (age < 0) return false;
        var tasks = StockProbe.tasks();
        if (age == 0) {
            tasks.cancel(WHO, p);
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            SiteStage.kit(p, Map.of("stone_bricks", 39, "dirt", 8, "iron_pickaxe", 1, "bread", 24));
            double part = fall / (double) FALLS;
            if (kind().equals("hole")) part = fall < 10 ? fall / 10.0 : 0.7 + (fall - 9) * 0.002;
            // Nobody falls through the block. Whoever comes to be under it has been carried there.
            boolean high = kind().equals("open") || kind().equals("lid") && part >= 0.35, across = kind().equals("nook") || kind().equals("hole");
            SiteStage.put(p, cell().above(high ? 5 : -1));
            p.snapTo(new Vec3(cell().getX() + (across ? part : 0.5), cell().getY() + (high ? 5 : -1), cell().getZ() + (across ? 0.5 : part)));
            p.connection.resetPosition();
            p.setAirSupply(p.getMaxAirSupply());
            tasks.start(WHO, p, UUID.randomUUID(), new Walk(cell().offset(12, 2, 0), 2), done -> {});
            out = -1;
            under = above = longest = 0;
            HoleWatch.clear();
            air = p.getMaxAirSupply();
            return false;
        }
        boolean gone = p == null || !p.isAlive();
        if (!gone) {
            under = p.isUnderWater() ? under + 1 : 0;
            above = p.isUnderWater() ? 0 : above + 1;
            longest = Math.max(longest, under);
            air = Math.min(air, p.getAirSupply());
            if (out < 0 && age > 20 && (kind().equals("hole") ? above >= 20 : p.onGround() && !p.isInWater())) out = age;
        }
        if (!gone && age < BUDGET && out < 0) return false;
        Olympus.LOG.info("LAB_POND case={} fall={} drowned={} out={} longest={} air={} hp={} at={}", kind(), fall, gone, out, longest, air, gone ? 0 : (int) p.getHealth(),
                gone ? "-" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", p.getX() - cell().getX(), p.getY() - cell().getY(), p.getZ() - cell().getZ()));
        if (gone) {
            drowned++;
            dead++;
        }
        slowest = Math.max(slowest, out < 0 ? BUDGET : out);
        if (gone || air < p.getMaxAirSupply() / 2) bad.add(kind() + fall);
        if (++fall < FALLS) {
            age = -40;
            return false;
        }
        Olympus.LOG.info("LAB_RESULT pond case={} falls={} drowned={} slowest={}", kind(), FALLS, drowned, slowest);
        fall = drowned = slowest = 0;
        if (++turn < CASES.size()) {
            age = -298;
            return false;
        }
        SiteStage.check(dead == 0, "Drowned: " + dead + ", among " + bad);
        if (!REPORT) SiteStage.check(bad.isEmpty(), "Drowned or half out of air: " + bad);
        return true;
    }

    /** Water nine by thirteen and three deep, level with the grass, and on its east side the wall of a house. */
    private void pond(ServerLevel level) {
        for (int x = -24; x <= 24; x += 8) for (int z = -24; z <= 24; z += 8) level.getChunkAt(cell().offset(x, 0, z));
        for (int x = -9; x <= 1; x++) for (int z = -7; z <= 7; z++) for (int y = -4; y <= 0; y++) {
            boolean water = x >= -8 && x <= 0 && Math.abs(z) <= 6 && y >= -2;
            set(level, x, y, z, water ? Blocks.WATER.defaultBlockState() : Blocks.DIRT.defaultBlockState());
        }
        if (kind().equals("hole")) {
            for (int x = -9; x <= 1; x++) for (int z = -7; z <= 7; z++) for (int y = 1; y <= 2; y++)
                if (x != 0 || z != 0 || y != 1) set(level, x, y, z, Blocks.OBSIDIAN.defaultBlockState());
            return;
        }
        for (int z = -4; z <= 4; z++) for (int y = 1; y <= 3; y++) set(level, 1, y, z, Blocks.STONE_BRICKS.defaultBlockState());
        if (!kind().equals("open")) set(level, 0, 1, -1, Blocks.DIRT.defaultBlockState());
        if (kind().equals("nook")) {
            set(level, 0, 1, 1, Blocks.DIRT.defaultBlockState());
            set(level, -1, 1, 0, Blocks.DIRT.defaultBlockState());
        }
    }

    private void set(ServerLevel level, int x, int y, int z, BlockState state) { level.setBlock(cell().offset(x, y, z), state, 2 | 16); }
}
