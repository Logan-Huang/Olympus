package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Resume one unpaid y14 wall block under a y15 beam. Open controls omit only the inner tile. At {@code shut} a second course lies on that tile,
 * so nobody ever sees the gap: the house is signed off all the same, and says so. */
public final class WrenstepSealProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(100, -64, 100);
    private final String scene = System.getProperty("olympus.test.labCase", "oakOpen");
    private final int budget = Integer.getInteger("olympus.test.labTicks", 1200);
    private final boolean open = scene.endsWith("Open"), oak = scene.startsWith("oak");
    private final boolean afterCut = scene.endsWith("AfterCut"), afterMoss = scene.endsWith("AfterMoss"), shut = scene.equals("shut");
    private final Direction inside = oak ? Direction.WEST : Direction.EAST;
    private final BlockPos gap = new BlockPos(oak ? 3 : 1, 14, 1), rim = gap.relative(inside);
    private final Agent agent = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private SchematicArchive archive;
    private int ticks, start, missing = -1, rimIndex = -1, paidBefore;
    private boolean paused, resumed;

    @Override public int limit() { return budget + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            check(List.of("oakOpen", "stoneOpen", "oak", "stone", "oakAfterCut", "stoneAfterCut",
                    "oakAfterMoss", "stoneAfterMoss", "shut").contains(scene), "Unknown case " + scene);
            command.accept("spawn Atlas");
            server.tickRateManager().setTickRate(80);
            tasks = StockProbe.tasks();
            return false;
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
        if (p == null) return false;
        var level = server.overworld();
        if (start == 0) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            setup(server, p);
            start = ticks + 30;
        }
        if (ticks < start) return false;
        check(p.level() == level && p.isAlive() && Survival.allowed(agent, p), "Lost survival builder");
        if (ticks == start) {
            check(p.onGround() && Protection.permits(p, ORIGIN.offset(gap))
                    && Protection.permits(p, ORIGIN.offset(rim)), "Invalid starting position or permissions");
            tasks.start(agent, p, UUID.randomUUID(), build.member(agent), build::finished);
        }
        var tile = oak ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS;
        int cut = p.getStats().getValue(Stats.BLOCK_MINED, tile);
        int replaced = p.getStats().getValue(Stats.ITEM_USED, tile.asItem());
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, tile.asItem());
        int moss = p.getStats().getValue(Stats.ITEM_USED, Items.MOSSY_COBBLESTONE);
        check(open || moss == 0 || cut == 1, "Paid before opening the wall");
        check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) == 0
                && level.getBlockState(ORIGIN.offset(rim.relative(inside))).is(tile)
                && level.getBlockState(ORIGIN.offset(gap.above())).is(Blocks.SPRUCE_LOG), "Cut the wall or beam");
        if ((afterCut || afterMoss) && !resumed && cut == 1 && moss == (afterCut ? 0 : 1)
                && build.verified() == build.total() - 2 + moss) {
            check(build.stats().paid() == moss && picked == 0 && replaced == 0
                    && p.getInventory().countItem(tile.asItem()) == 0 && p.getInventory().countItem(Items.MOSSY_COBBLESTONE) == 1 - moss
                    && level.getBlockState(ORIGIN.offset(rim)).isAir()
                    && level.getBlockState(ORIGIN.offset(gap)).is(afterCut ? Blocks.AIR : Blocks.MOSSY_COBBLESTONE),
                    "Missed the interruption before pickup");
            if (!paused) {
                paidBefore = build.stats().paid();
                check(build.pause().contains(agent), "No active rim worker");
                tasks.cancel(agent, p);
                paused = true;
                return false;
            }
            // A full tick without the old job. Only the real receipt, player and loose drop survive.
            check(!tasks.busy(agent) && !build.active() && !tasks.claims().inUse(p, ORIGIN.offset(rim))
                    && !tasks.claims().inUse(p, ORIGIN.offset(gap)), "Cancellation left an active claim");
            var receipt = archive.resume(plan.fingerprint, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ());
            check(receipt != null && !receipt.running() && receipt.temporary().isEmpty(), "Missing paused receipt");
            var verified = receipt.done();
            check(verified.cardinality() == build.verified() && !verified.get(rimIndex)
                    && verified.get(missing) == afterMoss, "Wrong interrupted receipt");
            int loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(ORIGIN.offset(rim)).inflate(1),
                    e -> e.isAlive() && e.getItem().is(tile.asItem())).stream().mapToInt(e -> e.getItem().getCount()).sum();
            check(loose == 1, "Expected one loose tile at the opening");
            Olympus.LOG.info("LAB_RESUME case={} ticks={} verified={} paid={} loose={} picked={}",
                    scene, ticks - start, build.verified(), paidBefore, loose, picked);
            build = new SchematicBuild(plan, ORIGIN, List.of(agent), tasks, archive, SchematicRecipes.capture(server), receipt);
            tasks.claims().reserveYard(build, build.area());
            tasks.start(agent, p, UUID.randomUUID(), build.member(agent), build::finished);
            resumed = true;
            return false;
        }
        if (!build.built() && ticks - start < budget) return false;
        Olympus.LOG.info("LAB_RESULT case={} ticks={} built={} verified={}/{} left={} lift={} cut={} replaced={} moss={} picked={} paidBefore={} crew={} {}",
                scene, ticks - start, build.built(), build.verified(), build.total(), build.open(4), build.liftTile(missing),
                cut, replaced, moss, picked, paidBefore, build.actions(), build.stats().line(ORIGIN));
        check(build.built() && build.verified() == build.total() - (shut ? 1 : 0) && build.outstandingTemporary() == 0, "Incomplete repair");
        if (shut) {
            check(moss == 0 && cut == 0 && replaced == 0 && build.stats().paid() == 0 && level.getBlockState(ORIGIN.offset(gap)).isAir(),
                    "Opened a wall that takes more than one tile");
            return true;
        }
        check(moss == 1 && p.getInventory().countItem(Items.MOSSY_COBBLESTONE) == 0
                && cut == (open ? 0 : 1) && replaced == cut && paidBefore + build.stats().paid() == 1 + cut, "Wrong repair cost");
        if (afterCut || afterMoss) {
            check(resumed && picked == 1 && p.getInventory().countItem(tile.asItem()) == 0
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, tile.asItem()) == 0, "Missing or substituted drop");
            check(archive.finished().stream().anyMatch(site -> build.matches(site) && site.temporary().isEmpty()
                    && site.done().cardinality() == build.total()), "Missing final receipt");
        }
        for (var t : plan.targets) {
            var at = ORIGIN.offset(t.x(), t.y(), t.z());
            check(level.getBlockState(at) == plan.state(t), "Mismatch at " + at);
        }
        check(!open || level.getBlockState(ORIGIN.offset(rim)).isAir(), "Filled the control opening");
        return true;
    }

    private void setup(MinecraftServer server, EntityPlayerMPFake p) {
        var level = server.overworld();
        level.getChunk(ORIGIN.getX() >> 4, ORIGIN.getZ() >> 4);
        var palette = List.of("minecraft:air", "minecraft:cobblestone", "minecraft:mossy_cobblestone",
                "minecraft:spruce_log[axis=z]", oak ? "minecraft:oak_planks" : "minecraft:stone_bricks", "minecraft:glass_pane");
        var cells = new short[5 * 17 * 3];
        Arrays.fill(cells, 0, 13 * 15, (short) -1); // untouched subsoil
        Arrays.fill(cells, 13 * 15, 15 * 15, (short) 1);
        var model = new SchematicFile.Model("schem", 5, 17, 3, palette, cells, 34 - (open ? 1 : 0) + (shut ? 1 : 0),
                0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1).withSections(null, 13);
        cells[model.index(gap.getX(), 14, 1)] = 2;
        cells[model.index(rim.getX(), 14, 1)] = (short) (open ? 0 : 4);
        cells[model.index(rim.relative(inside).getX(), 14, 1)] = 4;
        for (int z = 0; z < 3; z++) cells[model.index(gap.getX(), 15, z)] = 3;
        cells[model.index(gap.getX(), 16, 1)] = 5;
        if (shut) cells[model.index(rim.getX(), 15, 1)] = 4;
        var recipes = SchematicRecipes.capture(server);
        // Confirm the exposed surface supporting y13 before supplying it to the drawing analysis.
        for (int x = 0; x < 5; x++) for (int z = 0; z < 3; z++)
            check(level.getBlockState(ORIGIN.offset(x, 12, z)).is(Blocks.GRASS_BLOCK), "Expected a flat grass yard");
        plan = SchematicPlan.analyze("Studio-Site-Seal.schem", model, recipes, Map.of(),
                (x, y, z) -> y == 12 && x >= 0 && x < 5 && z >= 0 && z < 3 ? Blocks.GRASS_BLOCK.defaultBlockState() : null);
        check(plan.temps.isEmpty() && plan.targets.size() == model.specified(), "Unexpected diagram");
        var done = new BitSet();
        for (int i = 0; i < plan.targets.size(); i++) {
            var t = plan.targets.get(i);
            if (t.cell() == model.index(gap.getX(), 14, 1)) { missing = i; continue; }
            if (t.cell() == model.index(rim.getX(), 14, 1)) rimIndex = i;
            level.setBlock(ORIGIN.offset(t.x(), t.y(), t.z()), plan.state(t), 18);
            done.set(i);
        }
        check(missing >= 0 && level.getBlockState(ORIGIN.offset(gap)).isAir(), "Expected one wall gap");
        check(open == (rimIndex < 0), "Wrong inner tile in fixture");
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                5, 17, 3, plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
        archive = new SchematicArchive(Path.of("seal-probe.json"));
        build = new SchematicBuild(plan, ORIGIN, List.of(agent), tasks, archive, recipes, receipt);
        tasks.claims().reserveYard(build, build.area());
        p.getInventory().clearContent();
        p.getInventory().setItem(0, new ItemStack(Items.MOSSY_COBBLESTONE));
        p.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
        p.getInventory().setItem(2, new ItemStack(Items.IRON_AXE));
        p.getInventory().setItem(3, new ItemStack(Items.BREAD, 4));
        p.snapTo(Vec3.atBottomCenterOf(ORIGIN.offset(rim.relative(inside).above())));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
