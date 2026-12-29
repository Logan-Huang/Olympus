package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** A blast straddles an unfinished graded drawing and ordinary ground. Disposable SiteLab only. */
public final class ActiveBankBlastProbe implements SiteLab {
    private static final BlockPos CORNER = new BlockPos(48, SiteStage.FLOOR, 32);
    private static final BlockPos OLD = CORNER.offset(1, 0, 1);
    private static final BlockPos LOW = CORNER.offset(7, 1, 2), HIGH = CORNER.offset(8, 2, 2);
    private static final Vec3 CENTER = Vec3.atLowerCornerOf(HIGH.south());
    private static final List<BlockPos> EDGE = List.of(LOW, HIGH, LOW.above(), HIGH.above());
    private static final List<BlockPos> LAWNS = List.of(OLD, LOW.above(), HIGH.above());
    private static final List<Agent> BUILDERS = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"));
    private static final Agent YARD = new Agent("Athena", "Athena");
    private static final List<Agent> ALL = List.of(BUILDERS.getFirst(), BUILDERS.getLast(), YARD);

    private final Map<BlockPos, Integer> index = new HashMap<>();
    private final Map<BlockPos, Integer> firstGrass = new HashMap<>();
    private final BitSet intact = new BitSet();
    private final BitSet priorLawnCredit = new BitSet();
    private SchematicArchive archive;
    private SchematicPlan plan;
    private SchematicBuild build;
    private AgentManager manager;
    private BitSet done, paid;
    private Set<Integer> growing;
    private int age, blast, used, paidUses, randomSpeed, repaired, external;
    private boolean reopened;

    @Override public int limit() { return 10_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (manager == null) {
            manager = field(Olympus.class, null, "manager");
            check(level.getSeed() == 20261217L && StockProbe.tasks().claims().sites().isEmpty()
                    && StockProbe.tasks().activeCount() == 0, "Expected a fresh SiteLab");
            for (var a : ALL) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (build == null) {
            if (SiteStage.here(server, ALL)) stage(server, level);
            return false;
        }
        age++;
        if (repaired == 0 && age >= 8000) throw new AssertionError("Bank timeout " + report());
        for (var a : ALL) {
            var body = player(server, a);
            check(body != null && body.isAlive() && Survival.allowed(a, body), "Lost survival builder " + a.alias());
        }
        if (blast == 0) {
            if (age >= 1600 || !build.active()) throw new AssertionError("Initial survey or receipt unavailable " + report());
            if (age < 60 || build.prefilled() != build.total() - 1 || !growing.contains(index.get(OLD))
                    || SiteDamage.owner(level, LOW) != SiteDamage.Owner.BUILDING
                    || SiteDamage.owner(level, HIGH) != SiteDamage.Owner.BUILDING
                    || ALL.stream().anyMatch(a -> player(server, a).position().distanceToSqr(CENTER) < 7 * 7)) return false;
            detonate(server, level);
            return false;
        }
        for (int t = intact.nextSetBit(0); t >= 0; t = intact.nextSetBit(t + 1)) {
            var target = plan.targets.get(t);
            check(done.get(t) && !paid.get(t) && level.getBlockState(build.at(target)) == plan.state(target),
                    "Reopened or replaced an untouched receipt " + t);
        }
        // The blast ledger updates immediately, but the crew hears about losses once a second.
        // Each old credit is exempt only until its own first invalidation. OLD never had one.
        priorLawnCredit.and(done);
        for (var at : LAWNS) {
            if (priorLawnCredit.get(index.get(at))) continue;
            boolean grass = level.getBlockState(at).is(Blocks.GRASS_BLOCK);
            if (grass) firstGrass.putIfAbsent(at, age);
            if (done.get(index.get(at))) check(grass, "Credited grass before spread at " + at);
            else if (grass && age - firstGrass.get(at) >= 100)
                throw new AssertionError("Spread was never credited at " + at + " " + report());
        }
        if (repaired == 0) {
            check(build.active() && manager.schematicBuild() == build, "Lost original commission");
            if (!reopened) {
                if (age - blast >= 200) throw new AssertionError("Crew never reopened damaged cells " + report());
                if (EDGE.stream().anyMatch(at -> done.get(index.get(at)))) return false;
                reopened = true;
                check(done.equals(intact) && receipt().equals(intact), "Incorrect surviving receipts");
                claimOutside(server, level);
            }
            if (age % 500 == 0) Olympus.LOG.info("LAB_PROGRESS scene=activeBankBlast age={} {}", age, report());
            if (!done.get(index.get(LOW)) || !done.get(index.get(HIGH))
                    || !LAWNS.stream().allMatch(at -> growing.contains(index.get(at)))) return false;
            verifyPayment(server, level);
            repaired = age;
            level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, randomSpeed, server);
        }
        // Observe normal spread separately. A quiet sampling window is not a failed placement.
        if (!build.built() && (age - repaired < 1200 || firstGrass.keySet().stream().anyMatch(at -> !done.get(index.get(at)))))
            return false;
        long spread = LAWNS.stream().filter(at -> level.getBlockState(at).is(Blocks.GRASS_BLOCK)).count();
        long credited = LAWNS.stream().filter(at -> done.get(index.get(at))).count();
        Olympus.LOG.info("LAB_RESULT scene=activeBankBlast blast={} repair={} supports=2 paidUses={} intact={} "
                        + "outsideClaim={} randomSpeed={} observation={} grassSeen={} grassCredited={} pending={}",
                blast, repaired, paidUses, intact.cardinality(), external, randomSpeed,
                age - repaired, spread, credited, LAWNS.size() - credited);
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        archive = HomeStoreProbe.archive();
        check(archive.sites().isEmpty() && Craters.view(level).isEmpty()
                && ALL.stream().allMatch(a -> player(server, a).getInventory().isEmpty()), "Expected clean fixture");
        server.tickRateManager().setTickRate(100);
        randomSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        check(randomSpeed > 0, "Expected natural random ticks");
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        level.getChunkAt(CORNER);
        // The two outer columns each have just one designed dirt support under turf.
        // The bank below them and the adjoining ground outside the order are natural soil.
        var cells = new short[9 * 4 * 3];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", 9, 4, 3,
                List.of("minecraft:dirt", "minecraft:grass_block", "minecraft:stone_bricks"), cells,
                15, 0, 0, 0, 1).withSections(null, 2);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) cells[model.index(x, 0, z)] = 1;
        cells[model.index(4, 0, 1)] = cells[model.index(4, 1, 1)] = 2;
        for (var at : List.of(LOW, HIGH)) {
            var rel = at.subtract(CORNER);
            cells[model.index(rel.getX(), rel.getY(), 2)] = 0;
            cells[model.index(rel.getX(), rel.getY() + 1, 2)] = 1;
            for (int y = 0; y <= rel.getY(); y++) {
                var pos = at.atY(CORNER.getY() + y);
                // Stable rear face for ordinary side clicks after the blast opens the bank.
                level.setBlock(pos.north(), Blocks.OBSIDIAN.defaultBlockState(), 2);
                level.setBlock(pos.south(), Blocks.DIRT.defaultBlockState(), 2);
                if (y < rel.getY()) level.setBlock(pos, Blocks.DIRT.defaultBlockState(), 2);
            }
        }
        var book = SchematicRecipes.capture(server);
        plan = SchematicPlan.analyze("Studio-Site-ActiveBank.schem", model, book, Map.of());
        var standing = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            var at = CORNER.offset(target.x(), target.y(), target.z());
            index.put(at, t);
            var state = at.equals(OLD) ? Blocks.DIRT.defaultBlockState() : plan.state(target);
            level.setBlock(at, state, 2);
            check(level.getBlockState(at) == state, "Failed staging " + at);
            if (!at.equals(OLD)) standing.set(t);
            if (!at.equals(OLD) && !EDGE.contains(at)) intact.set(t);
        }
        check(standing.cardinality() == 14 && intact.cardinality() == 10, "Unexpected plan");
        archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name, CORNER.getX(), CORNER.getY(), CORNER.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(standing),
                List.of(), false, true));
        SiteStage.put(player(server, BUILDERS.getFirst()), OLD.west().above());
        SiteStage.put(player(server, BUILDERS.getLast()), CORNER.offset(2, 0, -4));
        SiteStage.put(player(server, YARD), CORNER.offset(8, 0, 12));
        for (var a : ALL) SiteStage.give(player(server, a), "dirt", 48);
        // Supply only the isolated drawing. Normal commission, damage and task dispatch own all further work.
        BlueprintLibrary library = field(AgentManager.class, manager, "library");
        library.recipes(book);
        try {
            var preview = BlueprintLibrary.class.getDeclaredField("schematic");
            preview.setAccessible(true);
            preview.set(library, plan);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        manager.launchSchematic(new CrewOrder<>(BUILDERS, Map.of(), Set.of()), CORNER.offset(4, 0, 1), true);
        build = manager.schematicBuild();
        check(build.origin.equals(CORNER) && build.rally().getY() == CORNER.getY() + 2, "Lost grade");
        done = field(SchematicBuild.class, build, "done");
        paid = field(SchematicBuild.class, build, "paidHere");
        growing = field(SchematicBuild.class, build, "growing");
    }

    private BitSet receipt() {
        build.checkpoint();
        var saved = archive.resume(build.fingerprint(), CORNER.getX(), CORNER.getY(), CORNER.getZ());
        check(saved != null && saved.running(), "Lost active receipt");
        return saved.done();
    }

    private void detonate(MinecraftServer server, ServerLevel level) {
        check(receipt().equals(done) && paid.isEmpty() && build.stats().paid() == 0
                && !done.get(index.get(OLD)) && level.getBlockState(OLD).is(Blocks.DIRT), "Expected one prior lawn wait");
        for (var at : LAWNS) if (done.get(index.get(at))) priorLawnCredit.set(index.get(at));
        check(priorLawnCredit.cardinality() == 2, "Expected two credited lawns on the bank");
        used = used(server);
        blast = age;
        level.explode(null, level.damageSources().badRespawnPointExplosion(CENTER),
                null, CENTER, 3.2f, false, Level.ExplosionInteraction.BLOCK);
        for (var at : EDGE) {
            var site = SiteDamage.ledger(level).missing(at);
            check(level.getBlockState(at).isAir() && site != null && site.corner.equals(CORNER)
                    && site.lost.get(at).cause() == DamageLedger.Cause.BLAST
                    && !Craters.recorded(level, at), "Missing or shared site blast loss at " + at);
        }
        check(level.getBlockState(LOW.below()).isAir() && level.getBlockState(HIGH.below()).isAir(),
                "Expected exposed single supports");
        Olympus.LOG.info("LAB_PROGRESS scene=activeBankBlast blast={} lost={} oldLawn=1", blast, EDGE.size());
    }

    private void claimOutside(MinecraftServer server, ServerLevel level) {
        var tasks = StockProbe.tasks();
        var worker = player(server, YARD);
        var outside = LOW.south();
        var crater = Craters.view(level).stream().filter(c -> c.kind == CraterPlan.Kind.BLAST
                && c.cells.containsKey(outside)).findFirst().orElseThrow(() -> new AssertionError("No outside blast"));
        check(tasks.claims().sites().contains(build) && BUILDERS.stream().allMatch(build::working)
                && crater.cells.keySet().stream().noneMatch(index::containsKey)
                && SiteDamage.owner(level, outside) == SiteDamage.Owner.NONE && !Craters.plot(level, outside)
                && Craters.plot(level, LOW) && !tasks.busy(YARD), "Site and ground work overlap");
        var job = Craters.offer(YARD, worker, tasks);
        check(job != null && YARD.id().equals(crater.worker), "No separate ground worker");
        external = crater.cells.size();
        tasks.start(YARD, worker, UUID.randomUUID(), job, ignored -> {});
    }

    private void verifyPayment(MinecraftServer server, ServerLevel level) {
        var expected = (BitSet) intact.clone();
        for (var at : List.of(LOW, HIGH)) {
            expected.set(index.get(at));
            check(SiteDamage.target(level, at) == null, "Support still owed " + at);
        }
        for (var at : EDGE)
            check(paid.get(index.get(at)) && level.getBlockState(at).is(Blocks.DIRT)
                    && !Craters.recorded(level, at), "Unpaid or missing repair " + at);
        paidUses = used(server) - used;
        check(done.equals(expected) && receipt().equals(expected) && !paid.get(index.get(OLD))
                && level.getBlockState(OLD).is(Blocks.DIRT) && build.stats().paid() == 2
                && paidUses >= EDGE.size(), "Support payment or premature grass credit " + report());
    }

    private int used(MinecraftServer server) {
        return BUILDERS.stream().mapToInt(a -> player(server, a).getStats().getValue(Stats.ITEM_USED, Items.DIRT)).sum();
    }

    private String report() {
        return build.status() + " done=" + done + " paid=" + paid + " growing=" + growing
                + " jobs=" + ALL.stream().map(StockProbe.tasks()::report).toList();
    }
}
