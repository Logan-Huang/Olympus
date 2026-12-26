package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Follow the first ordinary site errand across a channel, through its actual return or failure. */
public final class MossChannelProbe implements SiteLab {
    private static final Agent WORKER = new Agent("Demeter", "Demeter"), WITNESS = new Agent("Atlas", "Atlas");
    private static final List<Agent> RESIDENTS = List.of(WORKER, WITNESS);
    private static final String MOSS = "moss_block", WALL = "mossy_cobblestone", SHRUB = "flowering_azalea";
    private static final Map<String, Integer> BILL = Map.of(WALL, 33, SHRUB, 1), KIT = Map.of("cobblestone", 33);
    private static final BlockPos SITE = new BlockPos(160, SiteStage.FLOOR, 232), START = SITE.east(3).north(2);
    private static final int NEAR = 34, FAR = 39, RISE = 56, END = 168;
    private static final BlockPos BED = START.north(152).above();
    private static final List<BlockPos> PATCH = BlockPos.betweenClosedStream(BED.west(4).north(3), BED.east(4).south(2))
            .map(BlockPos::immutable).toList();
    private final String scene = System.getProperty("olympus.test.labCase", "open");
    private final boolean sealed = scene.equals("sealed");
    private Tasks tasks;
    private SchematicBuild site;
    private Skill job;
    private SiteErrand request;
    private MaterialTrip trip;
    private BlockPos home, cutting;
    private Walk walk;
    private int setup, age, selected, wetOut, landed, faced, stepped, up, seen, mined, picked, turn, wetBack, homeBank;
    private int walks, back, lowestAir = 300;

    // A witnessed direct lead suspends ordinary no-sighting patience. Let the sealed
    // control observe the actual trip outcome, even at the non-wide 120,000 tick cap.
    private int budget() { return sealed ? 121_000 : 7500; }
    @Override public int limit() { return budget() + 1500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(server.overworld().getSeed() == 20261217L && (sealed || scene.equals("open")), "Expected flat SiteLab open or sealed");
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            tasks = StockProbe.tasks();
            RESIDENTS.forEach(a -> command.accept("spawn " + a.alias()));
            return false;
        }
        if (site != null) return observe(server);
        if (!SiteStage.here(server, RESIDENTS)) return false;
        if (++setup == 1) for (var a : RESIDENTS) {
            command.accept("mode " + a.alias() + " manual");
            command.accept("combat " + a.alias() + " false");
            SiteStage.kit(player(server, a), a == WORKER ? KIT : Map.of());
        }
        if (setup <= END) row(server.overworld(), setup);
        if (setup == END) {
            SiteStage.put(player(server, WORKER), START);
            SiteStage.put(player(server, WITNESS), BED.above().east(13));
        }
        if (setup < END + 120 || setup % 20 != 0) return false;
        var witness = player(server, WITNESS);
        var claims = tasks.claims();
        var report = claims.vision.forage.lead(MOSS, START.getX(), START.getZ(), START.getX(), START.getZ(),
                MaterialTrip.KNOWN, server.getTickCount());
        var recipes = SchematicRecipes.capture(server);
        var routes = tasks.routes(recipes);
        if (report == null || !routes.source(MOSS)) {
            check(setup < 1100, "No natural bed report or source unlock " + report);
            return false;
        }
        var p = player(server, WORKER);
        check(bed(report) && Sight.hits(Sight.ray(witness, Vec3.atBottomCenterOf(BED).add(0, .999, 0)), BED)
                && p.blockPosition().equals(START) && SchematicSupply.fieldReady(p) && SchematicSupply.held(p).equals(KIT)
                && tasks.activeCount() == 0 && tasks.storage().entries().isEmpty() && claims.sites().isEmpty(),
                "Bad start " + report + " " + p.position());
        var blocks = new HashMap<BlockPos, String>();
        for (int i = 0; i < 33; i++) blocks.put(new BlockPos(i % 4, i / 16, i / 4 % 4), "minecraft:" + WALL);
        blocks.put(BlockPos.ZERO.east(4), "minecraft:" + SHRUB);
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("MossChannel", 5, 3, 4, blocks));
        site = new SchematicBuild(plan, SITE, List.of(WORKER), tasks, new SchematicArchive(Path.of("moss-channel.json")), recipes, null);
        claims.reserveYard(site, site.area());
        for (var at : PATCH) check(Protection.permits(witness, at) && !claims.inYard(at) && !claims.building(at)
                && !claims.nearSettlement(at) && !claims.inUse(witness, at), "Excluded bed " + at);
        var price = SchematicMaterials.plan(site.due(), KIT, routes);
        check(site.due().equals(BILL) && price.gather().getOrDefault(MOSS, 0) == 33, "Incorrect price " + price.gather());
        Olympus.LOG.info("LAB_CHANNEL_START case={} worker={} witness={} report={} gather={}",
                scene, p.position(), witness.position(), report, price.gather());
        job = site.member(WORKER);
        tasks.start(WORKER, p, UUID.randomUUID(), job, site::finished);
        return false;
    }

    // Disposable setup only. Still water three deep between two flush grass banks.
    // One step east of the centre line leads up to the two-high shelf. All four edges
    // of the shelf otherwise have the same rise, even if the scout circles the bed.
    private void row(ServerLevel level, int north) {
        var line = START.north(north);
        if (north >= NEAR && north <= FAR) {
            for (int x = -32; x <= 32; x++) for (int depth = 1; depth <= 3; depth++)
                level.setBlock(line.east(x).below(depth), Blocks.WATER.defaultBlockState(), 2);
        } else if (north >= RISE) {
            for (int x = -16; x <= 16; x++) {
                var base = line.east(x);
                level.setBlock(base, Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(base.above(), (PATCH.contains(base.above()) ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
            }
        } else if (!sealed && north >= RISE - 3) {
            for (int x = 1; x <= 3; x++) level.setBlock(line.east(x), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        }
    }

    private static boolean bed(ForageMap.Patch lead) {
        return MOSS.equals(lead.item()) && PATCH.contains(new BlockPos(lead.x(), lead.y(), lead.z()));
    }

    private boolean observe(MinecraftServer server) {
        age++;
        var p = player(server, WORKER);
        check(p != null && p.isAlive() && Survival.allowed(WORKER, p), "Lost worker " + summary());
        var stats = p.getStats();
        var pack = p.getInventory();
        lowestAir = Math.min(lowestAir, p.getAirSupply());
        check(lowestAir >= SwimPlan.SAFE_FLOOR && stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0,
                "Unsafe trip " + p.position() + " " + summary());
        check(site.due().equals(BILL) && site.stats().paid() == 0 && site.verified() == 0
                && pack.countItem(Items.COBBLESTONE) == 33 && pack.countItem(Items.MOSSY_COBBLESTONE) == 0
                && pack.countItem(Items.FLOWERING_AZALEA) == 0 && stats.getValue(Stats.ITEM_USED, Items.BONE_MEAL) == 0
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.FLOWERING_AZALEA) == 0, "Premature payment " + summary());
        Skill work = field(job.getClass(), job, "child");
        if (request == null && work instanceof SiteErrand e) {
            Olympus.LOG.info("LAB_CHANNEL_REQUEST tick={} feet={} load={}", age, p.position(), e.load());
            check(e.load().work() == SupplyPlan.Work.GATHER && e.load().quick() && MOSS.equals(e.load().item()),
                    "Unexpected first errand " + e.load());
            request = e;
        }
        Skill child = work instanceof SiteErrand e ? field(SiteErrand.class, e, "child") : work;
        if (child instanceof MaterialTrip active) {
            if (trip == null) {
                home = field(MaterialTrip.class, active, "home");
                int due = field(MaterialTrip.class, active, "due");
                check(request != null && work == request && MOSS.equals(active.item()) && due == request.load().count()
                        && !active.homebound(), "Unexpected search " + active.detail() + " due=" + due + " parent=" + work);
                trip = active;
            }
            check(child == trip && work == request, "Replaced first trip " + summary());
            track(p);
        }
        int cuts = stats.getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK);
        int got = stats.getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK);
        if (cuts != mined || got != picked) {
            Olympus.LOG.info("LAB_CHANNEL_DROP tick={} at={} feet={} mined={} picked={} debt={}",
                    age, cutting, p.position(), cuts, got, cuts - got);
            check(!sealed && seen > 0 && up > 0 && cutting != null && got <= cuts && cuts <= request.load().count()
                    && p.blockPosition().closerThan(BED, 10) && (cuts == mined || p.level().isEmptyBlock(cutting)),
                    "Unwitnessed cut or pickup " + summary());
            mined = cuts;
            picked = got;
        }
        check(pack.countItem(Items.MOSS_BLOCK) == picked, "Unbalanced moss inventory " + summary());
        if (request != null && work != request) return finish(p, work);
        check(tasks.assigned(WORKER, job) && (trip != null || age < 600) && age < budget(),
                "Unfinished worker " + job.detail() + " feet=" + p.position() + " " + summary());
        return false;
    }

    private void track(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        int north = START.getZ() - feet.getZ(), x = feet.getX() - START.getX();
        boolean dry = p.onGround() && !p.isInLiquid();
        ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
        if (lead != null && selected == 0) {
            check(bed(lead) && lead.distance(feet.getX(), feet.getZ()) > Sight.VIEW, "Missing distant direct lead " + lead);
            selected = age;
            Olympus.LOG.info("LAB_CHANNEL_LEAD tick={} home={} feet={} report={}", age, home, feet, lead);
        }
        if (trip.homebound() && turn == 0) {
            turn = age;
            Olympus.LOG.info("LAB_CHANNEL_TURN tick={} feet={} called={} trip={} {}", age, feet, request.called(), trip.detail(), summary());
        }
        if (north >= NEAR && north <= FAR && p.isInWater()) {
            if (turn == 0) wetOut++;
            else wetBack++;
        }
        if (dry && turn == 0 && north > FAR) {
            if (landed == 0) landed = age;
            if (north < RISE && faced == 0 && Math.abs(x) <= 16
                    && Sight.sees(p, START.north(RISE).east(x).above())) faced = age;
            if (stepped == 0 && feet.getY() == START.getY() + 1 && x >= 0 && x <= 4 && north >= RISE - 4 && north <= RISE)
                stepped = age;
            if (up == 0 && feet.getY() == START.getY() + 2 && north >= RISE) up = age;
        }
        if (dry && turn > 0 && wetBack > 0 && north < NEAR && homeBank == 0) homeBank = age;
        Skill action = field(MaterialTrip.class, trip, "child");
        OutcropSight.Find target = field(MaterialTrip.class, trip, "target");
        if (target != null) {
            check(PATCH.contains(target.pos()) && target.state().is(Blocks.MOSS_BLOCK), "Unexpected sight " + target);
            if (seen == 0) {
                seen = age;
                Olympus.LOG.info("LAB_CHANNEL_SIGHT tick={} feet={} at={} report={} {}", age, feet, target.pos(), lead, summary());
            }
            if (action instanceof FieldCut) cutting = target.pos();
        }
        if (action instanceof Walk next && next != walk) {
            walk = next;
            if (turn != 0) back++;
            if (++walks <= 36 || walks % 20 == 0) {
                Vec3 goal = field(Walk.class, next, "goal");
                Object step = field(MaterialTrip.class, trip, "step");
                int stalls = field(MaterialTrip.class, trip, "stalls");
                Olympus.LOG.info("LAB_CHANNEL_LEG tick={} step={} feet={} goal={} stalls={} {}", age, step, feet, goal, stalls, summary());
            }
        }
    }

    private boolean finish(EntityPlayerMPFake p, Skill next) {
        Olympus.LOG.info("LAB_CHANNEL_RESULT case={} tick={} feet={} worked={} brought={} called={} next={} trip={} {}",
                scene, age, p.position(), request.worked(), request.brought(p), request.called(),
                next == null ? "none" : next.skillName(), trip == null ? "none" : trip.detail(), summary());
        check(trip != null && selected > 0 && wetOut > 0 && landed > selected && turn > landed && back > 0,
                "No physical direct search and return attempt " + summary());
        // The near edge of the bed can come into view during a jump or from the step itself.
        check(seen == 0 || seen >= landed, "Bed in view before landing " + summary());
        if (sealed) {
            check(faced > 0 && stepped == 0 && up == 0 && mined == 0 && picked == 0
                    && !request.worked() && request.brought(p) == 0 && !request.called()
                    && (trip.detail().startsWith("returned without moss_block") || trip.detail().equals("return route blocked without moss_block")),
                    "Missing sealed approach or false delivery " + summary());
        } else {
            check(stepped >= landed && up >= stepped && seen > 0, "Open approach failed " + summary());
            check(mined > 0, "No harvest after approach " + summary());
            check(picked == mined
                    && (picked == request.load().count() || request.called() && picked >= SupplyPlan.FEW),
                    "Unpaid or incomplete load " + summary());
            check(wetBack > 0 && homeBank > turn && p.onGround() && !p.isInLiquid() && home.distSqr(p.blockPosition()) <= 9
                    && request.worked() && request.brought(p) == picked, "Loaded BACK failed " + summary());
        }
        return true;
    }

    private String summary() {
        return "selected=" + selected + " wetOut=" + wetOut + " landed=" + landed + " faced=" + faced + " stepped=" + stepped
                + " up=" + up + " seen=" + seen + " mined=" + mined + " picked=" + picked + " turn=" + turn
                + " back=" + back + " wetBack=" + wetBack + " homeBank=" + homeBank + " minAir=" + lowestAir;
    }
}
