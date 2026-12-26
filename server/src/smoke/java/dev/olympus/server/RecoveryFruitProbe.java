package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable blocked forage walks. Full-pack cases include packed, packedBlocked, packedBush and packedRaisedBush. */
public final class RecoveryFruitProbe implements SiteLab {
    private static final BlockPos FEET = new BlockPos(40, 67, 8), GOAL = FEET.offset(-6, 0, -4);
    private static final int WINDOW = 1200;
    private final String scene = System.getProperty("olympus.test.labCase", "");
    private final boolean raised = scene.equals("packedRaisedBush");
    private final boolean gap = scene.equals("packedBlocked"), bush = raised || scene.equals("packedBush");
    private final BlockPos bushPos = raised ? FEET.east().above() : FEET.east();
    private final boolean packed = gap || bush || scene.equals("packed");
    private int early, cache, bridged;
    private int harvested, berries, missedTurns;
    private int scanStarted, scanEnded;
    private float benchHealth;
    private final int initialFood = packed ? 0 : 4;
    private final Map<Item, ItemStack> cargo = new HashMap<>();
    private BlockPos workFeet;
    private int placed, freed, recovered, retries;
    private final Agent patient = new Agent("Ares", "Ares");
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private Routes routes;
    private ItemEntity loaf;
    private int age = -1, exposed, picked;

    @Override public int limit() { return 4600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (age < 0) {
            command.accept("spawn " + patient.alias());
            age = 0;
            return false;
        }
        if (age == 0) {
            if (!SiteStage.here(server, List.of(patient))) return false;
            command.accept("mode " + patient.alias() + " manual");
            stage(server);
        }
        if (++age < 10) return false;
        if (age == 10) {
            check(p.onGround() && Sight.sees(p, GOAL.above(2)), "Missing visible canopy");
            if (packed) pack();
            if (bush) check(ripe(), "Setup missing a visible, free bush beside the full pack");
            p.setHealth(packed ? 7.75f : 5);
            p.getFoodData().setFoodLevel(initialFood);
            p.getFoodData().setSaturation(0);
            routes = new Routes(p.getScoreboardName());
            command.accept("mode " + patient.alias() + " civilization");
        }
        check(p.isAlive() && (packed || p.getHealth() >= 5) && Survival.allowed(patient, p)
                && server.getPlayerList().getPlayerCount() == 1 && (packed || p.getInventory().getFreeSlot() >= 0),
                "Invalid patient or donor");
        if (packed) verifyPack();
        if (bush && exposed > 0) return bushMeal();
        if (loaf != null) return meal();
        check(p.blockPosition().equals(FEET) && p.onGround()
                && (packed ? p.getInventory().getFreeSlot() < 0 : p.getInventory().isEmpty())
                && p.getFoodData().getFoodLevel() == initialFood && Math.floorMod(p.level().getOverworldClockTime(), 24000) < 12000
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0
                && p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 0, "Unexpected forage change at " + p.position());
        int now = server.getTickCount();
        if (routes.observe(patient, now)) {
            // Read ordinary first-hit observations. Do not seed the view or ask it to find a destination.
            check(tasks.claims().vision.crowns(p, 12).stream().anyMatch(at -> at.atY(FEET.getY()).equals(GOAL)),
                    "Search without a recent canopy observation");
        }
        if (age == 900) routes.read();
        if (routes.blocked == 0 || now - routes.first < 2 * WINDOW + 200 || !routes.settled(now)) return false;
        if (gap && !gapWindow()) return false;
        if (bush && !benchWindow()) return false;
        routes.read();
        // A repeat count is a measurement, never a prerequisite for getting fed.
        Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit from={} goal={} elapsed={} starts={} blocked={} "
                        + "sameOrNextTick={} first={} last={} maxDelay={} repeatedImmediate={} startToBlockTicks={} intervals={}",
                FEET.toShortString(), GOAL.toShortString(), now - routes.first, routes.starts.size(),
                routes.blocked, routes.immediate, routes.first, routes.last, routes.longest, routes.immediate > 1,
                routes.samples, routes.intervals);
        if (!bush) exposeMeal();
        return false;
    }

    private void stage(MinecraftServer server) {
        p = SiteStage.player(server, patient);
        tasks = StockProbe.tasks();
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.storage().entries().isEmpty() && tasks.claims().sites().isEmpty()
                && tasks.settlement.completed().isEmpty() && p.getInventory().isEmpty(), "Expected empty disposable SiteLab");
        if (!bush) server.tickRateManager().setTickRate(100);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        // No adjoining tread, home, grass or other food bearing at this height. Support the leaves against decay.
        level.getChunkAt(FEET);
        level.setBlock(FEET.below(), Blocks.STONE.defaultBlockState(), 2);
        if (bush) {
            level.setBlock(bushPos.below(), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(bushPos, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3), 2);
        }
        var leaves = SiteStage.state("oak_leaves[distance=1,persistent=false]");
        for (int y = 2; y <= 6; y++) {
            level.setBlock(GOAL.above(y).west(), Blocks.OAK_LOG.defaultBlockState(), 2);
            level.setBlock(GOAL.above(y), leaves, 2);
        }
        SiteStage.put(p, FEET);
    }

    // Public bot8 counts and equipment, with plain, undamaged fixture tools. No substitute chest or donor.
    private void pack() {
        var load = new ItemStack[] {
                new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_AXE),
                new ItemStack(Items.JUNGLE_LOG,14), new ItemStack(Items.EGG,4), new ItemStack(Items.STONE,4),
                new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS,39), new ItemStack(Items.GUNPOWDER,5), new ItemStack(Items.LEATHER,3),
                new ItemStack(Items.STONE_SHOVEL), new ItemStack(Items.DANDELION), new ItemStack(Items.OAK_LOG,14),
                new ItemStack(Items.PHANTOM_MEMBRANE,16), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.FLINT,17),
                new ItemStack(Items.IRON_BOOTS), new ItemStack(Items.SMOOTH_BASALT,4), new ItemStack(Items.RAW_GOLD,9),
                new ItemStack(Items.STRING,8), new ItemStack(Items.CRAFTING_TABLE,5), new ItemStack(Items.REDSTONE,64),
                new ItemStack(Items.COBBLESTONE,64), new ItemStack(Items.FEATHER,2), new ItemStack(Items.COAL,18),
                new ItemStack(Items.FURNACE,3), new ItemStack(Items.ARROW,14), new ItemStack(Items.DIRT,30),
                new ItemStack(Items.OAK_PLANKS), new ItemStack(Items.GRASS_BLOCK), new ItemStack(Items.WOODEN_SWORD),
                new ItemStack(Items.WOODEN_AXE), new ItemStack(Items.RAW_IRON), new ItemStack(Items.STICK,24),
                new ItemStack(Items.OAK_SAPLING,24), new ItemStack(Items.BONE,17), new ItemStack(Items.COBBLED_DEEPSLATE,28)
        };
        for (int slot = 0; slot < load.length; slot++) {
            cargo.put(load[slot].getItem(), load[slot].copy());
            p.getInventory().setItem(slot, load[slot]);
        }
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        check(cargo.size() == 36 && !MenuActions.hasRoom(p, new ItemStack(Items.BREAD))
                && MealRun.portions(p) == 0 && Craft.select(p, 2), "Expected full, foodless pack with axe in hand");
    }

    private void verifyPack() {
        var bag = p.getInventory();
        var stats = p.getStats();
        int made = stats.getValue(Stats.ITEM_CRAFTED, Items.ARROW);
        int used = stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE);
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
        int back = stats.getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE);
        check(back <= cut && cut <= used && used <= 1 && (made == 0 || made == 4 || made == 8)
                && (used == 0 ? made == 0 : exposed > 0) && (cut == 0 || made == 8)
                && stats.getValue(Stats.CUSTOM.get(Stats.DROP)) == 0 && stats.getValue(Stats.ITEM_USED, Items.CHEST) == 0
                && tasks.storage().entries().isEmpty() && p.containerMenu.getCarried().isEmpty(), "Unpaid pack change");
        check(ItemStack.matches(p.getOffhandItem(), new ItemStack(Items.SHIELD))
                && ItemStack.matches(p.getItemBySlot(EquipmentSlot.HEAD), new ItemStack(Items.IRON_HELMET))
                && ItemStack.matches(p.getItemBySlot(EquipmentSlot.LEGS), new ItemStack(Items.DIAMOND_LEGGINGS))
                && ItemStack.matches(p.getItemBySlot(EquipmentSlot.FEET), new ItemStack(Items.DIAMOND_BOOTS))
                && p.getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "Changed shield or armor");

        // Allow real selection swaps. Each original stack is unique, so a missing, split or modified stack fails.
        var expected = new HashMap<>(cargo);
        if (used == 1) expected.put(Items.CRAFTING_TABLE, new ItemStack(Items.CRAFTING_TABLE, 5 - used + back));
        if (cut == 1) {
            var axe = cargo.get(Items.DIAMOND_AXE).copy();
            axe.setDamageValue(1);
            expected.put(Items.DIAMOND_AXE, axe);
        }
        if (made > 0) {
            expected.put(Items.FLINT, new ItemStack(Items.FLINT, 17 - made / 4));
            expected.put(Items.STICK, new ItemStack(Items.STICK, 24 - made / 4));
            expected.put(Items.ARROW, new ItemStack(Items.ARROW, 14 + made));
            if (made == 8) expected.remove(Items.FEATHER);
            else expected.put(Items.FEATHER, new ItemStack(Items.FEATHER));
        }
        if (bush) {
            int held = bag.countItem(Items.SWEET_BERRIES);
            if (harvested > 0 && held > 0) expected.put(Items.SWEET_BERRIES, new ItemStack(Items.SWEET_BERRIES, held));
        } else if (bag.countItem(Items.BREAD) == 1) expected.put(Items.BREAD, new ItemStack(Items.BREAD));
        for (var stack : bag.getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            var want = expected.remove(stack.getItem());
            if (want == null || !ItemStack.matches(want, stack))
                throw new AssertionError("Unexpected stack at " + age + " expected=" + want + " actual=" + stack);
        }
        if (!expected.isEmpty()) throw new AssertionError("Missing cargo at " + age + " " + expected);
        if (exposed == 0) return;
        if (used == 1 && placed == 0) {
            check(p.onGround() && !p.isInLiquid(), "Unsafe table stance");
            placed = age;
            workFeet = p.blockPosition();
        }
        int standing = 0, claimed = 0;
        var base = workFeet == null ? FEET : workFeet;
        for (var at : List.of(base.north(), base.south(), base.west(), base.east())) {
            if (bush && at.equals(bushPos)) continue; // Provisions holds its own claim until pickup.
            boolean busy = !tasks.claims().availableStation(p, at);
            if (busy) claimed++;
            if (p.level().getBlockState(at).is(Blocks.CRAFTING_TABLE)) {
                check(busy && p.level().getBlockState(at.below()).is(Blocks.STONE), "Unclaimed or unsupported table");
                standing++;
            }
        }
        check(standing == used - cut && claimed <= used, "Wrong standing table or claim");
        if (made == 8 && freed == 0) {
            check(placed > 0 && bag.getFreeSlot() == 22, "No paid feather vacancy");
            freed = age;
        }
        if (back == 1 && claimed == 0 && recovered == 0) recovered = age;
        if (recovered != 0) check(claimed == 0, "Leaked bench claim");
        var state = routes.states.get(patient);
        boolean checkingGap = gap && (placed == 0 || placed == age);
        if (checkingGap) check(state != null && (bridged != 0 || used == 0), "Premature bench or lost recovery at " + age);
        if (state != null) {
            RecoverySearch search = field(state.getClass(), state, "search");
            int next = field(RecoverySearch.class, search, "nextCache");
            int now = field(state.getClass(), state, "now");
            boolean protectedCargo = field(state.getClass(), state, "protectCargo");
            if (checkingGap) verifyGap(search, now, next, protectedCargo);
            boolean attempt = next == now + 200;
            if (attempt) retries++;
            if (attempt || age == exposed + 1 || age == freed || age == recovered)
                Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case={} tick={} retries={} nextIn={} "
                                + "protected={} detail={} {}", scene, age, retries, next - now,
                        protectedCargo, search.detail(), packStatus());
        }
    }

    // Two real pantry turns before either routine cache work or another forage departure. Never advance the timers.
    private boolean gapWindow() {
        check(age < 3750, "No isolated pair of early ration checks");
        var state = routes.states.get(patient);
        if (state == null) return false;
        RecoverySearch search = field(state.getClass(), state, "search");
        int now = field(state.getClass(), state, "now");
        early = field(RecoverySearch.class, search, "nextPantry");
        cache = field(RecoverySearch.class, search, "nextCache");
        int walk = field(RecoverySearch.class, search, "nextWalk");
        int retry = field(RecoverySearch.class, search, "nextPackedMeal");
        return early - now >= 6 && cache - early >= 80 && walk > early + 40 && retry <= now
                && field(RecoverySearch.class, search, "action") == null;
    }

    private void verifyGap(RecoverySearch search, int now, int next, boolean protectedCargo) {
        int pantry = field(RecoverySearch.class, search, "nextPantry");
        int retry = field(RecoverySearch.class, search, "nextPackedMeal");
        check(next == cache && now < cache && !protectedCargo && !tasks.busy(patient)
                && p.onGround() && p.blockPosition().equals(FEET), "Lost isolated check at " + age + " " + packStatus());
        if (placed > 0) {
            check(now == early + 40 && pantry == now + 40 && retry == now + 200,
                    "Wrong paid turn at " + age + " cacheIn=" + (cache - now));
            Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case=packedBlocked bridged={} bench={} cacheIn={}",
                    bridged, placed, cache - now);
            return;
        }
        int turn = bridged == 0 ? early : early + 40;
        check(retry <= now && Farm.ready(p, true) && p.getInventory().getFreeSlot() < 0
                && field(RecoverySearch.class, search, "action") == null, "Unexpected work at " + age + " " + packStatus());
        if (now < turn) {
            check(pantry == turn, "Pantry check rescheduled");
            if (now == turn - 1) check(Provisions.visible(p, loaf) && loaf.onGround() && !loaf.hasPickUpDelay()
                    && loaf.blockPosition().equals(FEET.east(4)) && p.distanceToSqr(loaf) <= 16
                    && Reflexes.edible(loaf.getItem()) && tasks.claims().salvage.safe(p, loaf),
                    "Missing eligible sighting before turn " + turn + " at " + loaf.position());
            return;
        }
        check(bridged == 0 && now == early && pantry == now + 40, "Missed early check at " + age + " " + packStatus());
        for (var at : List.of(FEET.north(), FEET.south(), FEET.east(), FEET.west()))
            check(p.level().getBlockState(at).isAir() && p.level().getBlockState(at.below()).is(Blocks.STONE)
                    && Protection.permits(p, at) && tasks.claims().availableStation(p, at), "Lost bench site at " + at);
        // Only the missing tread changes. Check the same physical loaf on both sides of the change.
        check(!PackedRation.nearby(p, tasks.claims()), "Unsupported crossing accepted");
        for (var pos : BlockPos.betweenClosed(FEET.offset(2, -1, -1), FEET.offset(3, -1, 1)))
            check(p.level().getBlockState(pos).isAir() && p.level().setBlock(pos, Blocks.STONE.defaultBlockState(), 2),
                    "Invalid gap at " + pos);
        check(PackedRation.nearby(p, tasks.claims()), "Same loaf still inaccessible on dry floor");
        bridged = age;
        Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case=packedBlocked blockedCheck={} cacheIn={} {}",
                age, cache - now, packStatus());
    }

    private String packStatus() {
        return "at=" + p.position() + " hp=" + p.getHealth() + " grounded=" + p.onGround() + " busy=" + tasks.busy(patient)
                + " visible=" + (bush ? Sight.sees(p, bushPos) : Provisions.visible(p, loaf)) + " free=" + p.getInventory().getFreeSlot()
                + " placed=" + placed + " arrows=" + p.getInventory().countItem(Items.ARROW)
                + " freed=" + freed + " recovered=" + recovered + " pickup=" + picked;
    }

    private boolean ripe() {
        return p.isWithinBlockInteractionRange(bushPos, 0) && Protection.permits(p, bushPos) && Sight.sees(p, bushPos)
                && !tasks.claims().building(bushPos) && !tasks.claims().inYard(bushPos) && tasks.claims().availableStation(p, bushPos)
                && p.level().getBlockState(bushPos).is(Blocks.SWEET_BERRY_BUSH)
                && p.level().getBlockState(bushPos).getValue(SweetBerryBushBlock.AGE) == 3;
    }

    // Only add table footing. The ripe bush was already in reach during the initial full-pack scan.
    private boolean benchWindow() {
        check(age < 3750, "Setup lacked an ordinary cache turn clear of the next walk");
        var state = routes.states.get(patient);
        if (state == null) return false;
        RecoverySearch search = field(state.getClass(), state, "search");
        int now = field(state.getClass(), state, "now");
        cache = field(RecoverySearch.class, search, "nextCache");
        int pantry = field(RecoverySearch.class, search, "nextPantry");
        int walk = field(RecoverySearch.class, search, "nextWalk");
        if (pantry != cache || cache <= now || cache - now > 20 || walk - cache < 55) return false;
        boolean checked = field(RecoverySearch.class, search, "checkedGround");
        check(checked && field(RecoverySearch.class, search, "action") == null && Farm.ready(p, true) && ripe()
                && !tasks.busy(patient) && !TwinSitesProbe.<Boolean>field(state.getClass(), state, "protectCargo"),
                "Invalid full-pack setup checkedGround=" + checked + " " + packStatus());
        for (var pos : BlockPos.betweenClosed(FEET.offset(-2, -1, -2), FEET.offset(3, -1, 2)))
            if (!pos.equals(bushPos.below()) && !pos.equals(FEET.below()))
                p.level().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        exposed = age;
        benchHealth = p.getHealth();
        Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case={} footing={} checkedGround={} cacheIn={} walkIn={} {}",
                scene, age, checked, cache - now, walk - now, packStatus());
        return true;
    }

    // Observe the center ray without turning the patient or issuing an interaction.
    private void raisedOpportunity(boolean checked, Skill action) {
        boolean reach = p.isWithinBlockInteractionRange(bushPos, 0);
        boolean hit = Sight.hits(Sight.ray(p, Vec3.atCenterOf(bushPos), Sight.RANGE), bushPos);
        check(reach && hit && p.getInventory().getFreeSlot() == 22,
                "Lost raised opportunity reach=" + reach + " firstHit=" + hit + " " + packStatus());
        if (checked && action instanceof Provisions && scanStarted == 0) scanStarted = age;
        if (scanStarted > 0 && action == null && scanEnded == 0) scanEnded = age;
        if (age == recovered || age == scanStarted || age == scanEnded)
            Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case={} at={} bush={} reach={} firstHit={} checkedGround={} "
                            + "scanStart={} scanEnd={} ripe=true {}", scene, age, bushPos.toShortString(), reach, hit,
                    checked, scanStarted, scanEnded, packStatus());
        if (age - recovered >= 12) {
            String why = scanStarted == 0 ? "No ground scan after paid room"
                    : scanEnded == 0 ? "Ground scan still running" : "Ground scan finished with raised bush still ripe";
            throw new AssertionError(why + " checkedGround=" + checked + " scanStart=" + scanStarted
                    + " scanEnd=" + scanEnded + " " + packStatus());
        }
    }

    private boolean bushMeal() {
        var state = routes.states.get(patient);
        if (raised) {
            check(p.getHealth() == benchHealth && !p.isInLiquid() && !p.isOnFire(), "Unsafe raised meal " + packStatus());
            if (harvested == 0) check(p.position().distanceToSqr(Vec3.atBottomCenterOf(FEET)) < 1e-6,
                    "Left original footing before raised harvest " + packStatus());
            if (harvested > 0 && age - exposed >= 200)
                throw new AssertionError((picked == 0 ? "No pickup after real harvest" : "No meal after real pickup")
                        + " harvested=" + harvested + " yield=" + berries + " " + packStatus());
        }
        check(state != null && p.level().getBlockState(bushPos).is(Blocks.SWEET_BERRY_BUSH)
                && age - exposed < 200, "Missing bush, recovery or meal at " + age + " harvest=" + harvested + " " + packStatus());
        RecoverySearch search = field(state.getClass(), state, "search");
        int now = field(state.getClass(), state, "now");
        boolean checked = field(RecoverySearch.class, search, "checkedGround");
        Skill action = field(RecoverySearch.class, search, "action");
        var stats = p.getStats();
        int receipts = stats.getValue(Stats.ITEM_PICKED_UP, Items.SWEET_BERRIES);
        int used = stats.getValue(Stats.ITEM_USED, Items.SWEET_BERRIES);
        int food = p.getFoodData().getFoodLevel();
        check(receipts == p.getInventory().countItem(Items.SWEET_BERRIES) + used && food == 2 * used
                && stats.getValue(Stats.BLOCK_MINED, Blocks.SWEET_BERRY_BUSH) == 0, "Unpaid berries or food");
        if (harvested == 0) {
            check(receipts == 0 && p.onGround() && p.blockPosition().equals(FEET), "Early pickup or departure");
            var loose = Recovery.candidates(p, 4);
            if (p.level().getBlockState(bushPos).getValue(SweetBerryBushBlock.AGE) == 1) {
                check(recovered > freed && freed > placed && age > recovered && action instanceof Provisions
                        && bushPos.equals(field(Provisions.class, action, "bush")) && tasks.claims().inUse(p, bushPos)
                        && p.getMainHandItem().isEmpty(), "Missing paid, claimed berry harvest");
                for (var drop : loose) if (drop.getItem().is(Items.SWEET_BERRIES)) berries += drop.getItem().getCount();
                check(berries > 0, "No real berry drops after use");
                harvested = age;
                if (raised) Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case={} harvest={} yield={} {}",
                        scene, age, berries, packStatus());
                return false;
            }
            check(ripe() && loose.stream().noneMatch(item -> Reflexes.edible(item.getItem())), "Lost ripe bush or outside food");
            if (recovered == 0) {
                check(now < cache ? placed == 0 : retries == 1 && placed > 0 && age - placed == now - cache && now - cache < 50,
                        "Setup missed ordinary bench payment or recovery at " + age + " " + packStatus());
                return false;
            }
            int walk = field(RecoverySearch.class, search, "nextWalk");
            RecoveryProgress progress = field(RecoverySearch.class, search, "progress");
            int last = field(RecoveryProgress.class, progress, "last");
            check(now == last && now < walk && !tasks.busy(patient) && Farm.ready(p, true)
                    && !TwinSitesProbe.<Boolean>field(state.getClass(), state, "protectCargo")
                    && field(RecoverySearch.class, search, "helper") == null && (action == null || action instanceof Provisions)
                    && MenuActions.hasRoom(p, new ItemStack(Items.SWEET_BERRIES)), "No isolated harvest opportunity " + packStatus());
            if (age > recovered && checked && action == null) missedTurns++;
            if (raised) raisedOpportunity(checked, action);
            if (age == recovered || age - recovered == 12)
                Olympus.LOG.info("LAB_PROGRESS scene=recoveryFruit case={} opportunity={} checkedGround={} "
                                + "missedTurns={} staleScan={} action={} {}", scene, age, checked, missedTurns, missedTurns == 12,
                        search.detail(), packStatus());
            check(missedTurns < 12, "Stale ground scan after 12 valid turns checkedGround=" + checked + " " + packStatus());
            check(age - recovered < 12, "Harvest did not complete after paid room checkedGround=" + checked
                    + " missedTurns=" + missedTurns + " action=" + search.detail() + " " + packStatus());
            return false;
        }
        if (receipts > 0 && picked == 0) picked = age;
        if (used == 0) return false;
        check(picked > harvested && age > picked && used == 1 && receipts <= berries
                && tasks.claims().availableStation(p, bushPos), "Missing berry pickup, consumption or claim release");
        Olympus.LOG.info("LAB_RESULT scene=recoveryFruit case={} stairs=39 harvest={} yield={} received={} "
                        + "ate={} food={} missedTurns={} {}", scene, harvested, berries, receipts, age, food, missedTurns, packStatus());
        return true;
    }

    private void exposeMeal() {
        // Separate positive control, across newly supplied footing away from the crown. No inventory grant.
        var level = p.level();
        for (var pos : BlockPos.betweenClosed(FEET.offset(-1, -1, -1), FEET.offset(5, -1, 1))) {
            if (gap && (pos.getX() == FEET.getX() + 2 || pos.getX() == FEET.getX() + 3)) continue;
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        loaf = new ItemEntity(level, p.getX() + (gap ? 3.8 : 3), p.getY() + .1, p.getZ(), new ItemStack(Items.BREAD), 0, 0, 0);
        check(level.addFreshEntity(loaf) && Provisions.visible(p, loaf)
                && !p.getBoundingBox().inflate(1, .5, 1).intersects(loaf.getBoundingBox()), "Invalid staged loaf");
        exposed = age;
    }

    private boolean meal() {
        var stats = p.getStats();
        int receipts = stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD);
        int used = stats.getValue(Stats.ITEM_USED, Items.BREAD);
        int held = p.getInventory().countItem(Items.BREAD);
        int food = p.getFoodData().getFoodLevel();
        if (packed && age - exposed >= 400) throw new AssertionError("Packed meal timeout retries=" + retries
                + " used=" + used + " held=" + held + " " + packStatus());
        check(age - exposed < 400 && stats.getValue(Stats.CUSTOM.get(Stats.DROP)) == 0,
                "Missing meal or discard, at=" + p.position() + " pickup=" + receipts + " held=" + held + " used=" + used);
        if (picked == 0 && receipts == 1) {
            if (packed) check(freed > placed && recovered > freed && recovered < age, "Missing paid portable recovery");
            check(!loaf.isAlive() && held == 1 && used == 0 && food == initialFood && p.getX() > FEET.getX() + 1.5,
                    "Missing physical approach or bread receipt");
            picked = age;
        }
        if (used == 0) {
            check(food == initialFood && receipts == held && held == (picked == 0 ? 0 : 1), "Unpaid or lost ration");
            return false;
        }
        check(picked > 0 && picked < age && receipts == 1 && held == 0 && used == 1 && food == initialFood + 5,
                "Unverified consumption");
        if (packed) Olympus.LOG.info("LAB_RESULT scene=recoveryFruit case={} stairs=39 retries={} stagedLoaf={} "
                + "ate={} food={} {}", scene, retries, exposed, age, food, packStatus());
        else Olympus.LOG.info("LAB_RESULT scene=recoveryFruit starts={} blocked={} sameOrNextTick={} stagedLoaf={} "
                + "picked={} ate={} food={}", routes.starts.size(), routes.blocked, routes.immediate, exposed, picked, age, food);
        return true;
    }

    /** Time the one patient's walks on the server clock. Only matching log pairs establish a blocked route. */
    private static final class Routes {
        private static final Path LOG = Path.of("logs", "latest.log");
        private static final int LIMIT = 64 * 1024;
        private final long mark;
        private final Map<Agent, ?> states;
        private final String start, failure;
        private final List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
        private StringJoiner samples, intervals;
        private int gain, blocked, immediate, first, last, longest;

        Routes(String name) {
            AgentManager manager = field(Olympus.class, null, "manager");
            Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
            states = field(Reflexes.class, reflexes, "states");
            start = "event=search_for_fruit agent=" + name + " destination=" + GOAL.toShortString();
            failure = "event=route_blocked agent=" + name + " from=" + FEET.toShortString() + " goal=" + GOAL.toShortString() + " ";
            try {
                mark = Files.size(LOG);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        boolean observe(Agent agent, int now) {
            var state = states.get(agent);
            if (state == null) return false;
            RecoverySearch search = field(state.getClass(), state, "search");
            // No house or other destination here. Foraging sets lastGain only on dispatch.
            int current = field(RecoverySearch.class, search, "lastGain");
            boolean dispatched = current != gain;
            if (dispatched) {
                check(starts.size() == ends.size(), "Overlapping forage walks");
                gain = current;
                starts.add(now);
            }
            if (starts.size() > ends.size() && !TwinSitesProbe.<Boolean>field(RecoverySearch.class, search, "foraging"))
                ends.add(now);
            return dispatched;
        }

        boolean settled(int now) {
            return starts.size() == ends.size() && now - ends.getLast() >= 20;
        }

        // Two bounded reads from this disposable phase only. Log flush time never determines a walk's duration.
        void read() {
            byte[] bytes;
            try (var input = Files.newInputStream(LOG)) {
                input.skipNBytes(mark);
                bytes = input.readNBytes(LIMIT + 1);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            check(bytes.length <= LIMIT, "Unexpectedly large forage log");
            samples = new StringJoiner(",");
            intervals = new StringJoiner(",");
            blocked = immediate = first = last = longest = 0;
            int index = 0, pending = -1;
            for (var line : new String(bytes, StandardCharsets.UTF_8).lines().toList()) {
                if (line.endsWith(start)) pending = index++;
                else if (pending >= 0 && line.contains(failure)) {
                    check(pending < ends.size(), "Blocked walk missing its end tick");
                    int from = starts.get(pending), to = ends.get(pending);
                    if (blocked++ == 0) first = to;
                    else intervals.add(Integer.toString(to - last));
                    samples.add(from + "->" + to);
                    if (to - from <= 1) immediate++;
                    longest = Math.max(longest, to - from);
                    last = to;
                    pending = -1;
                }
            }
            check(blocked > 0 && index == starts.size(), "Forage evidence mismatch, observed=" + starts
                    + " ends=" + ends + " logged=" + index + " blocked=" + blocked);
        }
    }
}
