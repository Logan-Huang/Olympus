package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Same funded bank repair, with or without an outside crater at the site handoff. */
public final class WrenstepBankProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(96, SiteStage.FLOOR - 13, 96);
    private static final BlockPos START = ORIGIN.offset(-12, 15, 14), CRATER = ORIGIN.offset(-9, 14, 19);
    private static final BlockPos GAP = ORIGIN.offset(34, 4, 22);
    private static final int DIRT = 3; // One spendable crater fill above the two reserved by CraterMaterials.
    private final boolean competing = switch (System.getProperty("olympus.test.labCase", "alone")) {
        case "alone" -> false;
        case "crater" -> true;
        default -> throw new IllegalArgumentException("Use alone or crater");
    };
    private final int budget = Integer.getInteger("olympus.test.labTicks", 1800);
    private final Agent agent = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SchematicBuild build;
    private Skill worker;
    private int ticks, start, initialUsed, walks, column = -16;
    private int arrived = -1, claimed = -1, filled = -1, selected = -1, path = -1, downhill = -1, paid = -1;
    private String first, other;

    @Override public int limit() { return budget + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Atlas");
            server.tickRateManager().setTickRate(80);
            tasks = StockProbe.tasks();
            return false;
        }
        var p = SiteStage.player(server, agent);
        if (p == null) return false;
        var level = server.overworld();
        if (start == 0) {
            if (column == -16) {
                command.accept("mode Atlas manual");
                command.accept("combat Atlas false");
            }
            for (int i = 0; i < 4 && column <= 40; i++) terrace(level, column++);
            if (column <= 40) return false;
            setup(server);
            SiteStage.kit(p, Map.of("dirt", DIRT));
            SiteStage.put(p, START);
            start = ticks + 30;
        }
        int age = ticks - start;
        if (age < 0) return false;
        check(p.level() == level && Survival.allowed(agent, p) && p.isAlive(), "Lost survival builder");
        if (age == 0) {
            check(p.onGround() && p.blockPosition().equals(START) && build.needsApproach(START, 0)
                    && Farm.ready(p) && Protection.permits(p, GAP) && !Craters.available(level), "Invalid approach");
            // Only the outside hole is a crater. The project must reconcile its own missing grass receipt.
            check(level.getBlockState(GAP).is(Blocks.GRASS_BLOCK) && level.setBlock(GAP, Blocks.AIR.defaultBlockState(), 18),
                    "Missing bank receipt setup");
            if (competing) {
                Craters.lost(level, CRATER, level.getBlockState(CRATER), Vec3.atCenterOf(CRATER));
                level.setBlockAndUpdate(CRATER, Blocks.AIR.defaultBlockState());
                check(Craters.recorded(level, CRATER) && Craters.available(level) && !Craters.plot(level, CRATER)
                        && level.getBlockState(CRATER).isAir() && SiteDamage.owner(level, CRATER) == SiteDamage.Owner.NONE
                        && build.away(CRATER) > 4 && Protection.permits(p, CRATER)
                        && CraterMaterials.spendable("dirt", DIRT, DIRT) == 1, "Ineligible outside crater");
            }
            initialUsed = p.getStats().getValue(Stats.ITEM_USED, Items.DIRT);
            command.accept("mode Atlas civilization");
            worker = build.member(agent);
            tasks.start(agent, p, UUID.randomUUID(), worker, build::finished);
        }
        observe(p, age);
        var state = level.getBlockState(GAP);
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.DIRT) - initialUsed;
        if (competing && filled < 0 && !level.getBlockState(CRATER).isAir()) {
            check(claimed >= 0 && level.getBlockState(CRATER).is(Blocks.DIRT), "Unexpected outside fill");
            filled = age;
        }
        if (paid < 0 && !state.isAir()) {
            check(state.is(Blocks.DIRT) && p.isWithinBlockInteractionRange(GAP, 0) && build.clicks() == 1
                    && tasks.assigned(agent, worker), "Expected one dirt click in reach by the original builder");
            paid = age;
            Olympus.LOG.info("LAB_BANK_CLICK ticks={} feet={} used={} verified={}/{}", age,
                    local(p.blockPosition()), used, build.verified(), build.total());
        }
        check(used == (paid >= 0 ? 1 : 0) + (filled >= 0 ? 1 : 0)
                && used + p.getInventory().countItem(Items.DIRT) == DIRT, "Unaccounted dirt");
        check(level.getBlockState(GAP.north()).is(Blocks.GRASS_BLOCK), "Lost grass source");
        if (!state.is(Blocks.GRASS_BLOCK)) {
            check(!build.built() && build.verified() < build.total() && build.stats().paid() == 0
                    && build.due().getOrDefault("grass_block", 0) > 0, "Credited bare soil or air");
        }
        if (age < budget && (paid < 0 || age < paid + 3)) {
            if (age > 0 && age % 300 == 0) Olympus.LOG.info("LAB_BANK_PROGRESS ticks={} feet={} crew={} left={}",
                    age, local(p.blockPosition()), build.actions(), build.open(4));
            return false;
        }
        Olympus.LOG.info("LAB_RESULT case=wrenstepBank crater={} ticks={} arrived={} first={} claimed={} filled={} " +
                        "selected={} path={} downhill={} other={} paidAt={} used={} state={} verified={}/{} crew={} {}",
                competing, age, arrived, first, claimed, filled, selected, path, downhill, other, paid, used, state,
                build.verified(), build.total(), build.actions(), build.stats().line(ORIGIN));
        check(arrived >= 0 && selected >= arrived && path >= selected && downhill >= path && paid >= downhill
                && age >= paid + 3, "Missing handoff, worker descent or paid bank placement");
        check((state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)) && build.prefilled() == build.total() - 1
                && build.outstandingTemporary() == 0, "Bank repair or receipts did not hold");
        return true;
    }

    private void observe(EntityPlayerMPFake p, int age) {
        var feet = p.blockPosition();
        var child = (Skill) read(worker, "child");
        int previous = walks;
        walks = build.stats().spent(SiteStats.Use.WALK);
        if (arrived < 0 && p.onGround() && build.atSiteFloor(feet) && read(worker, "siteApproach") == null) {
            arrived = age;
            check(build.prefilled() == 3 && build.due().getOrDefault("grass_block", 0) == 1
                    && p.getInventory().countItem(Items.DIRT) == DIRT, "Expected one funded grass repair");
            check(!competing || (Craters.available(p.level()) || claimedHere(p)) && Farm.ready(p)
                    && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10 && Protection.permits(p, feet)
                    && feet.closerThan(CRATER, 48), "Crater unavailable at arrival");
            Olympus.LOG.info("LAB_BANK_ARRIVED ticks={} feet={} left={}", age, local(feet), build.open(4));
        }
        if (claimed < 0 && claimedHere(p)) {
            claimed = age;
            if (first == null) first = "crater";
            Olympus.LOG.info("LAB_BANK_CLAIM ticks={} feet={}", age, local(feet));
        }
        if (arrived < 0 || paid >= 0) return;
        var job = read(worker, "job");
        if (job != null && GAP.equals(read(job, "pos")) && !build.fetching() && tasks.assigned(agent, worker)) {
            if (selected < 0) {
                selected = age;
                if (first == null) first = "bank";
                check("dirt".equals(read(job, "item")), "Expected dirt for the open lawn");
                Olympus.LOG.info("LAB_BANK_JOB ticks={} feet={} item={}", age, local(feet), read(job, "item"));
            }
            if (path < 0 && child != null && (walks > previous || child instanceof ClickLook)) {
                path = age;
                var goal = (BlockPos) read(worker, "heading");
                Olympus.LOG.info("LAB_BANK_PATH ticks={} from={} to={} via={}", age, local(feet),
                        goal == null ? child.detail() : local(goal), child.skillName());
            }
            if (downhill < 0 && p.onGround() && feet.getY() <= ORIGIN.getY() + 9 && feet.getX() > ORIGIN.getX() + 18) {
                downhill = age;
                Olympus.LOG.info("LAB_BANK_DESCENT ticks={} feet={}", age, local(feet));
            }
        } else if (other == null && (job != null || child != null || !tasks.assigned(agent, worker))) {
            other = !tasks.assigned(agent, worker) ? "reassigned" : child != null ? child.skillName() : read(job, "kind").toString();
            if (first == null) first = other;
            Olympus.LOG.info("LAB_BANK_OTHER ticks={} feet={} task={} action={}", age, local(feet), other, worker.detail());
        }
    }

    private boolean claimedHere(EntityPlayerMPFake p) {
        return competing && Craters.view(p.level()).stream()
                .anyMatch(c -> c.cells.containsKey(CRATER) && p.getUUID().equals(c.worker));
    }

    private static String local(BlockPos pos) { return pos.subtract(ORIGIN).toShortString(); }

    // Test-only observation. No assignment, stance, path or sight is injected into the worker.
    private static Object read(Object owner, String field) {
        try {
            var value = owner.getClass().getDeclaredField(field);
            value.setAccessible(true);
            return value.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // Synthetic walkable terraces, one block per step. Keep the rally on grade and the east stance at (33,6,20).
    private static void terrace(ServerLevel level, int x) {
        int top = x >= 34 ? 4 : 14 - Math.clamp(Math.floorDiv(x - 15, 2), 0, 9);
        for (int z = 8; z <= 26; z++) {
            for (int y = top + 1; y <= 12; y++) level.setBlock(ORIGIN.offset(x, y, z), Blocks.AIR.defaultBlockState(), 18);
            for (int y = 12; y < top; y++) level.setBlock(ORIGIN.offset(x, y, z), Blocks.STONE.defaultBlockState(), 18);
            var pos = ORIGIN.offset(x, top, z);
            level.setBlock(pos, (pos.equals(CRATER) ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 18);
        }
    }

    private void setup(MinecraftServer server) {
        // ce938aedd7f6a5d3, the missing grass, its north neighbour and the capped dirt to the west.
        var cells = new short[37 * 26 * 29];
        Arrays.fill(cells, (short) -1);
        cells[(4 * 29 + 22) * 37 + 34] = 1;
        cells[(4 * 29 + 21) * 37 + 34] = 1;
        cells[(4 * 29 + 22) * 37 + 33] = 2;
        cells[(5 * 29 + 22) * 37 + 33] = 1;
        var model = new SchematicFile.Model("schem", 37, 26, 29,
                List.of("minecraft:air", "minecraft:grass_block[snowy=false]", "minecraft:dirt"), cells, 4, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1).withSections(null, 13);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-EastBank.schem", model, recipes, Map.of(),
                (x, y, z) -> y == 3 && (x == 34 && z == 21 || (x == 33 || x == 34) && z == 22)
                        ? Blocks.STONE.defaultBlockState() : null);
        check(plan.targets.size() == 4 && plan.report.unsupported() == 0 && plan.report.impossible() == 0
                && plan.temps.isEmpty(), "Incomplete or unsupported bank");
        var done = new BitSet();
        for (var target : plan.targets) {
            var pos = ORIGIN.offset(target.x(), target.y(), target.z());
            server.overworld().setBlock(pos, plan.state(target), 18);
        }
        done.set(0, plan.targets.size());
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                37, 26, 29, plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
        build = new SchematicBuild(plan, ORIGIN, List.of(agent), tasks, new SchematicArchive(Path.of("bank-probe.json")), recipes, receipt);
        tasks.claims().reserveYard(build, build.area());
    }
}
