package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Proves that {@link SiteAudit} can fail. A finished little house stands from the start and passes. Then one thing after
 * another is spoiled, each must be reported as what it is and nothing else, and after it is mended the house passes again.
 * Run it with {@code :server:smokeSiteLab -PsiteLab=SiteAuditProbe}. Nobody builds here.
 */
public final class SiteAuditProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos ORIGIN = new BlockPos(20, SiteStage.FLOOR, 0);
    private static final Agent WITNESS = new Agent("Atlas", "Atlas");

    private int ticks, staged, proven;
    private SiteAudit audit;
    private SchematicPlan plan;
    private SiteAudit.Order order;
    private Claims claims;
    private Path receipts;
    private List<ConstructionJob> jobs = List.of();
    private final List<String> missed = new ArrayList<>();

    @Override public int limit() { return 2_000; }

    /** A room with a door, a pair of chests, a post and a flat roof. */
    static SchematicProbe.Spec room() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 6; x++) for (int z = 0; z < 6; z++) {
            put(b, x, 0, z, "stone_bricks");
            put(b, x, 4, z, "spruce_planks");
            if (x == 0 || x == 5 || z == 0 || z == 5) for (int y = 1; y <= 3; y++)
                put(b, x, y, z, x % 5 == 0 && z % 5 == 0 ? "spruce_log[axis=y]" : "sandstone");
        }
        for (int y = 1; y <= 2; y++) put(b, 2, y, 0, "spruce_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        put(b, 2, 1, 4, "chest[facing=north,type=left,waterlogged=false]");
        put(b, 3, 1, 4, "chest[facing=north,type=right,waterlogged=false]");
        return new SchematicProbe.Spec("Audit-room", 6, 6, 6, b);
    }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) { b.put(new BlockPos(x, y, z), "minecraft:" + state); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1 && SiteStage.player(server, WITNESS) == null) command.accept("spawn " + WITNESS.alias());
        if (audit == null) {
            if (!SiteStage.here(server, List.of(WITNESS))) return false;
            command.accept("mode " + WITNESS.alias() + " manual");
            var p = SiteStage.player(server, WITNESS);
            SiteStage.kit(p, Map.of("sandstone", 10));
            SiteStage.put(p, ORIGIN.offset(-10, 0, -10));
            plan = SiteStage.plan(server, room());
            SiteStage.stand(level, ORIGIN, room().blocks());
            for (int x = 0; x < 6; x++) for (int z = 0; z < 6; z++) level.setBlock(ORIGIN.offset(x, 5, z), snow(1 + x), 2);
            // Ground as it can be before anybody comes: a hole of two cells beside the wall, and a dip too wide to be one.
            for (int z = 1; z < 3; z++) level.setBlock(at(-3, -1, z), Blocks.AIR.defaultBlockState(), 2);
            for (int x = 8; x < 13; x++) for (int z = 0; z < 5; z++) level.setBlock(at(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
            claims = StockProbe.tasks().claims();
            audit = fresh(level);
            audit.remember();
            order = audit.orders().getFirst();
            receipts = Path.of("audit-receipts.json");
            write(receipt(true, false, plan.targets.size(), List.of()));
            staged = ticks;
            return false;
        }
        if (ticks < staged + 20) return false;
        var p = SiteStage.player(server, WITNESS);
        expect("nothing", Set.of());

        // The house.
        block(level, "a missing block", at(0, 2, 2), Blocks.AIR.defaultBlockState(), SiteAudit.Flaw.PLAN, SiteAudit.Flaw.ORDER);
        block(level, "another block", at(0, 2, 2), Blocks.SAND.defaultBlockState(), SiteAudit.Flaw.PLAN, SiteAudit.Flaw.ORDER);
        block(level, "a post lying down", at(0, 2, 0), SiteStage.state("spruce_log[axis=x]"), SiteAudit.Flaw.PLAN, SiteAudit.Flaw.ORDER);
        block(level, "half a door", at(2, 2, 0), Blocks.AIR.defaultBlockState(), SiteAudit.Flaw.PLAN, SiteAudit.Flaw.ORDER);
        block(level, "earth in the room", at(3, 1, 2), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.SPACE);
        block(level, "a bench in the room", at(3, 1, 2), Blocks.CRAFTING_TABLE.defaultBlockState(), SiteAudit.Flaw.SPACE);
        block(level, "snow in the room", at(3, 1, 2), snow(1), SiteAudit.Flaw.SNOW);
        BlockState left = level.getBlockState(at(2, 1, 4)), right = level.getBlockState(at(3, 1, 4));
        for (var half : List.of(at(2, 1, 4), at(3, 1, 4))) level.setBlock(half, SiteStage.state("chest[facing=north,type=single]"), 2 | 16);
        expect("two single chests", Set.of(SiteAudit.Flaw.CHEST));
        level.setBlock(at(2, 1, 4), left, 2 | 16);
        level.setBlock(at(3, 1, 4), right, 2 | 16);
        block(level, "a lid on a chest", at(2, 2, 4), Blocks.STONE.defaultBlockState(), SiteAudit.Flaw.SPACE, SiteAudit.Flaw.CHEST);

        // The roof.
        block(level, "a shovelled roof", at(3, 5, 3), snow(1), SiteAudit.Flaw.ROOF);
        block(level, "a bare roof", at(3, 5, 3), Blocks.AIR.defaultBlockState(), SiteAudit.Flaw.ROOF);
        block(level, "more snow than fell", at(3, 5, 3), snow(8), SiteAudit.Flaw.ROOF);
        block(level, "a step on the roof", at(3, 6, 3), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);

        // The yard and the field.
        block(level, "a column beside the wall", at(-2, 0, 3), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);
        block(level, "a bench beside the wall", at(7, 0, 3), Blocks.CRAFTING_TABLE.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);
        block(level, "a kiln in the field", at(15, 0, 3), Blocks.FURNACE.defaultBlockState(), SiteAudit.Flaw.STRAY);
        block(level, "a hole beside the wall", at(-2, -1, 3), Blocks.AIR.defaultBlockState(), SiteAudit.Flaw.GROUND);
        block(level, "a hole under the floor", at(3, -1, 3), Blocks.AIR.defaultBlockState(), SiteAudit.Flaw.GROUND);
        block(level, "snow and shade outside", at(-2, 0, 3), snow(2));
        block(level, "dead grass", at(-2, -1, 3), Blocks.DIRT.defaultBlockState());
        block(level, "leaves of a felled tree", at(-2, 3, 3), SiteStage.state("spruce_leaves[distance=7,persistent=false]"));
        block(level, "leaves on a log", at(-2, 3, 3), SiteStage.state("spruce_leaves[distance=1,persistent=false]"), SiteAudit.Flaw.LEFTOVER);
        block(level, "leaves somebody set", at(-2, 3, 3), SiteStage.state("spruce_leaves[distance=7,persistent=true]"), SiteAudit.Flaw.LEFTOVER);

        // A crew fills a hole before its door, and that earth stays.
        block(level, "earth in a hole", at(-3, -1, 1), Blocks.DIRT.defaultBlockState());
        block(level, "earth in a hole with grass on it", at(-3, -1, 1), Blocks.GRASS_BLOCK.defaultBlockState());
        block(level, "boards in a hole", at(-3, -1, 1), Blocks.SPRUCE_PLANKS.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);
        block(level, "earth over a hole", at(-3, 0, 1), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);
        block(level, "a mound in a wide dip", at(10, -1, 2), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);

        // Leases, yards and jobs.
        var holder = new Walk(ORIGIN, 1);
        SiteStage.check(claims.acquire(p, at(2, 2, 2), holder), "The witness could not take a cell");
        expect("a kept lease", Set.of(SiteAudit.Flaw.CLAIM));
        claims.release(holder);
        var ghost = new SchematicBuild(plan, ORIGIN, List.of(WITNESS), StockProbe.tasks(), new SchematicArchive(Path.of("audit-ghost.json")),
                SchematicRecipes.capture(server), null);
        claims.reserveYard(ghost, ghost.area());
        expect("a kept yard", Set.of(SiteAudit.Flaw.YARD));
        jobs = List.of(ghost);
        expect("a second crew", Set.of(SiteAudit.Flaw.YARD, SiteAudit.Flaw.ORDER));
        only("one running order", audit.running(claims, jobs), Set.of());
        jobs = List.of(ghost, ghost);
        only("the same order twice", audit.running(claims, jobs), Set.of(SiteAudit.Flaw.ORDER));
        jobs = List.of();
        claims.releaseYard(ghost);
        only("no crew for a running order", audit.running(claims, jobs), Set.of(SiteAudit.Flaw.YARD, SiteAudit.Flaw.ORDER));

        // Receipts.
        int all = plan.targets.size();
        String good = receipt(true, false, all, List.of());
        paper("no receipt", "");
        paper("two receipts", good + "," + good);
        paper("a receipt still running", receipt(false, true, all, List.of()));
        paper("a stopped receipt", receipt(false, false, all, List.of()));
        paper("complete with a cell open", receipt(true, false, all - 1, List.of()));
        paper("complete with a step listed", receipt(true, false, all, List.of(List.of(1, 2, 3))));
        paper("another place", good.replace("\"x\":" + ORIGIN.getX(), "\"x\":" + (ORIGIN.getX() + 1)));
        paper("another drawing", good.replace(plan.fingerprint, "0123456789abcdef"));
        paper("a stranger's order", good + "," + good.replace(plan.fingerprint, "0123456789abcdef"));
        write(good);

        // Material.
        p.getInventory().getItem(0).shrink(1);
        expect("a lost stone", Set.of(SiteAudit.Flaw.LEDGER));
        p.getInventory().getItem(0).grow(2);
        expect("a stone out of nothing", Set.of(SiteAudit.Flaw.LEDGER));
        p.getInventory().getItem(0).shrink(1);

        // The word of a receipt or a crew does not count. One open cell and the site is not finished.
        level.setBlock(at(0, 2, 2), Blocks.AIR.defaultBlockState(), 2 | 16);
        only("called finished with a cell open", audit.finished(order), Set.of(SiteAudit.Flaw.PLAN));
        SiteStage.check(audit.standing(order) == all - 1, "Counted " + audit.standing(order) + " standing blocks");
        level.setBlock(at(0, 2, 2), SiteStage.state("sandstone"), 2 | 16);
        level.setBlock(at(-1, 0, 2), Blocks.DIRT.defaultBlockState(), 2);
        only("called finished with a step left", audit.finished(order), Set.of(SiteAudit.Flaw.LEFTOVER));
        SiteStage.check(audit.temporary().equals(List.of(at(-1, 0, 2))), "Found " + audit.temporary());
        SiteStage.check(audit.forgotten(List.of()).size() == 1, "Did not miss the step on the receipt");
        level.setBlock(at(-1, 0, 2), Blocks.AIR.defaultBlockState(), 2);

        // The snapshot comes through a restart.
        var file = Path.of("audit-before.json");
        audit.save(file);
        audit = fresh(level);
        audit.restore(file);
        expect("nothing after a restart", Set.of());
        block(level, "a column after a restart", at(-2, 0, 3), Blocks.DIRT.defaultBlockState(), SiteAudit.Flaw.LEFTOVER);
        block(level, "a shovelled roof after a restart", at(3, 5, 3), snow(1), SiteAudit.Flaw.ROOF);
        // Shovelled and filled up again before anybody looked at the end.
        level.setBlock(at(4, 5, 3), snow(1), 2);
        audit.watch();
        level.setBlock(at(4, 5, 3), snow(5), 2);
        expect("a roof shovelled for a while", Set.of(SiteAudit.Flaw.ROOF));

        LOG.info("LAB_RESULT scene=audit proven={} missed={}", proven, missed);
        SiteStage.check(missed.isEmpty(), "The audit did not tell: " + missed);
        return true;
    }

    private SiteAudit fresh(ServerLevel level) {
        var audit = new SiteAudit(level, List.of(new SiteAudit.Material("sandstone", Map.of("sandstone", 1.0), 0)));
        audit.house(plan, ORIGIN);
        return audit;
    }

    private static BlockPos at(int x, int y, int z) { return ORIGIN.offset(x, y, z); }
    private static BlockState snow(int layers) { return Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers); }

    /** Spoil one block, look, and mend it. The sandstone that goes with it is on the ledger too. */
    private void block(ServerLevel level, String what, BlockPos pos, BlockState spoiled, SiteAudit.Flaw... flaws) {
        var was = level.getBlockState(pos);
        level.setBlock(pos, spoiled, 2 | 16);
        var wanted = flaws.length == 0 ? EnumSet.noneOf(SiteAudit.Flaw.class) : EnumSet.copyOf(List.of(flaws));
        if (was.is(Blocks.SANDSTONE)) wanted.add(SiteAudit.Flaw.LEDGER);
        expect(what, wanted);
        level.setBlock(pos, was, 2 | 16);
        expect("mended " + what, Set.of());
    }

    private void paper(String what, String sites) {
        write(sites);
        expect(what, Set.of(SiteAudit.Flaw.ORDER));
    }

    private void expect(String what, Set<SiteAudit.Flaw> flaws) { only(what, audit.all(claims, jobs, receipts), flaws); }

    private void only(String what, List<SiteAudit.Problem> problems, Set<SiteAudit.Flaw> flaws) {
        var found = EnumSet.noneOf(SiteAudit.Flaw.class);
        for (var problem : problems) found.add(problem.flaw());
        proven++;
        if (found.equals(flaws)) return;
        missed.add(what);
        LOG.info("LAB_AUDIT {} expected {} and found {}", what, flaws, problems);
    }

    private String receipt(boolean complete, boolean running, int bits, List<List<Integer>> temporary) {
        var done = new BitSet();
        done.set(0, bits);
        return new com.google.gson.Gson().toJson(new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(done), temporary, complete, running));
    }

    private void write(String sites) {
        try {
            Files.writeString(receipts, "{\"version\":1,\"sites\":[" + sites + "]}");
        } catch (java.io.IOException error) {
            throw new AssertionError(error);
        }
    }
}
