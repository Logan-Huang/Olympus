package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Can a builder draw stone for a payable row while the finished stock is still far away? */
public final class StairStoreProbe implements SiteLab {
    private static final Agent LOCAL = new Agent("Atlas", "Atlas"), FAR = new Agent("Hermes", "Hermes");
    private static final List<Agent> CREW = List.of(LOCAL, FAR);
    private static final String ROCK = "cobbled_deepslate", STAIR = "cobbled_deepslate_stairs";
    private static final int DUE = 19, RAW = 30, DISTANCE = 240;
    private static final BlockPos SITE = new BlockPos(200, SiteStage.FLOOR, 192);
    private static final BlockPos FEET = SITE.offset(9, 0, -5), BOX = FEET.west(2), TABLE = FEET.east(2);

    private Tasks tasks;
    private ChestBlockEntity box;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Skill setup, builder, carrier;
    private int tick, staged, start, craftedBefore, compared, opened, withdrew, bench, first;

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++tick == 1) {
            for (var a : CREW) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, CREW)) return false;
            for (var a : CREW) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            server.tickRateManager().setTickRate(100);
            stage(server);
            staged = tick;
            return false;
        }
        var local = player(server, LOCAL);
        var far = player(server, FAR);
        if (start == 0) {
            check(tick - staged < 600, "Could not stock the chest");
            if (tick - staged < 40 || !SiteStage.here(server, CREW)) return false;
            if (setup == null) setup = tasks.place("chest", BOX);
            var result = setup.tick(local);
            if (result == Skill.Outcome.RUNNING) return false;
            setup.stop(local);
            check(result == Skill.Outcome.SUCCESS, "Setup failed " + setup.detail());
            if (box == null) {
                box = (ChestBlockEntity) server.overworld().getBlockEntity(BOX);
                check(box != null && box.isEmpty() && tasks.storage().owns(local, BOX)
                        && local.getInventory().countItem(Items.CHEST) == 0, "Missing paid crew box");
                setup = new AtBlock(tasks.claims(), BOX, Transfer.stow(ROCK, RAW, BOX, tasks.storage()));
                return false;
            }
            tasks.claims().reserveYard(site, site.area());
            check(stored(local) == RAW && local.getInventory().isEmpty() && SchematicSupply.fieldReady(local)
                    && !tasks.claims().inYard(BOX) && !tasks.claims().inYard(TABLE)
                    && local.isWithinBlockInteractionRange(BOX, 0) && Sight.sees(local, BOX)
                    && TABLE.equals(Workshop.withinReach(local, Blocks.CRAFTING_TABLE, pos -> true))
                    && site.away(far.blockPosition()) == DISTANCE, "Bad workshop or opening stock");
            craftedBefore = crafted(local);
            carrier = begin(FAR, far);
            builder = begin(LOCAL, local);
            start = tick;
            return false;
        }

        int age = tick - start, away = site.away(far.blockPosition());
        check(tasks.assigned(LOCAL, builder) && tasks.assigned(FAR, carrier), "Lost assignment " + site.actions());
        check(away > CrewStock.NEAR && far.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == DUE
                && far.getInventory().countItem(Items.COBBLED_DEEPSLATE) == 0, "Carrier entered donor range or changed cargo");
        check(site.clicks() == 0 && site.verified() == 0 && !site.built(), "Credited an unpaid stair");
        Skill approach = field(carrier.getClass(), carrier, "siteApproach");
        if (compared == 0 && approach != null && away <= DISTANCE - 2 && site.snapshot().materials().equals(Map.of(STAIR, DUE))) {
            compare(age, away);
            compared = age;
        }
        if (local.containerMenu instanceof ChestMenu menu) {
            check(menu.getContainer() == box, "Wrong chest");
            if (opened == 0) opened = age;
        }
        int left = stored(local), raw = local.getInventory().countItem(Items.COBBLED_DEEPSLATE);
        if (left < RAW && withdrew == 0) {
            check(opened > 0 && left + raw == RAW, "No matching withdrawal");
            withdrew = age;
            Olympus.LOG.info("STAIR_STORE_TAKE age={} box={} raw={} away={}", age, left, raw, away);
        }
        int grid = 0;
        if (local.containerMenu instanceof CraftingMenu menu) {
            if (bench == 0) bench = age;
            for (var slot : menu.getInputGridSlots()) if (slot.getItem().is(Items.COBBLED_DEEPSLATE)) grid += slot.getItem().getCount();
        }
        int made = crafted(local) - craftedBefore;
        int held = local.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS);
        check(made == held && made % 4 == 0 && left + raw + grid + 6 * (made / 4) == RAW,
                "Unbalanced stairs made=" + made + " held=" + held + " box=" + left + " pack=" + raw + " grid=" + grid);
        if (made > 0 && first == 0) first = age;
        if (made > 0 && local.containerMenu == local.inventoryMenu) {
            check(compared > 0 && withdrew > 0 && bench > withdrew && first >= bench
                    && site.snapshot().materials().equals(Map.of(STAIR, DUE)), "Missing evidence of a paid batch");
            Olympus.LOG.info("STAIR_STORE_RESULT age={} compared={} opened={} withdrew={} bench={} first={} made={} box={} raw={} away={} verified={}",
                    age, compared, opened, withdrew, bench, first, made, left, raw, away, site.verified());
            site.pause();
            tasks.cancel(LOCAL, local);
            tasks.cancel(FAR, far);
            archive.close();
            check(!tasks.claims().inUse(local, TABLE) && !tasks.claims().inUse(local, BOX)
                    && !tasks.claims().inYard(SITE), "Workshop or site still claimed");
            return true;
        }
        if (age % 100 == 0) Olympus.LOG.info("STAIR_STORE_WAIT age={} away={} compared={} opened={} box={} raw={} work={} detail={}",
                age, away, compared, opened, left, raw, site.actions(), builder.detail());
        check(age < 500, "No paid batch during remote approach " + site.actions());
        return false;
    }

    /** Sample the two real planning decisions once, without assigning work or installing an artificial promise. */
    private void compare(int age, int away) {
        try {
            var supply = SchematicBuild.class.getDeclaredMethod("supply");
            var cover = builder.getClass().getDeclaredMethod("cover", String.class);
            supply.setAccessible(true);
            cover.setAccessible(true);
            var plan = (SupplyPlan) supply.invoke(site);
            SupplyPlan.Stock stock = field(SupplyPlan.class, plan, "stock");
            var local = (CrewStock.Cover) cover.invoke(builder, STAIR);
            int packs = stock.packs().getOrDefault(STAIR, 0), here = stock.here().getOrDefault(STAIR, 0);
            Olympus.LOG.info("STAIR_STORE_PLAN age={} away={} packs={} here={} gather={} cover={}", age, away, packs, here, plan.gather(), local);
            check(packs == DUE && here == 0 && !plan.owed(ROCK) && !stock.coming().containsKey(STAIR)
                    && !stock.back().containsKey(STAIR) && local.atHand() == 0 && local.coming() == 0,
                    "Unexpected aggregate stock or local promise " + stock + " " + local);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private int stored(EntityPlayerMPFake p) {
        var receipt = tasks.storage().remembered(p, BOX);
        int count = box.countItem(Items.COBBLED_DEEPSLATE);
        check(receipt != null && tasks.storage().fresh(receipt) && !receipt.mixed()
                && receipt.credited().getOrDefault(ROCK, 0) == count, "Bad chest balance " + receipt);
        return count;
    }

    private static int crafted(EntityPlayerMPFake p) {
        return p.getStats().getValue(Stats.ITEM_CRAFTED, Items.COBBLED_DEEPSLATE_STAIRS);
    }

    private Skill begin(Agent agent, EntityPlayerMPFake p) {
        var worker = site.member(agent);
        tasks.start(agent, p, UUID.randomUUID(), worker, site::finished);
        return worker;
    }

    /** Only setup supplies. The worker must place and fill the chest before dispatch. */
    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        var blocks = new HashMap<BlockPos, String>();
        var floor = new HashMap<BlockPos, String>();
        for (int x = 0; x < DUE; x++) {
            blocks.put(new BlockPos(x, 0, 0), "minecraft:" + STAIR + "[facing=south,half=bottom,shape=straight,waterlogged=false]");
            floor.put(new BlockPos(x, -1, 0), "minecraft:stone_bricks");
        }
        floor.put(TABLE.subtract(SITE), "minecraft:crafting_table");
        SiteStage.stand(server.overworld(), SITE, floor);
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("stair-store", DUE, 1, 1, blocks));
        check(plan.targets.size() == DUE && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Invalid stair row");
        archive = new SchematicArchive(Path.of("stair-store.json"));
        site = new SchematicBuild(plan, SITE, CREW, tasks, archive, SchematicRecipes.capture(server), null);
        var local = player(server, LOCAL);
        SiteStage.put(local, FEET);
        SiteStage.kit(local, Map.of("chest", 1, ROCK, RAW));
        var far = player(server, FAR);
        SiteStage.put(far, SITE.offset(9, 0, DISTANCE));
        SiteStage.kit(far, Map.of(STAIR, DUE));
    }
}
