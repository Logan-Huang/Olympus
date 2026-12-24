package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Which buildings are covered, and what counts as damage to them. The world itself is not needed for either. */
final class SiteDamageTest {
    /** Rows of two by two: bricks, bricks, and a stair, a pane, sand and nothing on top. */
    private static final List<String> PALETTE = List.of("minecraft:air", "minecraft:stone_bricks",
            "minecraft:spruce_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]",
            "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]", "minecraft:sand");
    private static final byte[] CELLS = {1, 1, 1, 1, 1, 1, 1, 1, 2, 3, 4, 0};
    private static final BlockPos CORNER = new BlockPos(100, 70, -40);
    private static final BlockPos WALL = CORNER.above(), STAIR = CORNER.above(2), PANE = CORNER.offset(1, 2, 0), SAND = CORNER.offset(0, 2, 1);
    private static BlockState air, bricks, stair;

    @TempDir Path dir;
    private ProjectJournal journal;
    private SchematicArchive archive;
    private SiteDamage.Memory memory;
    private String fingerprint;

    @BeforeAll static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        air = Blocks.AIR.defaultBlockState();
        bricks = Blocks.STONE_BRICKS.defaultBlockState();
        stair = Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST);
    }

    @BeforeEach void finishedBuilding() throws IOException {
        var file = dir.resolve("olympus-blueprints").resolve("Watch.schem");
        draw(file);
        fingerprint = fingerprint(file);
        journal = new ProjectJournal(dir.resolve("olympus-project.json"));
        archive = new SchematicArchive(dir.resolve("olympus-schematics.json"));
        var done = new java.util.BitSet();
        done.set(0, 11);
        archive.record(new SchematicArchive.Site(fingerprint, "Watch.schem", CORNER.getX(), CORNER.getY(), CORNER.getZ(), 2, 3, 2, 11,
                SchematicArchive.encode(done), List.of(), true));
        memory = memory();
    }

    @AfterEach void close() {
        memory.receipts.close();
        memory.writer.discard();
        archive.close();
        journal.close();
    }

    private SiteDamage.Memory memory() {
        return new SiteDamage.Memory(null, new SiteReceipts(journal, () -> archive, new WorksArchive(dir.resolve("olympus-works.json")), dir,
                dir.resolve("olympus-receipts")), dir.resolve("damage.json"));
    }

    private static void draw(Path file) throws IOException {
        var table = new CompoundTag();
        for (int i = 0; i < PALETTE.size(); i++) table.putInt(PALETTE.get(i), i);
        var blocks = new CompoundTag();
        blocks.put("Palette", table);
        blocks.putByteArray("Data", CELLS.clone());
        var schematic = new CompoundTag();
        schematic.putInt("Version", 3);
        schematic.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        schematic.putShort("Width", (short) 2);
        schematic.putShort("Height", (short) 3);
        schematic.putShort("Length", (short) 2);
        schematic.put("Blocks", blocks);
        var root = new CompoundTag();
        root.put("Schematic", schematic);
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(root, file);
    }

    private static String fingerprint(Path file) throws IOException {
        return SchematicPlan.analyze("Watch.schem", SchematicFile.read(file), List.of(), java.util.Map.of()).fingerprint;
    }

    /** Reads the drawing as the server does, on its own thread. */
    private SiteReceipts.Building load() {
        memory.receipts.refresh();
        var building = memory.receipts.near(CORNER).getFirst();
        memory.receipts.load(building);
        long end = System.nanoTime() + 20_000_000_000L;
        while (building.cells() == null && !building.undrawn() && System.nanoTime() < end) {
            memory.receipts.refresh();
            Thread.onSpinWait();
        }
        return building;
    }

    private void change(BlockPos pos, BlockState before, BlockState now, ChangeOrigin.By by) {
        SiteDamage.change(memory, new SiteDamage.Change(pos, before, now, by, 50), true);
    }

    private boolean lost(BlockPos pos) { return memory.ledger.missing(pos) != null; }

    @Test void aFinishedSchematicBuildingWasUnknownToTheOldCheckAndIsCoveredNow() {
        // This was all that BlastDamage asked: the journal knows older houses and halls, no drawing of the owner or of Astra.
        assertFalse(journal.reserved(WALL.getX(), WALL.getY(), WALL.getZ()));
        load();
        change(WALL, bricks, air, ChangeOrigin.By.BLAST);
        assertEquals(bricks, memory.ledger.missing(WALL).lost.get(WALL).state());
    }

    @Test void aBuildingLeftWithNothingButScaffoldingIsFinished() {
        var step = List.of(List.of(99, 70, -40));
        java.util.function.BiFunction<Integer, Boolean, Boolean> finished = (laid, running) -> {
            var done = new java.util.BitSet();
            done.set(0, laid);
            archive.record(new SchematicArchive.Site(fingerprint, "Watch.schem", CORNER.getX(), CORNER.getY(), CORNER.getZ(), 2, 3, 2, 11,
                    SchematicArchive.encode(done), step, false, running));
            memory.receipts.refresh();
            return memory.receipts.near(CORNER).getFirst().finished;
        };
        assertTrue(finished.apply(11, false));
        assertFalse(finished.apply(11, true));
        assertFalse(finished.apply(10, false));
    }

    @Test void olderHousesAreCoveredFinishedOrNot() {
        var plan = Blueprint.starter("oak");
        journal.record(new ProjectJournal.Entry(1, "Starter base", "built", 4, 65, -8, 3, 4, List.of("Atlas", "Hermes", "Athena"),
                plan.blocks(), IntStream.range(0, plan.blocks().size()).boxed().toList()));
        journal.parallel(new ProjectJournal.Entry(1, "Second", "building", 43, 65, -8, 3, 4, List.of("Atlas", "Hermes", "Athena"),
                plan.blocks(), List.of(0, 1)));
        memory.receipts.refresh();
        for (int x : new int[]{4, 43}) for (var b : plan.blocks()) {
            if (b.role() == Blueprint.Role.DOOR) continue;
            var pos = new BlockPos(x + b.x(), 65 + b.y(), -8 + b.z());
            var state = BuildingCells.of(1, 1, 1, List.of(new BuildingCells.Part(0, 0, 0, b.item()))).state(0);
            change(pos, state, air, ChangeOrigin.By.BLAST);
            assertTrue(lost(pos), b + " of the house at " + x);
        }
        assertEquals(2, memory.ledger.sites().size());
    }

    @Test void aFinishedPathIsCoveredAfterARestartToo() {
        var path = new java.util.HashMap<BlockPos, BlockState>();
        for (int x = 0; x < 5; x++) path.put(new BlockPos(300 + x, 63, 9), Blocks.DIRT_PATH.defaultBlockState());
        path.put(new BlockPos(302, 65, 9), Blocks.TORCH.defaultBlockState());
        memory.receipts.finished("Footpath", path);
        memory.receipts.finished("Footpath", path);
        memory.receipts.close();
        memory.writer.discard();
        memory = memory();
        memory.receipts.refresh();
        assertEquals(1, memory.receipts.near(new BlockPos(302, 63, 9)).size());
        for (var pos : path.keySet()) change(pos, path.get(pos), air, ChangeOrigin.By.BLAST);
        change(new BlockPos(302, 64, 9), bricks, air, ChangeOrigin.By.BLAST);
        assertEquals(path.keySet(), memory.ledger.sites().iterator().next().lost.keySet());
        change(new BlockPos(301, 63, 9), air, Blocks.DIRT.defaultBlockState(), ChangeOrigin.By.CREW);
        assertTrue(lost(new BlockPos(301, 63, 9)));
        change(new BlockPos(301, 63, 9), air, Blocks.DIRT_PATH.defaultBlockState(), ChangeOrigin.By.CREW);
        assertFalse(lost(new BlockPos(301, 63, 9)));
    }

    @Test void damageDuringTheReadingOfADrawingIsNotForgotten() {
        memory.receipts.refresh();
        change(WALL, bricks, air, ChangeOrigin.By.BLAST);
        assertFalse(lost(WALL));
        assertEquals(1, memory.waiting.size());
        load();
        for (var c : List.copyOf(memory.waiting)) SiteDamage.change(memory, c, true);
        assertTrue(lost(WALL));
    }

    @Test void theAftermathCountsAndLooseEarthDoesNotEndIt() {
        load();
        change(WALL, bricks, air, ChangeOrigin.By.BLAST);
        change(SAND, Blocks.SAND.defaultBlockState(), air, ChangeOrigin.By.NATURE);
        change(STAIR, stair, Blocks.FIRE.defaultBlockState(), ChangeOrigin.By.NATURE);
        change(WALL, air, Blocks.SAND.defaultBlockState(), ChangeOrigin.By.NATURE);
        change(SAND, air, Blocks.WATER.defaultBlockState(), ChangeOrigin.By.NATURE);
        change(STAIR, Blocks.FIRE.defaultBlockState(), air, ChangeOrigin.By.NATURE);
        assertTrue(lost(WALL) && lost(SAND) && lost(STAIR));
        assertEquals(stair, memory.ledger.missing(STAIR).lost.get(STAIR).state());
        assertEquals(DamageLedger.Cause.AFTER, memory.ledger.missing(SAND).lost.get(SAND).cause());
        // A pane that only lost its neighbour still stands. Once it is gone, it comes back as drawn.
        var pane = Blocks.GLASS_PANE.defaultBlockState();
        change(PANE, pane.setValue(net.minecraft.world.level.block.IronBarsBlock.WEST, true), pane, ChangeOrigin.By.BLAST);
        assertFalse(lost(PANE));
        change(PANE, pane.setValue(net.minecraft.world.level.block.IronBarsBlock.EAST, true), air, ChangeOrigin.By.BLAST);
        assertEquals(pane, memory.ledger.missing(PANE).lost.get(PANE).state());
    }

    @Test void onlyTheSameBlockTurnedTheRightWaySettlesACell() {
        load();
        change(STAIR, stair, air, ChangeOrigin.By.BLAST);
        change(STAIR, air, stair.setValue(StairBlock.FACING, Direction.EAST), ChangeOrigin.By.CREW);
        assertTrue(lost(STAIR));
        change(STAIR, air, Blocks.DIRT.defaultBlockState(), ChangeOrigin.By.CREW);
        assertTrue(lost(STAIR));
        change(STAIR, air, stair, ChangeOrigin.By.CREW);
        assertFalse(lost(STAIR));
        assertTrue(memory.ledger.empty());
    }

    @Test void whatAPersonDoesIsNeverDamage() {
        load();
        change(WALL, bricks, air, ChangeOrigin.By.PERSON);
        assertFalse(lost(WALL));
        assertTrue(memory.ledger.kept(memory.receipts.near(WALL).getFirst().id, WALL));
        // They dug out what the sand lay on.
        change(CORNER.offset(0, 1, 1), bricks, air, ChangeOrigin.By.PERSON);
        change(SAND, Blocks.SAND.defaultBlockState(), air, ChangeOrigin.By.NATURE);
        assertFalse(lost(SAND));
        // Their own block in a blown hole settles it, and it stays theirs when it is blown away as well.
        change(STAIR, stair, air, ChangeOrigin.By.BLAST);
        change(STAIR, air, Blocks.GLASS.defaultBlockState(), ChangeOrigin.By.PERSON);
        change(STAIR, Blocks.GLASS.defaultBlockState(), air, ChangeOrigin.By.BLAST);
        assertFalse(lost(STAIR));
        // Putting the drawn block back makes it the building's again.
        change(WALL, air, bricks, ChangeOrigin.By.PERSON);
        change(WALL, bricks, air, ChangeOrigin.By.BLAST);
        assertTrue(lost(WALL));
    }

    @Test void usingABuildingIsNoAlterationAndMovedFurnitureNoDamage() {
        load();
        // Same block, other state: whoever only uses a thing still wants it back after a blast.
        change(STAIR, stair, stair.setValue(StairBlock.WATERLOGGED, true), ChangeOrigin.By.PERSON);
        change(STAIR, stair, air, ChangeOrigin.By.BLAST);
        assertTrue(lost(STAIR));
        memory.receipts.finished("Workshop", java.util.Map.of(new BlockPos(400, 64, 0), Blocks.CHEST.defaultBlockState(),
                new BlockPos(401, 64, 0), bricks, new BlockPos(402, 64, 0), bricks, new BlockPos(403, 64, 0), bricks));
        memory.receipts.refresh();
        change(new BlockPos(400, 64, 0), Blocks.CHEST.defaultBlockState(), air, ChangeOrigin.By.CREW);
        change(new BlockPos(401, 64, 0), bricks, air, ChangeOrigin.By.CREW);
        var id = memory.receipts.near(new BlockPos(400, 64, 0)).getFirst().id;
        assertTrue(memory.ledger.kept(id, new BlockPos(400, 64, 0)));
        assertFalse(memory.ledger.kept(id, new BlockPos(401, 64, 0)));
    }

    @Test void puttingOutAFireOrClearingRubbleDoesNotGiveUpTheWall() {
        load();
        var fire = Blocks.FIRE.defaultBlockState();
        for (var pos : List.of(WALL, STAIR)) change(pos, memory.receipts.near(pos).getFirst().target(pos), fire, ChangeOrigin.By.BLAST);
        change(WALL, fire, air, ChangeOrigin.By.PERSON);
        change(STAIR, fire, Blocks.WATER.defaultBlockState(), ChangeOrigin.By.PERSON);
        change(STAIR, Blocks.WATER.defaultBlockState(), air, ChangeOrigin.By.PERSON);
        change(WALL, air, Blocks.SAND.defaultBlockState(), ChangeOrigin.By.NATURE);
        change(WALL, Blocks.SAND.defaultBlockState(), air, ChangeOrigin.By.PERSON);
        assertTrue(lost(WALL) && lost(STAIR));
        // A block of their own in the hole is another matter.
        change(WALL, air, Blocks.GLASS.defaultBlockState(), ChangeOrigin.By.PERSON);
        assertFalse(lost(WALL));
    }

    @Test void theCopyBesideTheWorldOutlivesTheDrawing() throws IOException {
        load();
        var file = dir.resolve("olympus-blueprints").resolve("Watch.schem");
        assertTrue(Files.isRegularFile(dir.resolve("olympus-receipts").resolve(fingerprint + ".json")));
        Files.delete(file);
        memory.receipts.close();
        memory.writer.discard();
        memory = memory();
        var building = load();
        assertEquals(11, building.size());
        assertEquals(stair, building.target(STAIR));
        assertNull(building.target(CORNER.offset(1, 2, 1)));
        assertTrue(building.cells().exact);
    }

    @Test void withoutAnyDrawingEverySolidBlockInTheBoxCounts() throws IOException {
        Files.delete(dir.resolve("olympus-blueprints").resolve("Watch.schem"));
        assertTrue(load().undrawn());
        change(WALL, bricks, air, ChangeOrigin.By.BLAST);
        // A sandstone wall looks like ground. The craters leave it to this record.
        change(CORNER, Blocks.SANDSTONE.defaultBlockState(), air, ChangeOrigin.By.BLAST);
        change(PANE, Blocks.SHORT_GRASS.defaultBlockState(), air, ChangeOrigin.By.BLAST);
        change(STAIR, stair, air, ChangeOrigin.By.CREW);
        assertTrue(lost(WALL) && lost(CORNER));
        assertFalse(lost(PANE));
        assertFalse(lost(STAIR));
    }

    @Test void aChangedDrawingIsNotTakenForTheReceiptsOwn() throws IOException {
        var file = dir.resolve("olympus-blueprints").resolve("Watch.schem");
        assertThrows(IOException.class, () -> BuildingCells.read(file, "0000000000000000"));
        assertEquals(11, BuildingCells.read(file, fingerprint).size());
    }

    @Test void crewAndMachinesDoNotDamageAndNothingBesideABuildingCounts() {
        load();
        change(WALL, bricks, air, ChangeOrigin.By.CREW);
        change(WALL, bricks, air, ChangeOrigin.By.MACHINE);
        change(CORNER.west(), bricks, air, ChangeOrigin.By.BLAST);
        change(CORNER.offset(1, 2, 1), bricks, air, ChangeOrigin.By.BLAST);
        assertTrue(memory.ledger.empty());
    }
}
