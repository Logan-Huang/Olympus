package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** One ordinary quick moss errand through the first paid block of a 33-block order. */
public final class BulkMossProbe implements SiteLab {
    private static final Agent WORKER = new Agent("Demeter", "Demeter");
    private static final String MOSS = "moss_block", WALL = "mossy_cobblestone", SHRUB = "flowering_azalea";
    private static final BlockPos SITE = new BlockPos(120, SiteStage.FLOOR, 104), START = SITE.east().north(6);
    private static final BlockPos BED = START.north(13).below(), FLOWER = SITE.east(4);
    private static final List<BlockPos> PATCH = BlockPos.betweenClosedStream(BED.west(4).north(3), BED.east(4).south(2))
            .map(BlockPos::immutable).toList();
    private static final Map<String, Integer> KIT = Map.of("cobblestone", 33), BILL = Map.of(WALL, 33, SHRUB, 1);
    private Tasks tasks;
    private SchematicBuild build;
    private Skill worker;
    private SiteErrand request;
    private MaterialTrip trip;
    private BlockPos home, cutting;
    private int settle, age, requested, started, sight, approach, firstCut, lastCut, mined, picked, peakDebt;
    private int turn, carried, returned, handoff, made;
    private int gridMoss, gridRock;

    @Override public int limit() { return 5000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn " + WORKER.alias());
            return false;
        }
        var p = player(server, WORKER);
        if (build != null) return observe(p);
        if (p == null || !p.onGround()) return false;
        if (++settle == 1) {
            command.accept("mode " + WORKER.alias() + " manual");
            command.accept("combat " + WORKER.alias() + " false");
            SiteStage.put(p, START);
            SiteStage.kit(p, KIT);
            var level = server.overworld();
            for (var at : PATCH) {
                level.getChunkAt(at);
                check(level.isEmptyBlock(at.above()) && level.getBlockState(at).is(Blocks.GRASS_BLOCK)
                        && level.setBlockAndUpdate(at, Blocks.MOSS_BLOCK.defaultBlockState()), "Invalid moss bed " + at);
            }
            return false;
        }
        // A level worker's normal seven-degree survey sees the exposed top about 13 blocks away.
        // Wait for background discovery and pricing. Never send a position to the job or the map.
        if (settle < 120 || settle % 20 != 0) return false;
        var lead = tasks.claims().vision.forage.lead(MOSS, START.getX(), START.getZ(), START.getX(), START.getZ(),
                Sight.VIEW, server.getTickCount());
        if (lead == null) {
            check(settle < 800, "No natural moss sighting before dispatch at " + p.position());
            return false;
        }
        var recipes = SchematicRecipes.capture(server);
        var routes = tasks.routes(recipes);
        if (!routes.source(MOSS)) {
            check(settle < 800, "Moss still closed after discovery " + lead);
            return false;
        }
        check(lead.item().equals(MOSS) && PATCH.contains(new BlockPos(lead.x(), lead.y(), lead.z()))
                && Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(BED).add(0, .999, 0)), BED), "Wrong or hidden lead " + lead);
        var blocks = new HashMap<BlockPos, String>();
        // Sixteen ground faces, a second course and a cap. The shrub has its own grass support.
        for (int i = 0; i < 33; i++) blocks.put(new BlockPos(i % 4, i / 16, i / 4 % 4), "minecraft:" + WALL);
        blocks.put(FLOWER.subtract(SITE), "minecraft:" + SHRUB);
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("BulkMoss", 5, 3, 4, blocks));
        build = new SchematicBuild(plan, SITE, List.of(WORKER), tasks, new SchematicArchive(Path.of("bulk-moss.json")), recipes, null);
        var claims = tasks.claims();
        check(tasks.activeCount() == 0 && claims.sites().isEmpty() && tasks.storage().entries().isEmpty()
                && p.blockPosition().equals(START) && SchematicSupply.fieldReady(p) && SchematicSupply.held(p).equals(KIT)
                && build.due().equals(BILL) && build.verified() == 0 && build.total() == 34
                && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Bad moss setup " + plan.report);
        claims.reserveYard(build, build.area());
        for (var at : PATCH) check(!claims.nearSettlement(at) && !claims.inYard(at) && !claims.building(at)
                && Protection.permits(p, at), "Excluded source " + at);
        var price = SchematicMaterials.plan(BILL, KIT, routes);
        Olympus.LOG.info("LAB_BULK_START at={} lead={} bill={} gather={} shut={}", p.position(), lead, build.due(), price.gather(), price.shut());
        worker = build.member(WORKER);
        survey(p);
        tasks.start(WORKER, p, UUID.randomUUID(), worker, build::finished);
        return false;
    }

    // A fresh site can select a direct PLACE fetch during the 20 ticks following a failed
    // room search. Start like a surveyed site, with a real view of an opening for each item.
    private void survey(EntityPlayerMPFake p) {
        try {
            var pump = SchematicBuild.class.getDeclaredMethod("pump", EntityPlayerMPFake.class);
            pump.setAccessible(true);
            pump.invoke(build, p);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not survey the masonry plot", e);
        }
        SchematicSight view = field(SchematicBuild.class, build, "sight");
        for (var at : List.of(SITE.east(), FLOWER)) {
            view.glance(p, at);
            var ray = Sight.ray(p, Vec3.atCenterOf(at));
            check(ray != null && ray.getType() == HitResult.Type.MISS && view.known(at)
                    && p.level().isEmptyBlock(at), "Cannot see open cell " + at + " from " + p.position());
        }
        check(build.verified() == 0 && build.due().equals(BILL), "Unexpected survey credit");
        Olympus.LOG.info("LAB_BULK_SURVEY feet={} wall={} shrub={} due={}", p.blockPosition(), SITE.east(), FLOWER, build.due());
    }

    private void watchTrip(EntityPlayerMPFake p) {
        Skill child = field(worker.getClass(), worker, "child");
        if (child instanceof SiteErrand e && e.load().work() == SupplyPlan.Work.GATHER && e != request) {
            var load = e.load();
            Olympus.LOG.info("LAB_BULK_REQUEST tick={} load={} feet={} due={}", age, load, p.blockPosition(), build.due());
            check(request == null && load.quick() && MOSS.equals(load.item()) && (load.count() == 7 || load.count() == 8),
                    "Expected one quick masonry load, got " + load + " " + summary());
            request = e;
            requested = age;
        }
        Skill step = child instanceof SiteErrand e ? field(SiteErrand.class, e, "child") : child;
        if (step instanceof MaterialTrip active && active.item().equals(MOSS)) {
            if (trip == null) {
                int due = field(MaterialTrip.class, active, "due");
                home = field(MaterialTrip.class, active, "home");
                int next = field(worker.getClass(), worker, "nextErrand");
                Olympus.LOG.info("LAB_BULK_FIELD tick={} due={} home={} heading={} parent={} errandWait={} job={}",
                        age, due, home, active.heading(), child.getClass().getSimpleName(),
                        Math.max(0, next - p.level().getServer().getTickCount()), child.detail());
                check(child == request && due == request.load().count() && build.away(home) <= 10, "Missing quick handoff");
                trip = active;
                started = age;
            }
            check(active == trip && child == request, "Replaced first search " + summary());
            OutcropSight.Find find = field(MaterialTrip.class, trip, "target");
            Skill action = field(MaterialTrip.class, trip, "child");
            if (find != null && sight == 0) {
                sight = age;
                Olympus.LOG.info("LAB_BULK_SIGHT tick={} at={} feet={} range={}", age, find.pos(), p.position(), p.getEyePosition().distanceTo(find.point()));
                check(PATCH.contains(find.pos()) && find.state().is(Blocks.MOSS_BLOCK), "Wrong target " + find);
            }
            if (find != null && action instanceof Walk && approach == 0 && !trip.homebound()) {
                approach = age;
                Olympus.LOG.info("LAB_BULK_APPROACH tick={} feet={} target={}", age, p.position(), find.pos());
            }
            if (action instanceof FieldCut && find != null && !find.pos().equals(cutting)) {
                cutting = find.pos();
                Olympus.LOG.info("LAB_BULK_SWING tick={} target={} feet={} horizontal={} reach={} pending={}",
                        age, cutting, p.position(), Vec3.atCenterOf(cutting).subtract(p.position()).horizontalDistance(),
                        p.getEyePosition().distanceTo(find.point()), mined - picked);
            }
            if (trip.homebound() && turn == 0) {
                turn = age;
                carried = p.getInventory().countItem(Items.MOSS_BLOCK);
                Olympus.LOG.info("LAB_BULK_TURN tick={} feet={} called={} detail={} {}", age, p.position(), request.called(), trip.detail(), summary());
                check(home.distSqr(p.blockPosition()) > 9, "No walk back from moss bed");
            }
        }
        if (request == null || handoff != 0) return;
        if (turn > 0 && returned == 0 && picked > 0 && p.onGround() && home.distSqr(p.blockPosition()) <= 9
                && p.getInventory().countItem(Items.MOSS_BLOCK) == picked) {
            returned = age;
            Olympus.LOG.info("LAB_BULK_HOME tick={} feet={} home={} pack={}", age, p.position(), home, SchematicSupply.held(p));
        }
        if (child != request) {
            Olympus.LOG.info("LAB_BULK_HANDOFF tick={} worked={} brought={} detail={} {}", age, request.worked(), request.brought(p), request.detail(), summary());
            check(returned > 0 && carried > 0 && request.worked() && request.brought(p) == picked && picked == mined && picked <= request.load().count()
                    && (picked == request.load().count() || request.called() && picked >= SupplyPlan.FEW), "Incomplete moss return " + summary());
            handoff = age;
        }
    }

    private void watchDrops(EntityPlayerMPFake p) {
        var stats = p.getStats();
        int cuts = stats.getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK), got = stats.getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK);
        if (cuts == mined && got == picked && !(cuts > got && age == lastCut + 16)) return;
        check(trip != null && cutting != null && got <= cuts && (got == picked || p.blockPosition().closerThan(BED, 9)),
                "Pickup outside the observed bed " + summary());
        if (cuts != mined) {
            lastCut = age;
            if (firstCut == 0) firstCut = age;
            check(sight > 0 && PATCH.contains(cutting) && p.level().isEmptyBlock(cutting)
                    && PATCH.stream().filter(p.level()::isEmptyBlock).count() == cuts, "Unwitnessed cut " + cutting);
            mined = cuts;
        }
        picked = got;
        peakDebt = Math.max(peakDebt, mined - picked);
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(BED).inflate(7),
                e -> e.isAlive() && e.getItem().is(Items.MOSS_BLOCK), drops, 10);
        Olympus.LOG.info("LAB_BULK_DROP tick={} at={} feet={} horizontal={} mined={} picked={} debt={} drops={} detail={}",
                age, cutting, p.position(), Vec3.atCenterOf(cutting).subtract(p.position()).horizontalDistance(), mined, picked, mined - picked,
                drops.stream().map(e -> e.getItem().getCount() + "@" + e.position() + " visible=" + Recovery.visible(p, e)).toList(), trip.detail());
        check(cuts <= request.load().count() && handoff == 0, "Excess cuts or late pickup " + summary());
    }

    // SchematicCraft lays one whole stack per tick. The preview is for one recipe,
    // but one shift-click can consume every matched pair. Spare rock stays until close.
    private void watchCraft(EntityPlayerMPFake p, int crafted, int placed) {
        var menu = p.inventoryMenu;
        var bag = p.getInventory();
        int raw = bag.countItem(Items.MOSS_BLOCK), stone = bag.countItem(Items.COBBLESTONE);
        int walls = bag.countItem(Items.MOSSY_COBBLESTONE);
        int moss = 0, rock = 0, cells = 0;
        for (var slot : menu.getInputGridSlots()) {
            var stack = slot.getItem();
            if (!stack.isEmpty()) cells++;
            if (stack.is(Items.MOSS_BLOCK)) moss += stack.getCount();
            if (stack.is(Items.COBBLESTONE)) rock += stack.getCount();
        }
        var cursor = p.containerMenu.getCarried();
        var result = menu.getResultSlot().getItem();
        int taken = crafted - made;
        String state = "tick=" + age + " heldMoss=" + raw + " heldRock=" + stone + " walls=" + walls
                + " previousGrid=" + gridMoss + "/" + gridRock + " gridMoss=" + moss + " gridRock=" + rock
                + " cells=" + cells + " cursor=" + cursor + " result=" + result + " crafted=" + crafted
                + " delta=" + taken + " used=" + placed + " verified=" + build.verified() + " picked=" + picked + " handoff=" + handoff;
        if (moss != gridMoss || rock != gridRock || taken != 0 || !cursor.isEmpty())
            Olympus.LOG.info("LAB_BULK_GRID {}", state);
        // Each lay and collection must put down the cursor before yielding the tick.
        check(p.containerMenu == menu && cursor.isEmpty(), "Unexpected menu or unsettled cursor " + state);
        check(cells == Integer.signum(moss) + Integer.signum(rock), "Unexpected crafting inputs " + state);
        check(moss > 0 && rock > 0 ? result.is(Items.MOSSY_COBBLESTONE) && result.getCount() == 1 : result.isEmpty(),
                "Wrong recipe preview " + state);
        check(moss + rock + crafted == 0 || handoff > 0, "Craft before physical handoff " + state);
        check(taken >= 0 && taken <= Math.min(gridMoss, gridRock), "Craft without prior paid preview " + state);
        if (taken > 0) {
            check(gridMoss - moss == taken, "Wrong moss consumption " + state);
            check(gridRock - rock == taken, "Wrong rock consumption " + state);
        }
        check(raw + moss + crafted == picked, "Unbalanced moss " + state);
        check(stone + rock + crafted == 33, "Unbalanced cobblestone " + state);
        check(walls + placed == crafted, "Unbalanced craft output " + state);
        check(build.verified() <= placed, "Verification before use " + state);
        check(placed == 0 || cells == 0, "Placement before unused inputs returned " + state);
        gridMoss = moss;
        gridRock = rock;
    }

    private boolean observe(EntityPlayerMPFake p) {
        age++;
        check(p != null && p.isAlive() && Survival.allowed(WORKER, p) && tasks.assigned(WORKER, worker), "Lost worker " + summary());
        watchTrip(p);
        watchDrops(p);
        var bag = p.getInventory();
        var stats = p.getStats();
        int crafted = stats.getValue(Stats.ITEM_CRAFTED, Items.MOSSY_COBBLESTONE);
        int placed = stats.getValue(Stats.ITEM_USED, Items.MOSSY_COBBLESTONE);
        watchCraft(p, crafted, placed);
        check(bag.countItem(Items.BONE) + bag.countItem(Items.BONE_MEAL) + bag.countItem(Items.VINE) + bag.countItem(Items.FLOWERING_AZALEA) == 0
                && stats.getValue(Stats.ITEM_USED, Items.BONE_MEAL) + stats.getValue(Stats.ITEM_PICKED_UP, Items.FLOWERING_AZALEA) == 0
                && build.due().getOrDefault(SHRUB, 0) == 1 && p.level().isEmptyBlock(FLOWER), "False shrub or alternate supply");
        if (made != crafted || age % 200 == 0 || placed > 0)
            Olympus.LOG.info("LAB_BULK_WORK tick={} feet={} made={} used={} paid={} action={} {}", age, p.position(), crafted, placed, build.stats().paid(), build.actions(), summary());
        made = crafted;
        check(age < 3600 && (requested > 0 || age < 600) && (sight > 0 || age < 1000),
                "Stalled moss job " + summary() + " " + build.actions() + " " + build.stats().waits(3));
        if (build.verified() == 0) return false;
        check(approach > 0 && firstCut >= approach && handoff >= returned && returned > turn && turn >= firstCut
                && placed == 1 && build.stats().paid() == 1 && build.prefilled() == 0 && build.verified() == 1
                && build.due().equals(Map.of(WALL, 32, SHRUB, 1)) && BlockPos.betweenClosedStream(SITE, SITE.offset(3, 2, 3))
                .filter(at -> p.level().getBlockState(at).is(Blocks.MOSSY_COBBLESTONE)).count() == 1, "Missing paid target " + summary());
        Olympus.LOG.info("LAB_RESULT scene=bulkMoss tick={} made={} paid=1 due={} {}", age, made, build.due(), summary());
        return true;
    }

    private String summary() {
        return "request=" + requested + " field=" + started + " sight=" + sight + " approach=" + approach + " firstCut=" + firstCut
                + " mined=" + mined + " picked=" + picked + " peakDebt=" + peakDebt + " turn=" + turn + " carried=" + carried
                + " home=" + returned + " handoff=" + handoff;
    }
}
