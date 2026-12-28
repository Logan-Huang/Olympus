package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The awkward cases of shared storage, one after the other with one resident: a player's chest joined to ours, a player's things
 * in ours, an old house, a house that is full, a door that is shut, and a furnace whose building site has ended.
 */
public final class HomeEdgeProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FEET = 65;
    private static final BlockPos HOUSE = new BlockPos(0, FEET, 10), OPEN = new BlockPos(-20, FEET, 0), BARE = new BlockPos(28, FEET, 10);
    private final Agent agent = new Agent("Atlas", "Atlas");
    private boolean called, ready;
    private int waited, index, ticks, settle;
    private Skill skill;
    private Skill.Outcome outcome;
    private Tasks tasks;
    private MinecraftServer server;
    private ServerLevel level;
    private EntityPlayerMPFake p;
    private BlockPos added;

    /** One step: something to do, or null for nothing, and what must be true afterwards. */
    private record Step(String name, Supplier<Skill> act, Runnable after, int limit) {}
    private List<Step> steps;

    @Override public int limit() { return 24_000; }

    @Override public boolean tick(MinecraftServer current, Consumer<String> command) {
        server = current;
        level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            HomeStoreProbe.plateau(level);
            command.accept("spawn Atlas");
            return false;
        }
        p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
        if (p == null || !p.onGround()) {
            check(++waited < 3000, "Nobody joined");
            return false;
        }
        p.getFoodData().setFoodLevel(20);
        if (!ready) {
            if (++waited % 40 == 1) command.accept("mode Atlas manual");
            if (waited < 80) return false;
            ready = true;
            tasks = StockProbe.tasks();
            steps = all();
            TwinStage.put(p, new BlockPos(0, FEET, 0));
            return false;
        }
        if (settle-- > 0) return false;
        if (index >= steps.size()) {
            LOG.info("LAB_RESULT case=home-edges passed={} wrong={}", steps.size() - wrong.size(), wrong);
            check(wrong.isEmpty(), wrong.toString());
            return true;
        }
        var step = steps.get(index);
        try { return tick(step); }
        catch (AssertionError failed) {
            LOG.info("LAB_CASE {} FAILED {}", step.name, failed.getMessage());
            wrong.add(step.name);
            if (skill != null) skill.stop(p);
            next();
            return false;
        }
    }

    private final List<String> wrong = new java.util.ArrayList<>();

    private void next() {
        skill = null;
        ticks = 0;
        settle = 10;
        index++;
    }

    private boolean tick(Step step) {
        if (ticks == 0) {
            skill = step.act.get();
            outcome = null;
        }
        if (skill != null) {
            check(++ticks < step.limit, step.name + " took too long: " + skill.detail() + " at " + p.blockPosition().toShortString());
            outcome = skill.tick(p);
            if (outcome == Skill.Outcome.RUNNING) return false;
            skill.stop(p);
        }
        String detail = skill == null ? "nothing to do" : outcome + " " + skill.detail();
        try { step.after.run(); }
        catch (AssertionError wrong) { throw new AssertionError(step.name + ": " + wrong.getMessage() + " after " + detail, wrong); }
        LOG.info("LAB_CASE {} ok ticks={} {}", step.name, ticks, detail);
        next();
        return false;
    }

    /** Everything, or the cases about the doors alone. */
    private List<Step> all() {
        String only = System.getProperty("olympus.test.labCase", "");
        // With a name that it did not know it played the house alone and passed.
        if (only.equals("all")) only = "";
        if (!only.isEmpty() && !only.equals("open")) throw new IllegalArgumentException("No case of the name " + only);
        var all = new java.util.ArrayList<>(only.isEmpty() ? steps() : List.of(new Step("a house", () -> { old(HomeStoreProbe.archive(), HomeStoreProbe.house("Edge-lab"), HOUSE); return null; }, () -> {}, 10)));
        if (only.isEmpty() || only.equals("open")) all.addAll(doorway());
        return all;
    }

    private List<Step> steps() {
        var ledger = tasks.storage();
        var one = OPEN;
        var beside = OPEN.east();
        var archive = HomeStoreProbe.archive();
        var spec = HomeStoreProbe.house("Edge-lab");
        var single = HOUSE.offset(6, 1, 7);
        var left = HOUSE.offset(2, 1, 7);
        return List.of(
                new Step("a chest in the open", () -> { stand(one.north(2)); TwinStage.give(p, "chest", 2); TwinStage.give(p, "tuff", 64); return tasks.place("chest", one); },
                        () -> check(ledger.owns(p, one) && tasks.homes.loose(ledger.remembered(p, one)) == true, "ours and loose"), 200),
                new Step("filling it", () -> new AtBlock(tasks.claims(), one, Transfer.stow("tuff", 64, one, ledger)),
                        () -> check(box(one).getItem(0).getCount() == 64 && !ledger.remembered(p, one).mixed(), "credited"), 200),
                new Step("packing a full chest", () -> new PackBox(tasks.claims(), ledger, one),
                        () -> check(outcome == Skill.Outcome.FAILED && level.getBlockState(one).is(Blocks.CHEST), "it stays"), 100),
                // A player extends our chest. Nobody of the crew opens the pair, and nobody forgets the half that is ours.
                new Step("a player's half", () -> { join(one, beside); return null; }, () -> {
                    check(!ledger.owns(p, one) && !ledger.owns(p, beside), "hands off the pair");
                    check(ledger.remembered(p, one) != null, "ours is not forgotten");
                    level.setBlock(beside, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    level.setBlock(one, level.getBlockState(one).setValue(ChestBlock.TYPE, ChestType.SINGLE), Block.UPDATE_ALL);
                    check(ledger.owns(p, one), "ours again");
                }, 10),
                new Step("a player's things in ours", () -> { box(one).setItem(9, new ItemStack(TwinStage.item("diamond"), 3)); return new AtBlock(tasks.claims(), one, new StockCheck(ledger, one)); },
                        () -> check(ledger.remembered(p, one).mixed() && !tasks.homes.loose(ledger.remembered(p, one)), "it is left where it is"), 200),
                new Step("emptying a mixed chest", () -> new AtBlock(tasks.claims(), one, new TakeAll(ledger, one)),
                        () -> check(held("diamond") == 0 && box(one).getItem(9).getCount() == 3, "the player's things stay"), 200),
                // The house of an earlier version, with something in the single chest.
                new Step("an old house", () -> { old(archive, spec, HOUSE); box(single).setItem(0, new ItemStack(TwinStage.item("iron_ingot"), 5)); stand(HOUSE.offset(4, 0, -6)); p.getInventory().clearContent(); return tasks.homes.look(agent, p, tasks); }, () -> {
                    for (var pos : List.of(left, left.east(), HOUSE.offset(7, 1, 4))) check(entry(pos) != null && !entry(pos).home().isEmpty(), "on record " + pos.toShortString());
                    check(entry(single) == null && box(single).getItem(0).getCount() == 5, "a chest with a player's iron stays private");
                    check(ledger.left().size() == 1 && !tasks.homes.unshared().isEmpty(), "and is remembered as such");
                    check(!open(), "the door is shut again");
                    check(ledger.surveyed().size() == 1, "asked once");
                    check(tasks.homes.look(agent, p, tasks) == null, "nobody opens it a second time");
                }, 3000),
                new Step("the owner shares the house", () -> { LOG.info("LAB_SHARE {}", tasks.homes.share(HOUSE.offset(4, 1, 4))); stand(HOUSE.offset(4, 0, -6)); return tasks.homes.look(agent, p, tasks); }, () -> {
                    check(entry(single) != null && ledger.left().isEmpty(), "on record now");
                    check(entry(single).credited().isEmpty() && entry(single).items().get("iron_ingot") == 5, "the iron is still not ours");
                    check(tasks.homes.fetch(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, Map.of("iron_ingot", 5))) == null, "nobody takes it");
                    check(!open(), "the door is shut again");
                }, 3000),
                new Step("a load for the pair", () -> { pack("andesite", 20); fill(single); fill(HOUSE.offset(7, 1, 4)); fill(left.east()); stand(HOUSE.offset(4, 0, -6)); return unload(); }, () -> {
                    check(held("andesite") == 0, "all of it is stored, " + held("andesite") + " left");
                    check(entry(left).credited().getOrDefault("andesite", 0) == 20 * 64 && ledger.fresh(entry(left)), "credited to one half: " + entry(left));
                }, 3000),
                new Step("fetching out of the pair", () -> { p.getInventory().clearContent(); return tasks.homes.fetch(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, Map.of("andesite", 40))); },
                        () -> check(held("andesite") == 40 && entry(left).credited().get("andesite") == 20 * 64 - 40, "forty and no more " + held("andesite")), 3000),
                new Step("a full house", () -> { pack("granite", 6); TwinStage.give(p, "chest", 1); fill(left); stand(HOUSE.offset(4, 0, -6)); return unload(); }, () -> {
                    var more = ledger.entries().stream().filter(e -> e.credited().containsKey("granite")).toList();
                    check(more.size() == 1 && more.getFirst().credited().get("granite") == 6 * 64 && !more.getFirst().home().isEmpty(), "one more chest indoors " + more);
                    var at = more.getFirst().pos();
                    check(at.getX() > HOUSE.getX() && at.getX() < HOUSE.getX() + 8 && at.getZ() > HOUSE.getZ() && at.getZ() < HOUSE.getZ() + 8, "indoors at " + at.toShortString());
                    check(level.getBlockState(at).getValue(ChestBlock.TYPE) == ChestType.SINGLE, "on its own");
                }, 4000),
                new Step("shut in", () -> { stand(HOUSE.offset(4, 1, 4)); return tasks.homes.leave(p); },
                        () -> check(outcome == Skill.Outcome.SUCCESS && p.getZ() < HOUSE.getZ() && !open(), "out and the door shut"), 1500),
                // Every box in there is known to be full now, and another house has none at all.
                new Step("full to the last slot", () -> { added = ledger.entries().stream().filter(e -> e.credited().containsKey("granite")).findFirst().orElseThrow().pos();
                        fill(added); stand(added.north(added.getZ() > HOUSE.getZ() + 4 ? 1 : -1)); return new AtBlock(tasks.claims(), added, new StockCheck(ledger, added)); },
                        () -> check(tasks.homes.room(entry(added), "granite") == 0, "full"), 300),
                new Step("a second one from outside", () -> { pack("granite", 3); TwinStage.give(p, "chest", 1); stand(HOUSE.offset(4, 0, -6)); return unload(); }, () -> {
                    check(held("granite") == 0 && held("chest") == 0, "all stored, " + held("granite") + " left");
                    // The filling up in the step before was not the crew's, so nothing in the first one is to its credit any more.
                    var both = ledger.entries().stream().filter(e -> e.items().containsKey("granite") && inside(HOUSE, e.pos())).toList();
                    check(both.size() == 2 && both.stream().allMatch(e -> e.pos().equals(added) ? e.credited().isEmpty() && e.items().get("granite") == 6 * 64 && tasks.homes.room(e, "granite") == 0
                            : e.credited().equals(Map.of("granite", 3 * 64)) && e.items().equals(e.credited())), "two of them indoors " + both);
                    check(!open(), "the door is shut again");
                }, 4000),
                new Step("a house without a chest", () -> {
                    var bare = new java.util.LinkedHashMap<>(spec.blocks());
                    bare.values().removeIf(state -> state.contains("chest[") || state.contains("barrel["));
                    old(archive, new SchematicProbe.Spec("Bare-lab", 9, 5, 9, bare), BARE);
                    pack("diorite", 3);
                    TwinStage.give(p, "chest", 1);
                    stand(BARE.offset(4, 0, -6));
                    return unload();
                }, () -> check(ledger.entries().stream().filter(e -> e.credited().getOrDefault("diorite", 0) == 3 * 64 && inside(BARE, e.pos())
                        && !e.home().isEmpty()).count() == 1 && !open(BARE), "its first chest"), 4000),
                // A furnace that a site of this crew sent for, with a load in it, after the site has ended.
                new Step("a furnace for a site", () -> {
                    p.getInventory().clearContent();
                    stand(new BlockPos(-30, FEET, 20));
                    for (var item : List.of("furnace", "crafting_table", "iron_pickaxe")) TwinStage.give(p, item, 1);
                    TwinStage.give(p, "sand", 8);
                    TwinStage.give(p, "coal", 1);
                    tasks.claims().loads.install(SITE, p.getUUID(), 8, server.getTickCount());
                    return Workshop.furnace(tasks, p, Direction.SOUTH, null);
                }, () -> check(KilnArchive.of(level).stands().stream().anyMatch(s -> s.site().equals(SiteKiln.pos(SITE))), "on record"), 400),
                new Step("a load in it", () -> {
                    var kiln = tasks.claims().loads.at(SiteKiln.cell(stand().at()));
                    return new KilnVisit(tasks, kiln, KilnMenu.fill(tasks.claims().loads, kiln, "glass", "sand", 8, new SmeltPlan.Fuel("coal", 1)));
                }, () -> check(tasks.claims().loads.loaded(SiteKiln.cell(stand().at())), "burning"), 400),
                new Step("its site has ended", () -> { stand(new BlockPos(-8, FEET, 34)); return waiting(() -> tasks.claims().kilns.collect(tasks, p), 4000); },
                        // Nobody waits for the fire of a site that has ended. What is still sand comes along as sand.
                        () -> check(KilnArchive.of(level).stands().isEmpty() && held("furnace") == 1 && held("glass") + held("sand") == 8, "glass, sand and furnace came along"), 6000),
                // The same from before the furnaces were on record: one raw stone burning, three done, and nobody knows of it. The raw one comes along as it is.
                new Step("a forgotten furnace", () -> { oven(true); return waiting(() -> tasks.claims().kilns.collect(tasks, p), 5000); },
                        () -> check(level.getBlockState(OVEN).isAir() && held("furnace") == 1 && held("stone") >= 3 && held("stone") + held("cobblestone") == 4 && held("coal") == 1,
                                "stone, coal and furnace came along, " + held("stone") + " " + held("cobblestone") + " " + held("coal")), 7000),
                // The last hand in this one was a player's. The raw stone in it burns to a fourth one.
                new Step("a furnace a player uses", () -> { oven(false); return idle(1500); },
                        () -> check(level.getBlockState(OVEN).is(Blocks.FURNACE) && box(OVEN).getItem(2).getCount() >= 3 && held("stone") == 0 && KilnArchive.of(level).stands().isEmpty(), "nobody touches it"), 2000));
    }

    /** Somebody has left the door open. For whoever neither is in the house nor goes there it is a wall. */
    private List<Step> doorway() {
        BlockPos front = HOUSE.offset(4, 0, -6), behind = HOUSE.offset(4, 0, 11), room = HOUSE.offset(4, 1, 4), aside = HOUSE.offset(2, 0, -4);
        return List.of(
                new Step("a walk past an open door", () -> { ajar(); stand(front); return passing(new Walk(behind, 0.6)); },
                        () -> check(outcome == Skill.Outcome.SUCCESS && indoors == 0, "round the house, ticks inside " + indoors), 1500),
                new Step("a step past an open door", () -> { ajar(); stand(aside); return passing(bare(HOUSE.offset(6, 0, 11))); },
                        () -> check(indoors == 0, "not through the house, ticks inside " + indoors), 700),
                new Step("a walk into an open house", () -> { ajar(); stand(front); return passing(new Walk(room, 0.6)); },
                        () -> check(outcome == Skill.Outcome.SUCCESS && inside(HOUSE, p.blockPosition()), "in the room"), 1500),
                new Step("a walk out of an open house", () -> { ajar(); stand(room); return passing(new Walk(behind, 0.6)); },
                        () -> check(outcome == Skill.Outcome.SUCCESS && !inside(HOUSE, p.blockPosition()), "out and round the house"), 1500));
    }

    private int indoors;

    private void ajar() {
        for (int up = 1; up <= 2; up++) {
            var half = HOUSE.offset(4, up, 0);
            level.setBlock(half, level.getBlockState(half).setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true), Block.UPDATE_CLIENTS);
        }
    }

    /** Counts the ticks that the body spends in the house. */
    private Skill passing(Skill walk) {
        indoors = 0;
        return new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                if (inside(HOUSE, actor.blockPosition())) indoors++;
                return walk.tick(actor);
            }
            @Override public String detail() { return walk.detail() + ", ticks inside " + indoors; }
            @Override public void stop(EntityPlayerMPFake actor) { walk.stop(actor); }
        };
    }

    /** The feet alone, as a builder uses them for the last blocks to a place of work. */
    private Skill bare(BlockPos feet) {
        return new Skill() {
            private final Navigator route = new Navigator();
            private Navigator.Result last;
            private int age;
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                last = route.leg(actor, net.minecraft.world.phys.Vec3.atBottomCenterOf(feet), true);
                if (last == Navigator.Result.ARRIVED) return Outcome.SUCCESS;
                return last == Navigator.Result.WALKING && ++age < 600 ? Outcome.RUNNING : Outcome.FAILED;
            }
            @Override public String detail() { return "step " + last; }
            @Override public void stop(EntityPlayerMPFake actor) { route.stop(actor); }
        };
    }

    private void oven(boolean ours) {
        p.getInventory().clearContent();
        TwinStage.give(p, "iron_pickaxe", 1);
        stand(OVEN.offset(1, 0, 4));
        level.setBlock(OVEN, Blocks.FURNACE.defaultBlockState().setValue(net.minecraft.world.level.block.FurnaceBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
        ((StorageMark) level.getBlockEntity(OVEN)).olympus$placed(Long.MIN_VALUE);
        box(OVEN).setItem(0, new ItemStack(TwinStage.item("cobblestone")));
        box(OVEN).setItem(1, new ItemStack(TwinStage.item("coal"), 2));
        box(OVEN).setItem(2, new ItemStack(TwinStage.item("stone"), 3));
        if (ours) FieldKilns.leave(level, OVEN, true);
    }

    /** What the idle order offers in that time, done as offered. */
    private Skill idle(int ticks) {
        return new Skill() {
            private final Skill offers = waiting(() -> tasks.claims().kilns.collect(tasks, p), ticks + 1);
            private int age;
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                offers.tick(actor);
                return ++age < ticks ? Outcome.RUNNING : Outcome.SUCCESS;
            }
            @Override public String detail() { return offers.detail(); }
            @Override public void stop(EntityPlayerMPFake actor) { offers.stop(actor); }
        };
    }

    private static final BlockPos OVEN = new BlockPos(-32, FEET, -8);
    private static final SchematicRoute.Cell SITE = new SchematicRoute.Cell(-40, FEET, 20);

    private KilnArchive.Stand stand() { return KilnArchive.of(level).stands().getLast(); }

    /** Ask every twenty ticks as the idle order does, until the furnace is off the list. */
    private Skill waiting(Supplier<Skill> next, int most) {
        return new Skill() {
            private Skill current;
            private int age;
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                if (++age > most) return Outcome.FAILED;
                if (current != null) {
                    if (current.tick(actor) == Outcome.RUNNING) return Outcome.RUNNING;
                    LOG.info("LAB_TRY {}", current.detail());
                    current.stop(actor);
                    current = null;
                    return KilnArchive.of(level).stands().isEmpty() && HomeStores.count(actor, "furnace") > 0 ? Outcome.SUCCESS : Outcome.RUNNING;
                }
                if (age % 20 == 0) current = next.get();
                return Outcome.RUNNING;
            }
            @Override public String detail() { return current == null ? "waiting" : current.detail(); }
            @Override public void stop(EntityPlayerMPFake actor) { if (current != null) current.stop(actor); }
        };
    }

    private Skill unload() {
        var trip = tasks.homes.unload(agent, p, tasks, actor -> {
            for (var id : List.of("andesite", "granite", "diorite")) if (HomeStores.count(actor, id) > 0) return new HomeChest.Gift(id, Math.min(64, HomeStores.count(actor, id)));
            return null;
        });
        check(trip != null, "No building takes it");
        return trip;
    }

    private void old(SchematicArchive archive, SchematicProbe.Spec spec, BlockPos at) {
        var order = TwinStage.order(server, spec, at, spec.blocks());
        TwinStage.raise(level, order);
        var all = new java.util.BitSet();
        all.set(0, order.plan().targets.size());
        var site = new SchematicArchive.Site(order.plan().fingerprint, order.plan().name, at.getX(), at.getY(), at.getZ(), 9, 5, 9,
                order.plan().targets.size(), SchematicArchive.encode(all), List.of(), true, false);
        archive.record(site);
        tasks.homes.receipt(HomeStores.key(site), "Edge lab", HomeStores.boxes(order.plan(), at, all));
    }

    /** Rock in every slot that is still free, put there by the crew as far as the ledger is concerned: the count is read at the next look. */
    private void fill(BlockPos pos) {
        var box = box(pos);
        for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).isEmpty()) box.setItem(i, new ItemStack(TwinStage.item("cobblestone"), 64));
    }

    private void join(BlockPos a, BlockPos b) {
        // Both face north. East is the left half's side.
        level.setBlock(b, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, level.getBlockState(a).getValue(ChestBlock.FACING)), Block.UPDATE_ALL);
        var facing = level.getBlockState(a).getValue(ChestBlock.FACING);
        boolean right = facing.getClockWise() == Direction.EAST;
        if (facing.getAxis() != Direction.Axis.Z) throw new AssertionError("The chest faces " + facing);
        level.setBlock(a, level.getBlockState(a).setValue(ChestBlock.TYPE, right ? ChestType.LEFT : ChestType.RIGHT), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(b, level.getBlockState(b).setValue(ChestBlock.TYPE, right ? ChestType.RIGHT : ChestType.LEFT), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        check(BoxSlots.mate(level, a) != null && BoxSlots.mate(level, b) != null, "a real pair");
    }

    private void pack(String id, int stacks) {
        p.getInventory().clearContent();
        for (int i = 0; i < stacks; i++) TwinStage.give(p, id, 64);
    }

    private void stand(BlockPos feet) { TwinStage.put(p, feet); }
    private boolean open() { return open(HOUSE); }
    private boolean open(BlockPos house) { return level.getBlockState(house.offset(4, 1, 0)).getValue(DoorBlock.OPEN); }
    private static boolean inside(BlockPos house, BlockPos at) {
        return at.getX() > house.getX() && at.getX() < house.getX() + 8 && at.getZ() > house.getZ() && at.getZ() < house.getZ() + 8;
    }
    private BaseContainerBlockEntity box(BlockPos pos) { return (BaseContainerBlockEntity) level.getBlockEntity(pos); }
    private StorageLedger.Entry entry(BlockPos pos) { return tasks.storage().known(StorageLedger.Location.of(p, pos)); }
    private int held(String id) { return HomeStores.count(p, id); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
