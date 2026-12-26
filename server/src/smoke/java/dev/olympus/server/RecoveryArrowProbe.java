package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Borrow by default. -PlabCase=portable, blocked, cancel (menu), cancelCut or cancelMined (before pickup). */
public final class RecoveryArrowProbe implements SiteLab {
    private static final BlockPos FEET = new BlockPos(40, 67, 8), TABLE = FEET.east(2);
    private static final List<BlockPos> LANDINGS = List.of(FEET.north(), FEET.east(), FEET.south(), FEET.west());
    private final String scene = System.getProperty("olympus.test.labCase", "borrowed");
    private final boolean cancel = scene.equals("cancel"), cancelCut = scene.equals("cancelCut"),
            cancelMined = scene.equals("cancelMined");
    private final boolean blocked = scene.equals("blocked"),
            portable = blocked || scene.equals("portable") || cancel || cancelCut || cancelMined;
    private final Agent patient = new Agent("Ares", "Ares"), helper = new Agent("Atlas", "Atlas");
    private final List<Agent> crew = List.of(patient, helper);
    private final RecoverySearch search = new RecoverySearch();
    private EntityPlayerMPFake p, donor;
    private Tasks tasks;
    private ItemStack[] before;
    private CraftingMenu opened;
    private MealRun delivery;
    private Skill holder;
    private BlockPos placed;
    private int opportunities, recovered, stopped;
    private int ticks = -1, openedAt, first, paid;
    private boolean waited;

    @Override public int limit() { return 1400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks < 0) {
            for (var a : crew) command.accept("spawn " + a.alias());
            ticks = 0;
            return false;
        }
        if (ticks == 0) {
            if (!SiteStage.here(server, crew)) return false;
            for (var a : crew) command.accept("mode " + a.alias() + " manual");
            stage(server);
        }
        if (++ticks <= 10) return false;
        int now = ticks - 10;
        check(p.isAlive() && p.onGround() && p.blockPosition().equals(FEET) && !tasks.busy(patient)
                && !tasks.busy(helper) && p.getFoodData().getFoodLevel() == 0, "Unexpected job, movement or meal");
        if (now == 1) {
            if (portable) checkLanding();
            else busyControl();
        }
        if (portable) check(Survival.allowed(patient, p) && Protection.permits(p, FEET)
                && p.position().distanceToSqr(Vec3.atBottomCenterOf(FEET)) < 1e-6
                && !p.isInLiquid() && !p.isOnFire() && !p.isPassenger(), "Unsafe patient");
        if (stopped > 0) return afterStop(now);
        if (delivery != null) return deliver(now);
        if (paid == 0 || portable && recovered == 0) {
            // One actual search owns the manual patient's inputs and the 400-tick eligibility clock.
            search.tick(p, tasks, tasks.settlement, false, now, now, patient, () -> null);
            waited |= search.detail().contains("waiting for space for a ration");
            // Observe actual full-pack cache retries after the grace period, without driving the decision.
            if (portable && now > 400 && opened == null
                    && TwinSitesProbe.<Integer>field(RecoverySearch.class, search, "nextCache") == now + 200) {
                opportunities++;
                Olympus.LOG.info("LAB_PROGRESS scene=recoveryArrow case={} tick={} retry={} detail={} tables={} free={}",
                        scene, now, opportunities, search.detail(), p.getInventory().countItem(Items.CRAFTING_TABLE),
                        p.getInventory().getFreeSlot());
            }
            if (portable && placed == null && p.getStats().getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) > 0) {
                placed = LANDINGS.stream().filter(pos -> p.level().getBlockState(pos).is(Blocks.CRAFTING_TABLE))
                        .findFirst().orElse(null);
                check(!blocked && placed != null && waited && opportunities > 0, "Early or invalid placement");
            }
            if (p.containerMenu instanceof CraftingMenu bench) {
                var table = portable ? placed : TABLE;
                check(now > 400 && waited && table != null && !tasks.claims().availableStation(p, table),
                        "Early or unclaimed table");
                if (opened == null) {
                    opened = bench;
                    openedAt = now;
                    verify(0, false);
                    if (cancel) return interrupt(now);
                } else {
                    check(bench == opened && first == 0, "Repeated or replaced table");
                    verify(1, false);
                    first = now;
                }
                return false;
            }
            if (opened == null) {
                verify(0, false);
                if (blocked && now >= 900) {
                    check(waited && opportunities >= 2 && donor.getInventory().countItem(Items.BREAD) == 2,
                            "Blocked control did not exercise the search");
                    tasks.claims().release(holder);
                    check(LANDINGS.stream().allMatch(pos -> tasks.claims().availableStation(p, pos)), "Claim leaked");
                    Olympus.LOG.info("LAB_RESULT scene=recoveryArrow case=blocked retries={} tables=5 free=0 paid=0",
                            opportunities);
                    return true;
                }
                check(now < 900, "No station opened case=" + scene + " retries=" + opportunities
                        + " placed=" + placed + " " + search.detail() + " at " + p.position());
                return false;
            }
            check(first > openedAt && now > first, "Interrupted before both payments");
            if (paid == 0) paid = now;
        }
        verify(2, false);
        if (cancelCut || cancelMined) {
            check(now < paid + 100, "Never observed the requested interruption point " + scene);
            if (cancelCut && destroying()) {
                check(placed.equals(TwinSitesProbe.field(ServerPlayerGameMode.class, p.gameMode, "destroyPos"))
                        && p.getMainHandItem().is(Items.DIAMOND_AXE), "Wrong cut in progress");
                return interrupt(now);
            }
            if (cancelMined && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 1) {
                check(p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE) == 0, "Already retrieved table");
                return interrupt(now);
            }
            return false;
        }
        if (portable && recovered == 0) {
            check(now < paid + 160, "Missing table pickup or release at " + placed + " " + search.detail());
            if (p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE) != 1
                    || !tasks.claims().availableStation(p, placed)) return false;
            recovered = now;
        }
        // The vacancy must survive packing up, before a donor can make an offer.
        if (now < Math.max(paid, recovered) + 5) return false;
        check(MealRun.spare(donor) && donor.getInventory().countItem(Items.BREAD) == 2, "No spare loaf");
        Olympus.LOG.info("LAB_PROGRESS scene=recoveryArrow case={} busyRefused={} opened={} first={} paid={} "
                + "recovered={} free=1 slot=22", scene, !portable, openedAt, first, paid, recovered);
        delivery = new MealRun(p, () -> MealRequests.needs(p));
        return false;
    }

    private boolean destroying() {
        return TwinSitesProbe.field(ServerPlayerGameMode.class, p.gameMode, "isDestroyingBlock");
    }

    private boolean advertised() {
        return Workshop.STATIONS.near(p.level().dimension().identifier().toString(), false, false,
                FEET.getX(), FEET.getY(), FEET.getZ(), p.level().getServer().getTickCount()).stream()
                .anyMatch(s -> s.x() == placed.getX() && s.y() == placed.getY() && s.z() == placed.getZ());
    }

    private boolean interrupt(int now) {
        Skill active = TwinSitesProbe.field(RecoverySearch.class, search, "action");
        check(active != null && !tasks.claims().availableStation(p, placed) && tasks.claims().acquire(p, placed, active)
                && !advertised(), "Expected an active, privately held placement before stop");
        search.stop(p);
        stopped = now;
        return afterStop(now);
    }

    private boolean afterStop(int now) {
        verify(cancel ? 0 : 2, false);
        check(TwinSitesProbe.field(RecoverySearch.class, search, "action") == null && !destroying()
                && !TwinSitesProbe.<Boolean>field(ServerPlayerGameMode.class, p.gameMode, "hasDelayedDestroy"),
                "Recovery or a vanilla cut is still running");
        check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == (cancelMined ? 1 : 0)
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0
                && donor.getInventory().countItem(Items.BREAD) == 2 && delivery == null && recovered == 0,
                "Unexpected cut, delivery or recovery credit");
        check(advertised() == !cancelMined, "Wrong Workshop record after stop " + placed);
        if (now == stopped) check(Workshop.tidy(tasks, donor) == null, "Premature cleanup");
        if (now - stopped <= Workshop.ABANDONED) return false;
        check(Farm.ready(donor) && donor.onGround() && Protection.permits(donor, placed), "No eligible cleaner");
        if (!cancelMined) {
            // Even after the grace period the cleaner must defer to another user of the same table.
            var claims = tasks.claims();
            var borrower = new Workbench(claims, new Craft("arrow", 1), placed, null);
            check(claims.acquire(p, placed, borrower), "Could not reuse released bench");
            try {
                check(Workshop.tidy(tasks, donor) == null && !claims.availableStation(p, placed)
                        && claims.acquire(p, placed, borrower), "Cleaner took a busy table");
            } finally {
                claims.release(borrower);
            }
        }
        var tidy = Workshop.tidy(tasks, donor);
        try {
            check(cancelMined ? tidy == null : tidy instanceof Workshop.BenchJob job && job.owns(donor, placed)
                    && !tasks.claims().availableStation(donor, placed), "Wrong cleanup ownership at " + placed);
        } finally {
            if (tidy != null) tidy.stop(donor);
        }
        verify(cancel ? 0 : 2, false);
        Olympus.LOG.info("LAB_RESULT scene=recoveryArrow case={} stopped={} checked={} crafts={} tidy={} ration=0",
                scene, stopped, now, cancel ? 0 : 2, tidy != null);
        return true;
    }

    private void stage(MinecraftServer server) {
        check(portable || scene.equals("borrowed"), "Unknown recovery arrow case " + scene);
        tasks = StockProbe.tasks();
        p = SiteStage.player(server, patient);
        donor = SiteStage.player(server, helper);
        check(server.overworld().getSeed() == 20261217L && tasks.storage().entries().isEmpty()
                && tasks.claims().sites().isEmpty() && tasks.settlement.completed().isEmpty()
                && p.getInventory().isEmpty() && donor.getInventory().isEmpty(), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        for (var pos : BlockPos.betweenClosed(FEET.offset(-4,-1,-4), FEET.offset(4,-1,4)))
            p.level().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        if (!portable) p.level().setBlockAndUpdate(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
        SiteStage.put(p, FEET);
        SiteStage.put(donor, FEET.west(2));
        SiteStage.give(donor, "bread", 2);
        var pack = new ItemStack[] {
                new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.STONE_SHOVEL),
                new ItemStack(Items.JUNGLE_LOG,14), new ItemStack(Items.EGG,4), new ItemStack(Items.STONE,4),
                new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS,39), new ItemStack(Items.GUNPOWDER,5), new ItemStack(Items.LEATHER,3),
                new ItemStack(Items.DIAMOND_AXE), new ItemStack(Items.DANDELION), new ItemStack(Items.OAK_LOG,14),
                new ItemStack(Items.PHANTOM_MEMBRANE,16), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.FLINT,17),
                new ItemStack(Items.IRON_BOOTS), new ItemStack(Items.SMOOTH_BASALT,4), new ItemStack(Items.RAW_GOLD,9),
                new ItemStack(Items.STRING,8), new ItemStack(Items.CRAFTING_TABLE,5), new ItemStack(Items.REDSTONE,64),
                new ItemStack(Items.COBBLESTONE,64), new ItemStack(Items.FEATHER,2), new ItemStack(Items.COAL,18),
                new ItemStack(Items.FURNACE,3), new ItemStack(Items.ARROW,14), new ItemStack(Items.DIRT,29),
                new ItemStack(Items.OAK_PLANKS), new ItemStack(Items.GRASS_BLOCK), new ItemStack(Items.WOODEN_SWORD),
                new ItemStack(Items.WOODEN_AXE), new ItemStack(Items.RAW_IRON), new ItemStack(Items.STICK,24),
                new ItemStack(Items.OAK_SAPLING,24), new ItemStack(Items.BONE,17), new ItemStack(Items.COBBLED_DEEPSLATE,28)
        };
        if (portable) {
            pack[2] = new ItemStack(Items.DIAMOND_AXE);
            pack[9] = new ItemStack(Items.STONE_SHOVEL);
            pack[26].setCount(30);
        }
        var bag = p.getInventory();
        for (int i = 0; i < pack.length; i++) bag.setItem(i, pack[i]);
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.getFoodData().setFoodLevel(0);
        p.getFoodData().setSaturation(0);
        p.setHealth(7.75f);
        before = new ItemStack[bag.getContainerSize()];
        for (int i = 0; i < before.length; i++) before[i] = bag.getItem(i).copy();
        verify(0, false);
    }

    private void checkLanding() {
        var claims = tasks.claims();
        var stock = MenuActions.inventory(p);
        var quote = RecoveryPack.Arrows.quote(stock);
        check(Farm.ready(p, true) && MealRequests.needs(p) && MealRun.portions(p) == 0
                && !claims.keepTimber(patient) && PackRoom.handles(stock) == null && quote != null
                && quote.runs().size() == 2 && quote.destination() == 25 && Farm.slot(p, Items.CRAFTING_TABLE) == 19
                && Workshop.withinReach(p, Blocks.CRAFTING_TABLE, ignored -> true) == null, "Invalid portable stock or site");
        if (blocked) holder = new Place(claims, "chest", LANDINGS.getFirst());
        for (var pos : LANDINGS) {
            check(claims.availableStation(p, pos) && !claims.inYard(pos) && !claims.building(pos)
                    && Place.support(p, pos, true) != null && !Place.occupied(p, pos)
                    && p.level().getBlockState(pos).isAir(), "No clear legal support at " + pos);
            if (blocked) check(claims.acquire(donor, pos, holder), "Could not reserve " + pos);
        }
    }

    private void busyControl() {
        var claims = tasks.claims();
        var holder = new Workbench(claims, new Craft("bread", 1), TABLE, null);
        check(claims.acquire(donor, TABLE, holder), "Control table unavailable");
        try {
            check(RecoveryPack.prepare(patient, p, tasks) == null && !claims.availableStation(p, TABLE),
                    "Borrowed or released somebody else's table");
        } finally {
            claims.release(holder);
        }
        verify(0, false);
        var available = RecoveryPack.prepare(patient, p, tasks);
        check(available != null, "Same table refused after release");
        available.stop(p);
    }

    private void verify(int batches, boolean received) {
        var bag = p.getInventory();
        var stats = p.getStats();
        boolean atTable = opened != null && paid == 0 && stopped == 0;
        var menu = atTable ? opened : p.inventoryMenu;
        check(p.containerMenu == menu && menu.getGridWidth() == (atTable ? 3 : 2)
                && menu.getCarried().isEmpty() && !menu.getResultSlot().hasItem()
                && menu.getInputGridSlots().stream().noneMatch(s -> s.hasItem()), "Dirty or incorrect crafting menu");
        var loose = p.level().getEntitiesOfClass(ItemEntity.class, new AABB(FEET).inflate(8), ItemEntity::isAlive);
        if (portable) verifyTable(batches, loose);
        else check(tasks.claims().availableStation(p, TABLE) == !atTable && p.level().getBlockState(TABLE).is(Blocks.CRAFTING_TABLE)
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 0
                && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == 0 && loose.isEmpty(), "Lost, replaced or held table");
        check(stats.getValue(Stats.ITEM_CRAFTED, Items.ARROW) == 4 * batches && p.getOffhandItem().is(Items.SHIELD)
                && stats.getValue(Stats.CUSTOM.get(Stats.DROP)) == 0 && tasks.storage().entries().isEmpty(),
                "Incorrect craft receipt, storage or drop at " + ticks);
        check(bag.getFreeSlot() == (batches == 2 && !received ? 22 : -1), "Wrong net vacancy");
        // A survival reflex may already have selected the incoming loaf by swapping it with a hotbar item.
        int loaf = received ? Farm.slot(p, Items.BREAD) : -1;
        if (received) check(loaf == 22 || loaf >= 0 && loaf < 9 && p.getMainHandItem().is(Items.BREAD), "Lost loaf");
        var expected = before;
        if (portable && !blocked) {
            // Only the table may swap with a hotbar item. Account for that swap before the loaf's.
            int slot = Farm.slot(p, Items.CRAFTING_TABLE);
            if (slot == 22 && received) slot = loaf;
            check(slot == 19 || slot >= 0 && slot < 9, "Missing or displaced plain table stack");
            expected = before.clone();
            expected[2] = before[2].copy();
            expected[2].setDamageValue(stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE));
            expected[19] = expected[slot];
            expected[slot] = before[19].copyWithCount(5 - stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE)
                    + stats.getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE));
        }
        for (int i = 0; i < before.length; i++) {
            var want = switch (i) {
                case 14 -> new ItemStack(Items.FLINT, 17 - batches);
                case 22 -> received ? expected[loaf] : before[i].copyWithCount(2 - batches);
                case 25 -> new ItemStack(Items.ARROW, 14 + 4 * batches);
                case 32 -> new ItemStack(Items.STICK, 24 - batches);
                default -> expected[i];
            };
            if (i == loaf) want = new ItemStack(Items.BREAD);
            if (!ItemStack.matches(want, bag.getItem(i))) throw new AssertionError("Slot " + i + " after " + batches
                    + " batches expected " + want + " saw " + bag.getItem(i));
        }
    }

    private void verifyTable(int batches, List<ItemEntity> loose) {
        var stats = p.getStats();
        int used = stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
        int caught = stats.getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE);
        check(caught <= mined && mined <= used && used == (placed == null ? 0 : 1)
                && (mined == 0 || batches == 2) && stats.getValue(Stats.ITEM_CRAFTED, Items.CRAFTING_TABLE) == 0
                && stats.getValue(Stats.ITEM_USED, Items.CHEST) == 0 && stats.getValue(Stats.BLOCK_MINED, Blocks.CHEST) == 0,
                "Wrong bench or chest receipt used=" + used + " mined=" + mined + " caught=" + caught);
        for (var pos : LANDINGS) {
            boolean standing = pos.equals(placed) && mined == 0;
            check(p.level().getBlockState(pos.below()).is(Blocks.STONE)
                    && p.level().getBlockState(pos).is(standing ? Blocks.CRAFTING_TABLE : Blocks.AIR),
                    "Wrong table or support at " + pos);
            boolean free = tasks.claims().availableStation(p, pos);
            if (holder != null) check(!free && tasks.claims().acquire(donor, pos, holder), "Stole chest claim " + pos);
            else if (stopped > 0) check(free, "Leaked claim after stop " + pos);
            else if (standing) check(!free, "Unclaimed portable table " + pos);
            else if (recovered > 0) check(free, "Leaked claim " + pos);
        }
        check(loose.size() == mined - caught && (loose.isEmpty()
                || ItemStack.matches(loose.getFirst().getItem(), new ItemStack(Items.CRAFTING_TABLE))),
                "Unexpected loose cargo or missing table drop at " + ticks);
    }

    private boolean deliver(int now) {
        var result = delivery.tick(donor);
        if (result == Skill.Outcome.RUNNING) return false;
        delivery.stop(donor);
        check(result == Skill.Outcome.SUCCESS, "MealRun failed " + delivery.detail());
        int sent = donor.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD);
        int back = donor.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD);
        check(sent - back == 1 && donor.getInventory().countItem(Items.BREAD) == 1
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1, "Unpaid or missed ration");
        verify(2, true);
        Olympus.LOG.info("LAB_RESULT scene=recoveryArrow ticks={} paid={} crafted=8 arrows=22 flint=15 sticks=22 "
                + "freeBeforeDelivery=1 tables=5 sent={} returned={} pickup=1 case={} recovered={}",
                now, paid, sent, back, scene, recovered);
        return true;
    }
}
