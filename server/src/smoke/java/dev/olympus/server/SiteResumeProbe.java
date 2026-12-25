package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * What a crew makes of its own receipt. Small huts side by side, each nearly done, with the blocks standing about that a
 * restart left there. A second builder object reads the receipt exactly as a restarted server does, without the minute a
 * real restart costs. {@link SiteAudit} looks at the world the moment the crew calls its site built.
 * {@code :server:smokeSiteLab -PsiteLab=SiteResumeProbe}, {@code -PlabCase=name,name} for some, {@code -PlabReport=true}
 * to print every result without failing. Without a case the tamper test of {@link SiteAuditProbe} runs first.
 */
public final class SiteResumeProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String ONLY = System.getProperty("olympus.test.labCase", "");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int BUDGET = 5_000, TIDY = 4_000;
    private static final List<Agent> ALL = List.of("Atlas", "Hermes", "Athena", "Ares", "Apollo", "Iris").stream().map(n -> new Agent(n, n)).toList();

    private enum Trait {
        /** These are not the crew's to take, though the receipt or the drawing may suggest it. */
        KEPT,
        /** The doorway has a door, which is shut. */
        DOOR,
        /** The door is still to be hung, so that the room is open until then. */
        DUE,
        /** Nobody can get at what stands there. The crew has to stop and say so, and must not call it built. */
        HOPELESS,
        /** The path is of stone, which has to be smelted first. The restart comes while the crew's furnace burns. */
        SMELT,
        /** The same, but the furnace was filled before the server went down. Nobody remembers it. */
        LEFT,
        /** The same furnace is the crew's own. It uses it again, and takes it down when the house is done. */
        ADOPTED,
        /** A cell of the floor is still open under steps of the crew. */
        FLOOR,
        /** The furnace and what burns in it are somebody else's. The crew has its own in the pack. */
        OWNER,
        /** The cottage of {@link TwinPlans} with its last block due on the south side of the roof. The crew comes back in the north. */
        ROOF
    }

    /**
     * @param listed on the receipt as temporary, a bench where it is a crafting table
     * @param standing blocks round the hut when the server comes back
     * @param restarts how often the server starts again before the crew gets to finish
     */
    private record Case(String name, Map<BlockPos, String> listed, Map<BlockPos, String> standing, int restarts, Set<Trait> traits) {
        Case(String name, Map<BlockPos, String> listed, Map<BlockPos, String> standing, int restarts, Trait... traits) {
            this(name, listed, standing, restarts, Set.of(traits));
        }
        boolean is(Trait trait) { return traits.contains(trait); }
        boolean kiln() { return is(Trait.SMELT) || is(Trait.LEFT) || is(Trait.OWNER) || is(Trait.ADOPTED); }
    }

    private static final class Run {
        final Case work;
        final BlockPos origin;
        final List<Agent> crew;
        final SchematicPlan plan;
        SiteAudit audit;
        SchematicArchive archive;
        SchematicBuild build;
        int age, left, forgotten, tidied;
        /** Raw and smelted stone, and coal, as the crew got them. */
        List<Integer> goods;
        /** What a restart changed about them. Nothing should. */
        String lost = "";
        final Map<Agent, Integer> again = new LinkedHashMap<>();
        Run(Case work, SchematicPlan plan, BlockPos origin, List<Agent> crew) {
            this.work = work;
            this.plan = plan;
            this.origin = origin;
            this.crew = crew;
            left = work.restarts;
        }
    }

    private final ArrayDeque<Case> waiting = new ArrayDeque<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private SchematicPlan open, shut, stone, cottage;
    private Tasks tasks;
    private final SiteAuditProbe tamper = new SiteAuditProbe();
    private boolean proven;
    private int ticks, plots;

    @Override public int limit() { return 30_000; }

    private static final String PLANKS = "minecraft:oak_planks", STONE = "minecraft:stone";
    private static final BlockPos KILN = new BlockPos(6, 0, 9);

    private static SchematicProbe.Spec hut(Case work) {
        return work.is(Trait.ROOF) ? TwinPlans.cottage() : hut(work.is(Trait.DOOR), work.kiln() ? STONE : PLANKS);
    }

    /** Floor, walls two high with a doorway to the north, a flat roof, and a path behind the house that is still to be laid. */
    private static SchematicProbe.Spec hut(boolean door, String path) {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 4; y++)
            if (y % 3 == 0 || (x % 4 == 0 || z % 4 == 0) && (x != 2 || z != 0)) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (door && x == 2 && z == 0) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper")
                    + ",hinge=left,open=false,powered=false]");
        for (int x = 0; x < 5; x++) b.put(new BlockPos(x, 0, 6), path);
        return new SchematicProbe.Spec(door ? "Resume-door" : path.equals(STONE) ? "Resume-stone" : "Resume-hut", 5, 4, 7, b);
    }

    /** What the crew still has to build. */
    private static boolean due(Case work, int x, int y, int z) {
        return work.is(Trait.ROOF) ? x == 4 && y == 5 && z == 5 : z == 6 || work.is(Trait.DUE) && doorway(x, y, z)
                || work.is(Trait.FLOOR) && x == 2 && y == 0 && z == 2;
    }

    private static boolean doorway(int x, int y, int z) { return x == 2 && z == 0 && (y == 1 || y == 2); }

    private static List<Case> cases() {
        String dirt = "minecraft:dirt", bench = "minecraft:crafting_table";
        BlockPos west = new BlockPos(-2, 0, 2), east = new BlockPos(6, 0, 2), room = new BlockPos(2, 1, 2);
        var none = Map.<BlockPos, String>of();
        var steps = Map.of(west, dirt, west.above(), dirt, east, bench);
        var column = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) column.put(west.above(y), dirt);
        var all = new ArrayList<Case>();
        all.add(new Case("steps", steps, steps, 1));
        // The server goes down again before anybody had the time to clean up.
        all.add(new Case("steps-twice", steps, steps, 2));
        all.add(new Case("column", column, column, 1));
        all.add(new Case("timber", Map.of(west, dirt, west.above(), dirt), Map.of(west, "minecraft:spruce_planks", west.above(), "minecraft:oak_log"), 1));
        all.add(new Case("in-the-room", Map.of(room, dirt), Map.of(room, dirt), 1));
        // Somebody built here while the crew was away, where a step of theirs had been.
        all.add(new Case("owner-wall", Map.of(west, dirt), Map.of(west, "minecraft:stone_bricks"), 1, Trait.KEPT));
        all.add(new Case("owner-chest", Map.of(east, bench), Map.of(east, "minecraft:chest[facing=east]"), 1, Trait.KEPT));
        // Earth in the ditch before the wall is ground by now. Without a restart it stays.
        all.add(new Case("ditch", Map.of(west.below(), dirt), Map.of(west.below(), dirt), 1, Trait.KEPT));
        // Nobody has looked into the room since the restart.
        all.add(new Case("snow-room", none, Map.of(room, "minecraft:snow[layers=2]"), 1));
        all.add(new Case("unlisted-step", none, Map.of(room, dirt), 1));
        all.add(new Case("shut-room", none, Map.of(room, "minecraft:snow[layers=2]"), 1, Trait.DOOR));
        // The crew takes its steps out of the room before it hangs the door.
        all.add(new Case("door-last", Map.of(room, dirt, room.above(), dirt), Map.of(room, dirt, room.above(), dirt), 1, Trait.DOOR, Trait.DUE));
        // Snow in the last open cell of the floor, and two steps of the crew on top of it.
        all.add(new Case("under-steps", Map.of(room, dirt, room.above(), dirt), Map.of(room.below(), "minecraft:snow[layers=2]", room, dirt, room.above(), dirt), 1, Trait.FLOOR));
        // A step twelve blocks up, and nothing in the packs to climb with.
        var high = west.above(12);
        all.add(new Case("out-of-reach", Map.of(high, dirt), Map.of(high, dirt), 1, Trait.HOPELESS));
        // Snow lies where the last block goes, and from where the crew stands nobody has seen the ground on that side.
        all.add(new Case("far-roof", none, Map.of(new BlockPos(4, 5, 5), "minecraft:snow[layers=2]"), 1, Trait.ROOF));
        var oven = Map.of(KILN, "minecraft:furnace[facing=south,lit=false]");
        all.add(new Case("smelting", none, oven, 2, Trait.KEPT, Trait.SMELT));
        all.add(new Case("left-load", none, oven, 1, Trait.KEPT, Trait.LEFT));
        all.add(new Case("owner-oven", none, oven, 1, Trait.KEPT, Trait.OWNER));
        all.add(new Case("adopted", none, oven, 1, Trait.ADOPTED));
        // A name given twice runs twice.
        return ONLY.isEmpty() ? all : Stream.of(ONLY.split(",")).flatMap(name -> all.stream().filter(c -> c.name.equals(name))).toList();
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            for (var a : ALL) command.accept("spawn " + a.alias());
            server.tickRateManager().setTickRate(200);
            return false;
        }
        if (open == null) {
            if (!SiteStage.here(server, ALL)) return false;
            // An audit that cannot fail proves nothing. Spoil a finished house first, in every way it has to notice.
            if (ONLY.isEmpty() && !proven) {
                proven = tamper.tick(server, command);
                return false;
            }
            for (var a : ALL) command.accept("mode " + a.alias() + " manual");
            free.addAll(ALL);
            tasks = StockProbe.tasks();
            open = SiteStage.plan(server, hut(false, PLANKS));
            shut = SiteStage.plan(server, hut(true, PLANKS));
            stone = SiteStage.plan(server, hut(false, STONE));
            cottage = SiteStage.plan(server, TwinPlans.cottage());
            waiting.addAll(cases());
            SiteStage.check(!waiting.isEmpty(), "No such case " + ONLY);
        }
        while (!waiting.isEmpty() && free.size() >= 2) {
            var next = waiting.removeFirst();
            var plan = next.is(Trait.ROOF) ? cottage : next.kiln() ? stone : next.is(Trait.DOOR) ? shut : open;
            running.add(new Run(next, plan, new BlockPos(100 + 64 * plots++, SiteStage.FLOOR, 0), List.of(free.removeFirst(), free.removeFirst())));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (!advance(server, level, run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        LOG.info("LAB_RESULT scene=resume cases={} failed={}", plots, failed);
        SiteStage.check(REPORT || failed.isEmpty(), "Not cleaned up as before a restart: " + failed);
        return true;
    }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        if (run.age == 1) {
            stage(server, level, run);
            return false;
        }
        if (run.age < 20) return false;
        if (run.build == null) begin(server, run);
        for (var a : run.crew) {
            SiteStage.player(server, a).getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(a, -1) != run.age) continue;
            run.build.transfer(a, a);
            work(server, run, a);
        }
        // The next restart comes as soon as the crew has gone over its site once.
        if (run.left > 0 && scanned(run.build) && (!run.work.is(Trait.SMELT) || cooking(level, run))) {
            run.left--;
            run.build.checkpoint();
            var had = goods(server, level, run);
            run.forgotten = Math.max(run.forgotten, run.audit.forgotten(run.archive.sites()).size());
            if (run.left > 0) {
                run.build.pause();
                tasks.claims().releaseYard(run.build);
                for (var a : run.crew) tasks.cancel(a, SiteStage.player(server, a));
                run.build = null;
                run.again.clear();
                forget(server, level, run);
                var has = goods(server, level, run);
                if (!had.equals(has)) run.lost = "restart " + had + " to " + has;
                return false;
            }
        }
        boolean built = run.build.built();
        if (run.build.active() && run.age < BUDGET) return false;
        if (built && forgotten(level, run) && run.tidied++ < TIDY) {
            tidy(server, run);
            return false;
        }
        // The crew says so. The world must say the same, in this very tick.
        var order = run.audit.orders().getFirst();
        var problems = new ArrayList<>(run.audit.finished(order));
        problems.addAll(run.audit.dug());
        boolean closed = run.archive.sites().stream().allMatch(SchematicArchive.Site::complete);
        var goods = goods(server, level, run);
        if (goods.getFirst() < run.goods.getFirst()) run.lost += " stone " + run.goods + " to " + goods;
        if (run.work.is(Trait.OWNER)) {
            var oven = level.getBlockEntity(run.origin.offset(KILN)) instanceof FurnaceBlockEntity box
                    ? java.util.stream.IntStream.range(0, 3).mapToObj(slot -> box.getItem(slot).toString()).toList() : List.of("no furnace");
            LOG.info("LAB_OVEN case={} holds={}", run.work.name, oven);
            // One stone in the fire, three done. The fire turns that into four, and takes one coal.
            if (!List.of(List.of("1 minecraft:cobblestone", "1 minecraft:coal", "3 minecraft:stone"),
                    List.of("0 minecraft:air", "1 minecraft:coal", "4 minecraft:stone")).contains(oven)) run.lost += " the owner's " + oven;
        }
        boolean good = built && closed && problems.isEmpty() && run.lost.isEmpty();
        // Given up: not built, not sent for again by the server, and the receipt still names what the next crew has to look for.
        if (run.work.is(Trait.HOPELESS)) good = !built && !run.build.active() && !closed && run.archive.sites().stream().noneMatch(SchematicArchive.Site::running)
                && run.audit.forgotten(run.archive.sites()).isEmpty() && run.build.status().contains("stopped") && run.build.status().contains("cannot get at");
        LOG.info("LAB_RESULT scene=resume case={} good={} built={} receiptClosed={} ticks={} standing={}/{} receiptLost={} goods={}>{} lost=\"{}\" {} {}", run.work.name, good,
                built, closed, run.age, run.audit.standing(order), order.targets(), run.forgotten, run.goods, goods, run.lost, SiteAudit.tally(problems), problems.stream().limit(6).toList());
        if (!good) {
            failed.add(run.work.name);
            LOG.info("LAB_LAST case={} status=\"{}\" crew={}", run.work.name, run.build.status(), run.build.actions());
        }
        if (!built) run.build.pause();
        for (var a : run.crew) tasks.cancel(a, SiteStage.player(server, a));
        tasks.claims().releaseYard(run.build);
        run.archive.close();
        return true;
    }

    /** A furnace that the crew set up or took over, and that somebody without other work packs later. */
    private static boolean forgotten(ServerLevel level, Run run) {
        if (run.work.is(Trait.ADOPTED)) return level.getBlockState(run.origin.offset(KILN)).is(Blocks.FURNACE);
        if (!run.work.is(Trait.OWNER)) return false;
        for (var pos : BlockPos.betweenClosed(run.origin.offset(-12, 0, -12), run.origin.offset(16, 8, 18)))
            if (level.getBlockState(pos).is(Blocks.FURNACE) && FieldKilns.crews(level, pos)) return true;
        return false;
    }

    /** What the server gives idle residents to do once the yard is free. The scene keeps them in manual mode, so it asks itself,
     * but not in the one tick out of eight in which they also look about for furnaces. That chance would hide a forgotten one. */
    private void tidy(MinecraftServer server, Run run) {
        if (run.tidied == 1) {
            tasks.claims().releaseYard(run.build);
            for (var a : run.crew) tasks.cancel(a, SiteStage.player(server, a));
        }
        for (var a : run.crew) {
            if (tasks.busy(a) || (server.getTickCount() / 10 + SiteStage.player(server, a).getId()) % 8 == 0) continue;
            var job = tasks.claims().kilns.collect(tasks, SiteStage.player(server, a));
            if (job != null) tasks.start(a, SiteStage.player(server, a), UUID.randomUUID(), job, result -> {});
        }
    }

    private void stage(MinecraftServer server, ServerLevel level, Run run) {
        var plan = run.plan;
        var standing = new LinkedHashMap<>(hut(run.work).blocks());
        standing.keySet().removeIf(at -> due(run.work, at.getX(), at.getY(), at.getZ()));
        SiteStage.stand(level, run.origin, standing);
        run.audit = new SiteAudit(level, List.of());
        run.audit.house(plan, run.origin);
        // What the crew must leave alone counts as the ground it found. Its own steps do not.
        if (run.work.is(Trait.KEPT)) SiteStage.stand(level, run.origin, run.work.standing);
        run.audit.remember();
        if (!run.work.is(Trait.KEPT)) SiteStage.stand(level, run.origin, run.work.standing);
        for (int i = 0; i < run.crew.size(); i++) {
            var p = SiteStage.player(server, run.crew.get(i));
            SiteStage.put(p, run.work.is(Trait.ROOF) ? run.origin.offset(4 + i, 0, -2) : run.origin.offset(1 + 2 * i, 0, 10));
            SiteStage.kit(p, run.work.is(Trait.HOPELESS) ? Map.of("oak_planks", 5, "iron_pickaxe", 1)
                    : run.work.is(Trait.ROOF) ? Map.of("sandstone", 4, "dirt", 24, "iron_pickaxe", 1, "stone_shovel", 1)
                    : run.work.kiln() ? Map.of("cobblestone", 16, "coal", 4, "dirt", 8, "iron_pickaxe", 1, "stone_shovel", 1) : Map.of("oak_planks", 16, "dirt", 8, "iron_pickaxe", 1, "stone_shovel", 1));
        }
        if (run.work.kiln()) {
            var at = run.origin.offset(KILN);
            var oven = (FurnaceBlockEntity) level.getBlockEntity(at);
            if (!run.work.is(Trait.OWNER)) ((StorageMark) oven).olympus$placed(Long.MIN_VALUE);
            else SiteStage.give(SiteStage.player(server, run.crew.getFirst()), "furnace", 1);
            if (!run.work.is(Trait.SMELT)) {
                oven.setItem(0, new ItemStack(Items.COBBLESTONE));
                oven.setItem(1, new ItemStack(Items.COAL, 2));
                oven.setItem(2, new ItemStack(Items.STONE, 3));
                FieldKilns.leave(level, at, true);
            }
        }
        run.goods = goods(server, level, run);
        var done = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            if (!due(run.work, target.x(), target.y(), target.z())) done.set(t);
        }
        var listed = run.work.listed.entrySet().stream().map(e -> {
            var at = run.origin.offset(e.getKey());
            return e.getValue().endsWith("crafting_table") ? List.of(at.getX(), at.getY(), at.getZ(), 1) : List.of(at.getX(), at.getY(), at.getZ());
        }).toList();
        run.archive = new SchematicArchive(Path.of(file(run)));
        run.archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name, run.origin.getX(), run.origin.getY(), run.origin.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(done), listed, false, true));
    }

    /** Somebody has put stone and coal in, and it burns. */
    private static boolean cooking(ServerLevel level, Run run) {
        var at = run.origin.offset(KILN);
        return level.getBlockEntity(at) instanceof FurnaceBlockEntity oven && !oven.getItem(0).isEmpty()
                && level.getBlockState(at).getValue(BlockStateProperties.LIT);
    }

    /** The furnace goes through a save and the crew forgets what it put in, as in a restart. */
    private void forget(MinecraftServer server, ServerLevel level, Run run) {
        var loads = tasks.claims().loads;
        for (var pos : BlockPos.betweenClosed(run.origin.offset(-12, 0, -12), run.origin.offset(16, 8, 18)))
            if (level.getBlockEntity(pos) instanceof FurnaceBlockEntity oven) {
                var at = pos.immutable();
                var cell = SiteKiln.cell(at);
                if (loads.known(cell)) loads.forget(loads.learn(cell, cell, cell, false, server.getTickCount()));
                level.setBlockEntity(BlockEntity.loadStatic(at, level.getBlockState(at), oven.saveWithFullMetadata(level.registryAccess()), level.registryAccess()));
            }
    }

    /** Stone, raw or smelted, and coal: in the packs of this crew, in its furnace, on the ground and in the path. A furnace is worth eight. */
    private static List<Integer> goods(MinecraftServer server, ServerLevel level, Run run) {
        int[] n = new int[2];
        Consumer<ItemStack> count = stack -> {
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            if (id.equals("cobblestone") || id.equals("stone")) n[0] += stack.getCount();
            if (id.equals("furnace")) n[0] += 8 * stack.getCount();
            if (id.equals("coal")) n[1] += stack.getCount();
        };
        for (var a : run.crew) {
            var p = SiteStage.player(server, a);
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) count.accept(p.getInventory().getItem(i));
            count.accept(p.containerMenu.getCarried());
        }
        for (var pos : BlockPos.betweenClosed(run.origin.offset(-12, 0, -12), run.origin.offset(16, 8, 18))) {
            var state = level.getBlockState(pos);
            if (state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE)) n[0]++;
            if (!state.is(Blocks.FURNACE)) continue;
            n[0] += 8;
            if (level.getBlockEntity(pos) instanceof Container box) for (int i = 0; i < box.getContainerSize(); i++) count.accept(box.getItem(i));
        }
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(24))) count.accept(drop.getItem());
        return List.of(n[0], n[1]);
    }

    /** A new builder object that knows nothing but the receipt, as after a restart. */
    private void begin(MinecraftServer server, Run run) {
        var plan = run.plan;
        var resume = run.archive.resume(plan.fingerprint, run.origin.getX(), run.origin.getY(), run.origin.getZ());
        run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, run.archive, SchematicRecipes.capture(server), resume);
        tasks.claims().reserveYard(run.build, run.build.area());
        for (var a : run.crew) work(server, run, a);
    }

    private void work(MinecraftServer server, Run run, Agent agent) {
        var build = run.build;
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), result -> {
            if (build != run.build) return;
            build.finished(result);
            // The manager sends a builder again after a failed shift.
            if (!result.status().equals("succeeded") && !build.built() && build.active()) run.again.put(agent, run.age + 60);
        });
    }

    private static boolean scanned(SchematicBuild build) {
        try {
            var field = SchematicBuild.class.getDeclaredField("scannedAll");
            field.setAccessible(true);
            return field.getBoolean(build);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static String file(Run run) { return "resume-" + run.work.name + "-" + run.origin.getX() + ".json"; }
}
