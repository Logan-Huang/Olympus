package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Start without wool. The lamp cases give the same equipped holder one or two ingots beyond three lanterns. */
public final class FirstWoolStairProbe implements SiteLab {
    private static final String STAIRS = "white_wool_stairs", LOG = "spruce_log", SLATE = "cobbled_deepslate_stairs";
    private static final String STATE = "minecraft:" + STAIRS + "[facing=south,half=bottom,shape=straight,waterlogged=false]";
    private static final BlockPos FIRST = new BlockPos(200, SiteStage.FLOOR, 200), START = FIRST.north(2).east();
    // Workshop looks only two cells sideways for tables. Leave the intervening cell open.
    private static final BlockPos TABLE = START.west(2);
    private static final List<BlockPos> PAIR = List.of(FIRST, FIRST.east());
    private static final List<BlockPos> LAMPS = List.of(-10, 0, 10).stream().map(x -> FIRST.offset(x, 0, 9)).toList();
    private static final List<BlockPos> PASTURE = List.of(-6, -4, -2, 0, 2, 4, 6).stream()
            .map(x -> FIRST.offset(x, 0, x == 0 ? -5 : -7)).toList();
    // Three wide spruce departures still leave room for other field searches and hands at the bench.
    private static final List<Agent> TEAM = Roster.SLOTS.stream().limit(15).map(n -> new Agent(n, n)).toList();
    private static final Agent HOLDER = TEAM.getLast();
    private final String scene = System.getProperty("olympus.test.labCase", "pair");
    private final int stock = switch (scene) {
        case "pair", "mixed" -> 2;
        case "lamps4" -> 4;
        case "lamps5" -> 5;
        default -> throw new IllegalArgumentException("Expected pair, mixed, lamps4 or lamps5");
    };
    private final boolean mixed = !scene.equals("pair"), lamps = stock > 2;
    private final BlockState want = SiteStage.state(STATE);
    private final Item wool = Blocks.WOOL.white().asItem(), stairs = want.getBlock().asItem();
    private final List<Sheep> flock = new ArrayList<>();
    private final Set<Agent> ironGrid = new HashSet<>(), woolGrid = new HashSet<>();
    private AgentManager manager;
    private Tasks tasks;
    private SchematicBuild build;
    private Sheep pet;
    private int settle, age, previousCuts, previousPicks, previousUses, previousTools, previousMade;
    private int firstTrip = -1, firstCut = -1, firstSix = -1;
    private boolean sawOffer, sawAssignment;
    private int alternative, woolOrder;
    private String firstWork = "-";

    @Override public int limit() { return 5600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (manager == null) {
            manager = TwinSitesProbe.field(Olympus.class, null, "manager");
            tasks = StockProbe.tasks();
            var level = server.overworld();
            check(level.getSeed() == 20261217L, "Expected a fresh disposable SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            for (var a : TEAM) command.accept("spawn " + a.alias());
            return false;
        }
        if (build != null) return observe(server);
        if (!SiteStage.here(server, TEAM)) return false;
        if (++settle == 1) {
            for (var a : TEAM) command.accept("mode " + a.alias() + " manual");
            stage(server);
            return false;
        }
        if (settle < 40 || !manager.projectStatus().contains("preview ready")) {
            check(settle < 1200, "Preview failed " + manager.projectStatus());
            return false;
        }
        // Staging the players can unload the initial setup chunk before their new tickets take effect.
        var level = server.overworld();
        if (flock.isEmpty()) {
            check(settle < 1200, "Pasture never started entity ticking at " + FIRST);
            if (!PASTURE.stream().allMatch(level::isPositionEntityTicking)) return false;
            spawnFlock(level);
            return false;
        }
        for (var a : TEAM) {
            var p = player(server, a);
            check(!tasks.busy(a) && SchematicSupply.fieldReady(p) && Protection.permits(p, p.blockPosition())
                    && SchematicSupply.held(p).equals(kit(a)), "Unexpected worker kit or readiness " + a);
            for (var item : List.of(wool, stairs, Items.IRON_INGOT, Items.SHEARS))
                check(p.getStats().getValue(Stats.ITEM_PICKED_UP, item) == 0
                        && p.getStats().getValue(Stats.ITEM_DROPPED, item) == 0
                        && p.getStats().getValue(Stats.ITEM_CRAFTED, item) == 0
                        && p.getStats().getValue(Stats.ITEM_USED, item) == 0, "Expected fresh statistics for " + a);
        }
        var p = player(server, HOLDER);
        if (lamps) check(p.getOffhandItem().is(Items.SHIELD) && p.getHealth() == p.getMaxHealth()
                && !FieldKit.readyForShield(p), "Expected a shield-equipped iron holder");
        var found = Workshop.withinReach(p, Blocks.CRAFTING_TABLE, pos -> true);
        check(START.equals(p.blockPosition()) && TABLE.equals(found), "Table out of reach at " + TABLE.toShortString()
                + " feet=" + p.position() + " found=" + found + " sight=" + Sight.sees(p, TABLE)
                + " permitted=" + Protection.permits(p, TABLE) + " reach=" + p.isWithinBlockInteractionRange(TABLE, 0));
        for (var a : TEAM) command.accept("mode " + a.alias() + " civilization");
        manager.hallCrew(String.join("+", TEAM.stream().map(Agent::alias).toList()), FIRST.south(5));
        build = manager.schematicBuild();
        var due = lamps ? Map.of(STAIRS, 2, LOG, 98, SLATE, 19, "lantern", 3)
                : mixed ? Map.of(STAIRS, 2, LOG, 98, SLATE, 19) : Map.of(STAIRS, 2);
        check(build.corner().equals(FIRST.west(12)) && build.verified() == 0 && build.due().equals(due)
                && build.total() == (lamps ? 122 : mixed ? 119 : 2), "Unexpected starting bill " + build.due());
        if (lamps) for (var at : LAMPS) check(level.isEmptyBlock(at)
                && Blocks.LANTERN.defaultBlockState().canSurvive(level, at), "Unsupported lamp at " + at);
        for (var at : PAIR) check(server.overworld().isEmptyBlock(at) && server.overworld().isEmptyBlock(at.north())
                && server.overworld().getBlockState(at.below()).is(Blocks.OAK_PLANKS)
                && Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, -.01, 0)), at.below()),
                "Unsupported or obstructed " + at);
        var visible = TradeSight.nearby(p, Sheep.class);
        check(flock.size() == 7 && pet != null && visible.size() == flock.size(), "Expected seven visible sheep " + visible);
        for (var sheep : flock)
            check(level.getEntity(sheep.getUUID()) == sheep && visible.contains(sheep)
                    && !sheep.isSheared() && !sheep.isInLove() && !sheep.isInLiquid()
                    && Hunt.kept(p, sheep, tasks.claims(), tasks.settlement) == (sheep == pet), "Unsuitable flock " + sheep);
        if (lamps) check(StudioWool.flock(p, tasks.claims(), tasks.settlement, 6), "Fewer than six available fleeces");
        Olympus.LOG.info("LAB_FIRST_WOOL start scene={} due={} crew={} holder={} iron={} wild=6 named=1",
                scene, due, TEAM.size(), HOLDER.alias(), stock);
        return false;
    }

    private Map<String, Integer> kit(Agent a) {
        return a.equals(HOLDER) ? Map.of("bread", 8, "stone_pickaxe", 1, "iron_ingot", stock)
                : Map.of("bread", 8, "stone_pickaxe", 1);
    }

    private void stage(MinecraftServer server) {
        server.tickRateManager().setTickRate(100);
        var level = server.overworld();
        level.getChunkAt(FIRST);
        for (var at : PAIR) {
            level.setBlock(at.below(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
            level.setBlock(at.north().below(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
        }
        level.setBlock(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
        for (int i = 0; i < TEAM.size(); i++) {
            var a = TEAM.get(i);
            // Start in the open aisle even in the mixed drawing.
            var at = a.equals(HOLDER) ? START : FIRST.offset((i % 5 - 2) * 2, 0, 2 + 3 * (i / 5));
            SiteStage.put(player(server, a), at);
            SiteStage.kit(player(server, a), kit(a));
            if (lamps && a.equals(HOLDER)) player(server, a).setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        // Local work for unrelated scouts on otherwise empty flat terrain. No stock or reports credited.
        for (var foot : List.of(FIRST.west(21), FIRST.east(21), FIRST.south(21))) {
            level.getChunkAt(foot);
            for (int h = 0; h < 5; h++) level.setBlock(foot.above(h), Blocks.SPRUCE_LOG.defaultBlockState(), 2);
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 3; y <= 5; y++)
                if (Math.abs(x) + Math.abs(z) <= (y == 5 ? 1 : 2) && (x != 0 || z != 0 || y == 5))
                    level.setBlock(foot.offset(x, y, z), Blocks.SPRUCE_LEAVES.defaultBlockState(), 2);
        }
        for (int x = -4; x <= 4; x++) level.setBlock(FIRST.offset(x, 0, 18), Blocks.DEEPSLATE.defaultBlockState(), 2);
        var cells = new HashMap<BlockPos, String>();
        for (var at : PAIR) cells.put(at.subtract(FIRST.west(12)), STATE);
        if (mixed) {
            for (int start : List.of(0, 18)) for (int x = start; x < start + 7; x++) for (int z = 2; z < 9; z++)
                cells.put(new BlockPos(x, 0, z), "minecraft:spruce_log[axis=y]");
            for (int x = 3; x < 22; x++) cells.put(new BlockPos(x, 0, 10), STATE.replace(STAIRS, SLATE));
            if (lamps) for (var at : LAMPS) {
                level.setBlock(at.below(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
                cells.put(at.subtract(FIRST.west(12)), "minecraft:lantern[hanging=false,waterlogged=false]");
            }
        }
        String name = "first-wool-stairs";
        var file = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve(name + ".schem");
        try {
            SchematicProbe.write(file, new SchematicProbe.Spec(name, 25, 1, 11, cells));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        manager.preview(file.getFileName().toString());
    }

    private void spawnFlock(ServerLevel level) {
        for (var at : PASTURE) {
            var sheep = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
            check(sheep != null, "No sheep");
            sheep.setNoAi(true);
            sheep.setColor(DyeColor.WHITE);
            if (at.getX() == FIRST.getX()) {
                pet = sheep;
                pet.setCustomName(Component.literal("Kept"));
            }
            sheep.snapTo(Vec3.atBottomCenterOf(at));
            check(level.addFreshEntity(sheep), "Could not place the flock");
            flock.add(sheep);
        }
    }

    /** Read the actual holder's dispatch. No re-planning or new claims in the observer. */
    private void firstDecision() {
        if (lamps ? age > 600 || stock == 5 && woolOrder > 0 : sawAssignment || age > 160) return;
        List<?> workers = TwinSitesProbe.field(SchematicBuild.class, build, "members");
        for (var worker : workers) {
            var type = worker.getClass();
            if (!HOLDER.equals(TwinSitesProbe.field(type, worker, "agent"))) continue;
            int turn = TwinSitesProbe.field(type, worker, "lastTurn");
            int retry = TwinSitesProbe.field(type, worker, "nextFlock");
            Skill child = TwinSitesProbe.field(type, worker, "child");
            boolean offered = retry == turn + 40;
            boolean assigned = child instanceof SiteErrand || child instanceof MaterialTrip || child instanceof Procure;
            if (lamps && (assigned || child instanceof Craft)) {
                List<String> work = child instanceof SiteErrand run ? List.of(run.load().item())
                        : child instanceof MaterialTrip trip ? List.of(trip.item())
                        : child instanceof Procure find ? find.wants().stream().map(Procurement.Want::item).toList()
                        : List.of(TwinSitesProbe.<String>field(Craft.class, child, "recipe"));
                if (firstWork.equals("-")) firstWork = work.toString();
                if (woolOrder == 0 && child instanceof SiteErrand run && work.contains("white_wool") && run.load().count() == 6)
                    woolOrder = age;
                if (alternative == 0 && (offered || sawOffer) && !work.isEmpty() && !work.contains("white_wool") && !work.contains(STAIRS)
                        && !work.contains("shears")) alternative = age;
                if (age == alternative || age == woolOrder)
                    Olympus.LOG.info("LAB_FIRST_WOOL dispatch scene={} tick={} checked={} work={} reason={} detail={}",
                            scene, age, offered, work, TwinSitesProbe.<String>field(type, worker, "reason"), child.detail());
            }
            if (lamps && sawAssignment && (!offered || sawOffer)) return;
            if (age != 1 && (!offered || sawOffer) && !assigned) return;
            sawOffer |= offered;
            sawAssignment = assigned;
            List<SchematicMaterials.Recipe> recipes = TwinSitesProbe.field(SchematicBuild.class, build, "recipes");
            var routes = tasks.routes(recipes);
            Olympus.LOG.info("LAB_FIRST_WOOL decision tick={} checked={} retry={} child={} order={} ironOpen={} woolOpen={} spruceShut={} slateShut={}",
                    age, offered, retry - turn, child == null ? "-" : child.skillName(),
                    child instanceof SiteErrand run ? run.load().item() : "-", routes.source("iron_ingot"),
                    routes.source("white_wool"), routes.shut("spruce_log"), routes.shut("cobbled_deepslate"));
            return;
        }
    }

    /** Receipt checks only. The manager owns the jobs, signals and inventory after approval. */
    private boolean observe(MinecraftServer server) {
        age++;
        firstDecision();
        int cuts = 0;
        for (var sheep : flock) {
            check(server.overworld().getEntity(sheep.getUUID()) == sheep && sheep.isAlive()
                    && sheep.getHealth() == sheep.getMaxHealth() && (sheep != pet || !sheep.isSheared()),
                    "Lost or hurt a sheep or sheared the protected pet at " + age + " " + sheep);
            if (sheep.isSheared()) cuts++;
        }
        int iron = 0, tools = 0, forged = 0, wear = 0, raw = 0, net = 0, throwsOfWool = 0, made = 0, used = 0, products = 0;
        int nuggets = 0, lanterns = 0, installed = 0;
        String ironOwner = "-", toolOwner = "-";
        for (var a : TEAM) {
            var p = player(server, a);
            check(p != null && p.isAlive() && p.level() == server.overworld() && Survival.allowed(a, p), "Lost " + a);
            var pack = p.getInventory();
            var stats = p.getStats();
            if (lamps) {
                nuggets += pack.countItem(Items.IRON_NUGGET);
                lanterns += pack.countItem(Items.LANTERN);
                installed += stats.getValue(Stats.ITEM_USED, Items.LANTERN);
            }
            int held = pack.countItem(wool);
            int picked = stats.getValue(Stats.ITEM_PICKED_UP, wool) - stats.getValue(Stats.ITEM_DROPPED, wool);
            int crafted = stats.getValue(Stats.ITEM_CRAFTED, stairs);
            int shears = stats.getValue(Stats.ITEM_CRAFTED, Items.SHEARS);
            int grid = 0;
            if (p.containerMenu instanceof AbstractCraftingMenu menu) {
                int ingots = 0;
                for (var slot : menu.getInputGridSlots()) {
                    var stack = slot.getItem();
                    if (stack.is(Items.IRON_INGOT)) ingots += stack.getCount();
                    if (lamps && stack.is(Items.IRON_NUGGET)) nuggets += stack.getCount();
                    if (stack.is(wool)) grid += stack.getCount();
                }
                iron += ingots;
                var result = menu.getResultSlot().getItem();
                if (ingots == 2 && result.is(Items.SHEARS) && result.getCount() == 1) ironGrid.add(a);
                if (menu instanceof CraftingMenu && grid == 6 && result.is(stairs) && result.getCount() == 4) woolGrid.add(a);
            }
            check(shears == 0 || shears == 1 && ironGrid.contains(a), "No paid shears grid " + a);
            check(crafted == 0 || crafted == 4 && woolGrid.contains(a), "No paid stair grid " + a);
            check(stats.getValue(Stats.ITEM_CRAFTED, wool) == 0 && held + grid + 6 * (crafted / 4) <= picked,
                    "Unaccounted wool " + a + " at " + age);
            for (var stack : pack.getNonEquipmentItems()) if (stack.is(Items.SHEARS)) wear += stack.getDamageValue();
            iron += pack.countItem(Items.IRON_INGOT);
            if (pack.countItem(Items.IRON_INGOT) > 0) ironOwner = a.alias();
            if (pack.countItem(Items.SHEARS) > 0) toolOwner = a.alias();
            forged += shears;
            tools += pack.countItem(Items.SHEARS);
            throwsOfWool += stats.getValue(Stats.ITEM_DROPPED, wool);
            raw += held + grid;
            net += picked;
            made += crafted;
            used += stats.getValue(Stats.ITEM_USED, stairs);
            products += pack.countItem(stairs);
        }
        check(iron + forged * 2 <= stock && tools <= forged && forged <= 1 && made <= 4 && products + used <= made,
                "Unbalanced materials at " + age);
        // A worker may already have broken an ingot into nine nuggets or spent eight on a real lantern.
        int reserve = 9 * iron + nuggets + 8 * (lanterns + installed);
        if (lamps) {
            if (installed > 0) check(LAMPS.stream().filter(at -> server.overworld().getBlockState(at).is(Blocks.LANTERN))
                    .count() == installed, "Lantern use outside the three supports");
            check(reserve + 18 * forged <= 9 * stock, "Extra iron at " + age);
            if (forged > previousTools) check(stock == 5 && iron == 3 && ironGrid.contains(HOLDER),
                    "Expected two spare ingots spent by " + HOLDER.alias() + " with three left at " + age);
            if (age == 1 || forged != previousTools || age == alternative || age == woolOrder || age == 600)
                Olympus.LOG.info("LAB_FIRST_WOOL reserve tick={} ingots={} nuggets={} heldLamps={} placedLamps={} forged={} first={} holder={}",
                        age, iron, nuggets, lanterns, installed, forged, firstWork, tasks.state(HOLDER));
        }
        if (stock == 4) {
            if (!ironGrid.isEmpty() || forged != 0 || tools != 0 || cuts != 0)
                throw new AssertionError("Early shears at " + age + " first=" + firstWork + " " + build.actions());
            // Wait one flock interval after a genuine alternative. An idle or unexamined hand proves nothing.
            if (sawOffer && alternative > 0 && age >= alternative + 40) {
                check(reserve >= 27 && build.due().getOrDefault(STAIRS, 0) == 2,
                        "Lost lantern reserve on " + firstWork + " " + build.actions());
                Olympus.LOG.info("LAB_FIRST_WOOL reserved tick={} first={} alternateAt={} iron={} nuggets={} lamps={} shears=0",
                        age, firstWork, alternative, iron, nuggets, lanterns + installed);
                return true;
            }
            if (age >= 640 || !build.active())
                throw new AssertionError("No alternate decision checked=" + sawOffer + " first=" + firstWork + " " + build.actions());
            return false;
        }
        var searches = build.scouting();
        if (firstTrip < 0 && searches.contains("white_wool")) firstTrip = age;
        if (firstCut < 0 && cuts > 0) firstCut = age;
        if (firstSix < 0 && net >= 6) firstSix = age;
        boolean paid = build.due().getOrDefault(STAIRS, 0) == 0 && used == 2;
        boolean end = paid || !build.active() || age >= 3600;
        if (end || age == 1 || age % 300 == 0 || firstTrip == age || cuts != previousCuts || net != previousPicks
                || used != previousUses || made != previousMade || forged != previousTools) {
            Olympus.LOG.info("LAB_FIRST_WOOL tick={} mixed={} out={} due={} iron={} owner={} toolGrid={} forged={} tools={} "
                    + "carrier={} wear={} cuts={} pickups={} drops={} net={} raw={} stairGrid={} made={} used={} held={} "
                    + "trip={} firstCut={} six={} verified={}",
                    age, mixed, searches, build.due(), iron, ironOwner, ironGrid, forged, tools, toolOwner, wear, cuts,
                    net + throwsOfWool, throwsOfWool, net, raw, woolGrid,
                    made, used, products, firstTrip, firstCut, firstSix, build.verified());
            if (age == 1 || age % 600 == 0 || end && !paid) Olympus.LOG.info("LAB_FIRST_WOOL jobs={}", build.actions());
        }
        previousCuts = cuts;
        previousPicks = net;
        previousUses = used;
        previousMade = made;
        previousTools = forged;
        if (!end) return false;
        check((lamps ? reserve == 27 && ironGrid.contains(HOLDER) && woolOrder > 0 : iron == 0)
                && forged == 1 && tools == 1 && cuts > 0 && wear == cuts && net >= 6 && net <= 3 * cuts,
                "Expected funded shears and six net wool pickups by " + age + " reserve=" + reserve + " first=" + firstWork);
        check(paid && made == 4 && products == 2 && raw + 6 == net && build.verified() >= 2
                && build.stats().paid() >= 2 && PAIR.stream().allMatch(at -> server.overworld().getBlockState(at) == want),
                "Expected both exact paid stairs and two spares by " + age);
        return true;
    }
}
