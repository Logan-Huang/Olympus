package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable graded yard. -PlabCase=walk supplies a destination. -PlabCase=gap removes the first tread. */
public final class GradedPatientProbe implements SiteLab {
    private static final float HP = 2.84f;
    private static final BlockPos ORIGIN = new BlockPos(118, 94, 106);
    private static final BlockPos RALLY = ORIGIN.offset(18, 13, 14);
    private static final BlockPos FLOOR = RALLY.above(), START = FLOOR.north(4).above(3);
    private static final BlockPos GAP = START.south().below(2);
    private final boolean manual = "walk".equals(System.getProperty("olympus.test.labCase"));
    private final boolean gap = "gap".equals(System.getProperty("olympus.test.labCase"));
    private final Agent patient = new Agent("Ares", "Ares");
    private final Map<BlockPos, BlockState> yard = new HashMap<>();
    private List<ItemStack> pack;
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private SchematicBuild site;
    private Reflexes reflexes;
    private Map<Agent, ?> states;
    private Walk control, observed;
    private int age = -1, damage, drops, jumps, stable, active, elapsed, checks, late, lastGain, deadline;
    private double farthest;
    private boolean dispatched, walked;

    @Override public int limit() { return 3200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (age < 0) {
            command.accept("spawn Ares");
            age = 0;
            return false;
        }
        if (p == null) {
            if (!SiteStage.here(server, List.of(patient))) return false;
            command.accept("mode Ares manual");
            stage(server);
        }
        if (++age < 10) return false;
        if (age == 10) {
            start();
            if (!manual) command.accept("mode Ares civilization");
            return false;
        }
        verify(server);
        String response = reflexes.state(patient);
        if (active == 0 && response.isEmpty() && age < 30) return false;
        check(response.startsWith("survival RECOVER") && reflexes.requestsFood(patient) == !manual,
                "Wrong recovery mode " + response + " requestsFood=" + reflexes.requestsFood(patient));
        active++;
        farthest = Math.max(farthest, p.position().distanceTo(Vec3.atBottomCenterOf(START)));
        if (manual) walk();
        else observe();

        boolean arrived = p.onGround() && p.blockPosition().equals(FLOOR) && p.getY() == FLOOR.getY()
                && p.getDeltaMovement().horizontalDistance() < .025 && site.atSiteFloor(p.blockPosition())
                && Sight.sees(p, RALLY) && p.level().getBlockState(RALLY).is(Blocks.STONE_BRICKS);
        stable = arrived && (manual ? walked : dispatched) ? stable + 1 : 0;
        if (stable < 5 && active < 1600) return false;
        unchanged();
        Olympus.LOG.info("LAB_RESULT scene=gradedPatient manual={} active={} elapsed={} decisions={} late={} "
                        + "lastGain={} targetWalk={} controlSuccess={} stable={} farthest={} feet={} grounded={} state={} hp={} "
                        + "food={} coal=8 planks=10 sticks=14 unchanged=true gap={}",
                manual, active, elapsed, checks, late, lastGain, dispatched, walked, stable, farthest, p.position(),
                p.onGround(), response, p.getHealth(), p.getFoodData().getFoodLevel(), gap);
        if (control != null) control.stop(p);
        tasks.claims().releaseYard(site);
        if (!manual && !dispatched) {
            check(observed == null && lastGain == 0 && farthest < .01,
                    "Another route or immediate walk failure, lastGain=" + lastGain + " farthest=" + farthest);
            check(elapsed >= 1200 && late >= 2, "Insufficient recovery decisions, elapsed=" + elapsed + " late=" + late);
            if (gap) return true;
            throw new AssertionError("No graded floor dispatch after " + checks + " decisions, lastGain=" + lastGain
                    + " feet=" + p.position() + " state=" + response);
        }
        check(stable >= 5, "No supported dry arrival at " + FLOOR + " from " + START + " feet=" + p.position());
        return true;
    }

    private void walk() {
        if (walked) return;
        if (control == null) control = Walk.toSafety(p, site.arrival(START), .45);
        var result = control.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        control.stop(p);
        check(result == Skill.Outcome.SUCCESS, "Control route failed at " + p.position() + " " + control.detail());
        control = null;
        walked = true;
    }

    /** Read deadlines after ordinary RECOVER ticks, including decisions with no surviving walk. */
    private void observe() {
        var state = states.get(patient);
        RecoverySearch search = field(state.getClass(), state, "search");
        int now = field(state.getClass(), state, "now");
        RecoveryProgress progress = field(RecoverySearch.class, search, "progress");
        elapsed = field(RecoveryProgress.class, progress, "elapsed");
        int next = field(RecoverySearch.class, search, "nextWalk");
        lastGain = field(RecoverySearch.class, search, "lastGain");
        Skill action = field(RecoverySearch.class, search, "action");
        check(field(RecoverySearch.class, search, "helper") == null, "Unexpected helper");
        // Even a walk that failed on its first tick would have stamped lastGain.
        if (gap) check(lastGain == 0 && !(action instanceof Walk) && field(RecoverySearch.class, search, "graded") == null,
                "Dispatched over missing tread at search=" + elapsed + " gain=" + lastGain + " action=" + search.detail());
        if (next != deadline && (next == now + 90 || next == now + 600)) {
            checks++;
            if (elapsed >= 1200) {
                if (gap) verifyTreads();
                late++;
            }
            Olympus.LOG.info("LAB_PROGRESS scene=gradedPatient search={} now={} next={} lastGain={} action={} feet={}",
                    elapsed, now, next, lastGain, search.detail(), p.position());
        }
        deadline = next;
        if (action instanceof Walk route && route != observed) {
            observed = route;
            Vec3 goal = field(Walk.class, route, "goal");
            dispatched |= BlockPos.containing(goal).equals(FLOOR);
            Olympus.LOG.info("LAB_PROGRESS scene=gradedPatient search={} goal={} action={}", elapsed, goal, search.detail());
        }
    }

    private void stage(MinecraftServer server) {
        p = SiteStage.player(server, patient);
        tasks = StockProbe.tasks();
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.storage().entries().isEmpty() && tasks.claims().sites().isEmpty()
                && tasks.settlement.completed().isEmpty() && p.getInventory().isEmpty(), "Expected empty disposable SiteLab");
        server.tickRateManager().setTickRate(100);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        level.getChunkAt(START);
        AgentManager manager = field(Olympus.class, null, "manager");
        reflexes = field(AgentManager.class, manager, "reflexes");
        states = field(Reflexes.class, reflexes, "states");
        var plan = room();
        // The commission owner is absent. The only resident has no assigned work or helper.
        site = new SchematicBuild(plan, ORIGIN, List.of(new Agent("Atlas", "Atlas")), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        for (var t : plan.targets) if (!t.item().equals("spruce_log")) {
            var at = site.at(t);
            if (gap && at.equals(GAP)) continue;
            level.setBlock(at, gap && at.equals(GAP.below()) ? Blocks.MAGMA_BLOCK.defaultBlockState() : plan.state(t), 2 | 16);
        }
        for (var at : BlockPos.betweenClosed(RALLY.offset(-2, 0, -5), RALLY.offset(2, 7, 1)))
            yard.put(at.immutable(), level.getBlockState(at));
        SiteStage.put(p, START);
    }

    /** Wrenstep's grade and relative positions, with explicit dry steps under a stair cap. */
    private static SchematicPlan room() {
        var cells = new short[37 * 29 * 26];
        int blocks = 0;
        for (int z = -5; z <= 1; z++) for (int x = -2; x <= 2; x++) {
            int base = (13 * 29 + 14 + z) * 37 + 18 + x;
            for (int y = 0; y <= 7; y++) {
                if (y == 0) cells[base] = 1;
                else if (y <= Math.min(3, -z - 1) || z == -4 && Math.abs(x) == 2 && y < 7)
                    cells[base + y * 37 * 29] = 2;
                else if (z == -4 && y == 7) cells[base + y * 37 * 29] = 3;
                else if (x == 2 && z == 1 && y == 1) cells[base + y * 37 * 29] = 4; // Still owed.
                else continue;
                blocks++;
            }
        }
        var model = new SchematicFile.Model("schem", 37, 26, 29, List.of("minecraft:air", "minecraft:stone_bricks",
                "minecraft:cobbled_deepslate", "minecraft:cobbled_deepslate_stairs[facing=north,half=top]",
                "minecraft:spruce_log"), cells, blocks, 0, 0, 0, 1).withSections(null, 13);
        return SchematicPlan.analyze("Studio-Site-Patient.schem", model, List.of(), Map.of());
    }

    private void verifyTreads() {
        for (int i = 1; i <= 4; i++) {
            var step = START.south(i).below(Math.min(3, i));
            var hit = Sight.soil(p, Vec3.atBottomCenterOf(step).add(0, -.005, i == 4 ? 0 : .35));
            if (gap && step.below().equals(GAP)) {
                // Look through the empty tread at the exposed magma two blocks below the starting feet.
                var below = Sight.soil(p, Vec3.atBottomCenterOf(GAP).add(0, -.005, .35));
                check(hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(GAP).isAir()
                        && Protection.canWalk(p, step) && Protection.canWalk(p, GAP) && Protection.canWalk(p, GAP.below())
                        && Sight.hits(below, GAP.below()) && below.getDirection() == Direction.UP
                        && p.level().getBlockState(GAP.below()).is(Blocks.MAGMA_BLOCK),
                        "Expected a visible unprotected gap above magma at " + GAP + " from " + p.position());
                continue;
            }
            check(Protection.canWalk(p, step) && Sight.hits(hit, step.below()) && hit.getDirection() == Direction.UP,
                    "Missing permitted first-hit tread " + step + " from " + p.position());
        }
        if (gap) Olympus.LOG.info("LAB_PROGRESS scene=gradedPatient search={} gap={} magma={} floorSeen=true",
                elapsed, GAP, GAP.below());
    }

    private void start() {
        check(p.onGround() && p.blockPosition().equals(START) && site.rally().equals(RALLY)
                && RALLY.equals(tasks.claims().meetingPoint()) && site.arrival(START).equals(FLOOR)
                && !site.atSiteFloor(START) && site.atSiteFloor(FLOOR) && tasks.claims().inYard(START)
                && Sight.sees(p, START.below()) && Sight.hits(Sight.ray(p, p.getEyePosition().add(0, 6, 0)), START.above(3)),
                "Missing graded start, support or stair cap");
        verifyTreads();
        var stock = List.of(Items.COAL, Items.OAK_PLANKS, Items.STICK, Items.STONE, Items.COBBLESTONE,
                Items.COBBLED_DEEPSLATE, Items.GRANITE, Items.DIORITE, Items.ANDESITE, Items.DIRT,
                Items.GRAVEL, Items.SAND, Items.SANDSTONE, Items.RED_SAND, Items.RAW_IRON, Items.RAW_COPPER,
                Items.RAW_GOLD, Items.FLINT, Items.BONE, Items.STRING, Items.QUARTZ, Items.REDSTONE, Items.LAPIS_LAZULI,
                Items.AMETHYST_SHARD, Items.IRON_INGOT, Items.COPPER_INGOT, Items.GOLD_INGOT, Items.IRON_NUGGET,
                Items.CLAY_BALL, Items.BRICK, Items.GLASS, Items.STONE_BRICKS, Items.BLACKSTONE, Items.TUFF, Items.CALCITE);
        for (int i = 0; i < stock.size(); i++)
            p.getInventory().setItem(i, new ItemStack(stock.get(i), i == 0 ? 8 : i == 1 ? 10 : i == 2 ? 14 : 1));
        pack = RecoveryPack.inventory(p).stream().map(ItemStack::copy).toList();
        p.setHealth(HP);
        p.getFoodData().setFoodLevel(7);
        p.getFoodData().setSaturation(0);
        damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        drops = p.getStats().getValue(Stats.CUSTOM, Stats.DROP);
        jumps = p.getStats().getValue(Stats.CUSTOM, Stats.JUMP);
        Olympus.LOG.info("LAB_PROGRESS scene=gradedPatient manual={} start={} floor={} witnessed=true crewApproach={} {}",
                manual, START, FLOOR, tasks.claims().crewApproach(START), CaveAscent.landingView(p));
    }

    private void verify(MinecraftServer server) {
        if (gap) check(p.onGround() && p.blockPosition().equals(START) && p.getY() == START.getY()
                && p.getBoundingBox().maxZ < GAP.getZ() && p.fallDistance == 0,
                "Left safe footing beside the gap at " + p.position());
        check(SiteStage.player(server, patient) == p && p.isAlive() && Survival.allowed(patient, p)
                && server.getPlayerList().getPlayerCount() == 1 && tasks.activeCount() == 0
                && site.active() && !site.working(patient) && !site.volunteers(patient) && tasks.claims().sites().contains(site)
                && Math.floorMod(p.level().getOverworldClockTime(), 24000) < 12000, "Lost isolated daylight recovery");
        check(p.getHealth() == HP && p.getFoodData().getFoodLevel() == 7 && !p.isInLiquid() && !p.isOnFire() && !p.isSprinting()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                && p.getStats().getValue(Stats.CUSTOM, Stats.DROP) == drops
                && p.getStats().getValue(Stats.CUSTOM, Stats.JUMP) == jumps
                && p.getY() >= FLOOR.getY() && p.getY() <= START.getY(), "Unsafe recovery at " + p.position());
        check(p.getInventory().getFreeSlot() == 35 && RecoveryPack.unchanged(pack, RecoveryPack.inventory(p))
                && p.containerMenu == p.inventoryMenu && p.containerMenu.getCarried().isEmpty(), "Changed cargo or menu");
        if (age % 40 == 0) unchanged();
    }

    private void unchanged() {
        yard.forEach((at, state) -> check(p.level().getBlockState(at).equals(state), "Altered yard at " + at));
    }
}
