package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** One coal either carried at the start or dropped after two full cold retry windows.
 * Stop at a released, burning load. No donor, food, timber bill or accessible storage. */
public final class ColdKilnProbe implements SiteLab {
    private static final int WAIT = 320;
    private static final Agent BUILDER = new Agent("Atlas", "Atlas");
    private static final BlockPos SITE = new BlockPos(112, SiteStage.FLOOR, 96);
    private static final BlockPos START = SITE.north(5), OVEN = START.east(2);
    private static final Map<String, Integer> BILL = Map.of("glass_pane", 1);
    private static final Map<String, Integer> COLD = Map.of("sand", 10, "wheat_seeds", 1, "cobblestone", 8);
    private final String scene = System.getProperty("olympus.test.labCase", "cold");
    private final boolean funded = scene.equals("funded");
    private Tasks tasks;
    private SchematicBuild build;
    private Skill worker;
    private SiteErrand load;
    private KilnLoads.Kiln kiln;
    private ItemEntity coal;
    private int settle, start, attempts, opened, inserted, pickups, paid, deferrals, retry;
    private boolean direct;

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(funded || scene.equals("cold"), "Unknown cold kiln case " + scene);
            tasks = StockProbe.tasks();
            command.accept("spawn " + BUILDER.alias());
            return false;
        }
        var p = SiteStage.player(server, BUILDER);
        if (settle == 0) {
            if (p == null || !p.onGround()) return false;
            command.accept("mode " + BUILDER.alias() + " manual");
            command.accept("combat " + BUILDER.alias() + " false");
            SiteStage.put(p, START);
            SiteStage.kit(p, COLD);
            if (funded) SiteStage.give(p, "coal", 1);
            p.setHealth(15.6f);
            p.getFoodData().setFoodLevel(12);
            p.getFoodData().setSaturation(8);
        }
        if (++settle < 24) return false;
        int now = server.getTickCount();
        if (build == null) {
            begin(server, p, now);
            return false;
        }
        check(p != null && Survival.allowed(BUILDER, p) && tasks.assigned(BUILDER, worker)
                && tasks.activeCount() == 1 && build.verified() == 0 && build.due().equals(BILL),
                "Lost worker or changed bill at " + now + " " + tasks.report(BUILDER));
        var child = field(worker.getClass(), worker, "child");
        if (now - start > 1000 || paid > 0 && now - paid > 200)
            throw new AssertionError("No decisive result case=" + scene + " attempts=" + attempts
                    + " picked=" + paid + " menu=" + opened + " feet=" + p.blockPosition() + " work=" + worker.detail()
                    + " pack=" + SchematicSupply.held(p) + " receipt=" + kiln.total());
        if (!funded && paid == 0) {
            if (coal == null || coal.isAlive()) {
                check(!(child instanceof SiteErrand) && !(child instanceof KilnVisit)
                        && SchematicSupply.held(p).equals(COLD) && oven(p).isEmpty() && !lit(p)
                        && !kiln.loaded() && !tasks.claims().loads.visited(kiln.at) && !(p.containerMenu instanceof FurnaceMenu),
                        "Unfunded dispatch or payment at age " + (now - start) + " work=" + worker.detail());
                Map<String, Integer> shunned = field(worker.getClass(), worker, "shunned");
                int until = shunned.getOrDefault("glass", 0);
                if (until > retry) {
                    retry = until;
                    deferrals++;
                    eligibility(p, now);
                }
                if (now - start == WAIT) {
                    eligibility(p, now);
                    check(deferrals >= 2, "Did not exercise repeated cold selection, deferrals=" + deferrals);
                    // Isolated test input. Vanilla must pick it up before the worker can fund a load.
                    coal = new ItemEntity(p.level(), p.getX(), p.getY() + .1, p.getZ(), new ItemStack(Items.COAL), 0, 0, 0);
                    coal.setDefaultPickUpDelay();
                    check(p.level().addFreshEntity(coal), "Could not stage delayed coal");
                    Olympus.LOG.info("LAB_COLD_KILN delay={} deferrals={} admissions=0 receipt=0 feet={}", WAIT, deferrals, p.blockPosition());
                }
                return false;
            }
            check(now - start > WAIT && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COAL) == pickups + 1
                    && p.getInventory().countItem(Items.COAL) == 1, "Missing coal pickup at " + now);
            paid = now;
            Olympus.LOG.info("LAB_COLD_KILN picked={} age={} pack={}", now, now - start, SchematicSupply.held(p));
        }
        if (child instanceof SiteErrand errand && errand != load) {
            check(!direct && load == null && errand.load().equals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", 6)),
                    "Unexpected dispatch " + errand.load());
            load = errand;
            eligibility(p, now);
            Olympus.LOG.info("LAB_COLD_KILN case={} admitted={} tick={} feet={} need=6 free=true inReach=true fieldReady=false pack={}",
                    scene, ++attempts, now, p.blockPosition(), SchematicSupply.held(p));
        }
        // The already selected pane job can also use the newly arrived coal directly.
        if (!funded && load == null && child instanceof KilnVisit) direct = true;
        return charge(p, now);
    }

    private void begin(MinecraftServer server, EntityPlayerMPFake p, int now) {
        check(tasks.activeCount() == 0 && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                && tasks.claims().sites().isEmpty() && p.onGround() && p.blockPosition().equals(START)
                && p.getHealth() == 15.6f && p.getFoodData().getFoodLevel() == 12, "Expected isolated, hungry carrier");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("ColdKiln", 1, 1, 1, Map.of(BlockPos.ZERO, "minecraft:glass_pane")));
        build = new SchematicBuild(plan, SITE, List.of(BUILDER), tasks, new SchematicArchive(Path.of("cold-kiln.json")),
                SchematicRecipes.capture(server), null);
        check(build.due().equals(BILL) && plan.report.unsupported() == 0 && plan.report.impossible() == 0,
                "Bad pane drawing " + plan.report);
        var claims = tasks.claims();
        claims.reserveYard(build, build.area());
        check(claims.loads.install(SiteKiln.cell(SITE), p.getUUID(), 1, now), "No site permit");
        server.overworld().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
        claims.kilns.placed(p, OVEN);
        kiln = claims.loads.at(SiteKiln.cell(OVEN));
        eligibility(p, now);
        pickups = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COAL);
        start = now;
        worker = build.member(BUILDER);
        // Start on the workshop side of the yard with the pane and station in plain sight.
        // Use the actual survey and visible rays before dispatch so a room search cannot
        // put the worker on a different route to the furnace in one of the controls.
        try {
            var pump = SchematicBuild.class.getDeclaredMethod("pump", EntityPlayerMPFake.class);
            pump.setAccessible(true);
            pump.invoke(build, p);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not survey the plot", e);
        }
        SchematicSight sight = field(SchematicBuild.class, build, "sight");
        sight.glance(p, SITE);
        sight.glance(p, OVEN);
        // A ray to the centre of the support can hit the flat ground nearer the worker.
        // Use the same bounded face samples as a foundation search for any unseen cell.
        AABB bounds = field(SchematicSight.class, sight, "bounds");
        var pane = Sight.ray(p, Vec3.atCenterOf(SITE));
        var centre = Sight.ray(p, Vec3.atCenterOf(SITE.below()));
        var top = Sight.ray(p, Vec3.atBottomCenterOf(SITE).add(0, -0.01, 0));
        var owner = claims.loads.site(SiteKiln.cell(OVEN));
        Olympus.LOG.info("LAB_COLD_SURVEY case={} eye={} bounds={} pane={} support={} oven={} centreHit={} topHit={} owner={}",
                scene, p.getEyePosition(), bounds, sight.known(SITE), sight.known(SITE.below()), sight.known(OVEN),
                centre == null ? null : centre.getBlockPos(), top == null ? null : top.getBlockPos(), owner);
        check(pane != null && pane.getType() == HitResult.Type.MISS && sight.peek(p, SITE),
                "Cannot see the open pane cell " + SITE + " hit=" + pane);
        check(Sight.hits(top, SITE.below()) && sight.peek(p, SITE.below()),
                "Cannot observe the support " + SITE.below() + " top=" + top + " centre=" + centre);
        check(SiteKiln.cell(SITE).equals(owner) && FieldKilns.crews(p.level(), OVEN)
                && Sight.sees(p, OVEN) && sight.peek(p, OVEN), "Cannot confirm crew furnace " + OVEN + " owner=" + owner);
        Olympus.LOG.info("LAB_COLD_SURVEY confirmed pane={} support={} oven={}", SITE, SITE.below(), OVEN);
        tasks.start(BUILDER, p, UUID.randomUUID(), worker, build::finished);
    }

    private void eligibility(EntityPlayerMPFake p, int now) {
        var pack = SchematicSupply.held(p);
        boolean ready = funded || paid > 0;
        check(pack.equals(ready ? Map.of("sand", 10, "wheat_seeds", 1, "cobblestone", 8, "coal", 1) : COLD)
                && Farm.ready(p) && !SchematicSupply.fieldReady(p) && SmeltPlan.fuel(6, pack, id -> false).isPresent() == ready,
                "Wrong fuel or field eligibility " + pack + " hp=" + p.getHealth() + " food=" + p.getFoodData().getFoodLevel());
        var claims = tasks.claims();
        check(kiln != null && claims.loads.free(SiteKiln.cell(SITE), SiteKiln.cell(p.blockPosition()), now) == kiln
                && FieldKilns.crews(p.level(), OVEN) && oven(p).isEmpty() && !lit(p), "No free empty crew furnace");
        check(claims.availableStation(p, OVEN) && Protection.permits(p, OVEN) && p.isWithinBlockInteractionRange(OVEN, 0)
                && p.blockPosition().distSqr(OVEN) <= 16 && Sight.sees(p, OVEN), "No clear furnace access at " + p.blockPosition());
        if (worker != null) {
            SiteErrand.Needs needs = field(worker.getClass(), worker, "needs");
            SchematicSight sight = field(SchematicBuild.class, build, "sight");
            check(sight.known(SITE) && needs.smelting("glass") == 6, "Missing observed pane or six-glass demand");
        }
    }

    private boolean charge(EntityPlayerMPFake p, int now) {
        var oven = oven(p);
        if (opened == 0 && p.containerMenu instanceof FurnaceMenu) opened = now;
        var raw = oven.getItem(0);
        var fuel = oven.getItem(1);
        check((raw.isEmpty() || raw.is(Items.SAND)) && (fuel.isEmpty() || fuel.is(Items.COAL)) && oven.getItem(2).isEmpty()
                && raw.getCount() + p.getInventory().countItem(Items.SAND) == 10
                && fuel.getCount() + p.getInventory().countItem(Items.COAL) + (lit(p) ? 1 : 0) == 1,
                "Unbalanced load at " + now + " input=" + raw + " fuel=" + fuel + " pack=" + SchematicSupply.held(p));
        if (inserted == 0 && raw.getCount() == 6) inserted = now;
        if (!lit(p) || tasks.claims().loads.visited(kiln.at) || p.containerMenu != p.inventoryMenu) return false;
        check((direct || attempts == 1 && load.worked() && !load.called()) && opened > paid && opened < inserted && inserted < now
                && SchematicSupply.held(p).equals(Map.of("sand", 4, "wheat_seeds", 1, "cobblestone", 8))
                && raw.getCount() == 6 && fuel.isEmpty() && "glass".equals(kiln.product()) && kiln.total() == 6
                && tasks.claims().loads.holding(SiteKiln.cell(SITE), "glass") == 6,
                "Missing paid receipt at " + now + " opened=" + opened + " inserted=" + inserted + " work=" + worker.detail());
        Olympus.LOG.info("LAB_RESULT scene=coldKiln case={} deferrals={} picked={} direct={} open={} input={} lit={} receipt=6 coalUsed=1 pack={}",
                scene, deferrals, paid, direct, opened, inserted, now, SchematicSupply.held(p));
        return true;
    }

    private static FurnaceBlockEntity oven(EntityPlayerMPFake p) {
        return (FurnaceBlockEntity) p.level().getBlockEntity(OVEN);
    }

    private static boolean lit(EntityPlayerMPFake p) {
        return p.level().getBlockState(OVEN).getValue(BlockStateProperties.LIT);
    }
}
