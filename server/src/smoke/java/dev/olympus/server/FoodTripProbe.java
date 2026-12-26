package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Disposable phase 110. A hungry worker with an empty food bag and nobody to help. Animals stand
 * 80 to 110 blocks from home, well out of sight. Test-only fixtures: the starting pack, the herd,
 * a pen and its protected area, and a household furnace. Nothing here helps during the trip.
 */
public final class FoodTripProbe {
    private final String mode = System.getProperty("olympus.test.foodTrip", "field");
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final List<Animal> wild = new ArrayList<>(), kept = new ArrayList<>();
    private Vec3 origin;
    private BlockPos home, oven;
    private BlockPos waystation;
    private boolean missing;
    private int ticks, tripStart, tripEnd, campfires, furnaces;
    private double farthest, walked;
    private Vec3 last;
    private boolean onTrip, stopped;
    private int stopTick;
    private BlockPos intervening;
    private int hidden;
    private boolean seenAgain;

    public boolean tick(EntityPlayerMPFake p, Consumer<String> command) {
        if (ticks == 0 && !p.onGround()) return false;
        var tasks = StockProbe.tasks();
        var bag = p.getInventory();
        if (++ticks == 1) setup(p, command);
        if (ticks > 21000 || !p.isAlive()) throw new AssertionError("Food trip " + mode + " timed out or died at "
                + p.position() + " food " + p.getFoodData().getFoodLevel() + " task " + tasks.report(agent));
        for (var a : kept) if (!a.isAlive() || a.getHealth() < a.getMaxHealth())
            throw new AssertionError("Protected or breeding animal harmed: " + a.getType() + " at " + a.position());
        double out = Math.hypot(p.getX() - origin.x, p.getZ() - origin.z);
        farthest = Math.max(farthest, out);
        if (last != null && p.onGround()) walked += Math.min(2, Math.hypot(p.getX() - last.x, p.getZ() - last.z));
        last = p.position();
        // A station may stand at a corner or one block off, not only beside the cook.
        for (var at : BlockPos.betweenClosed(p.blockPosition().offset(-2, 0, -2), p.blockPosition().offset(2, 0, 2))) {
            var state = p.level().getBlockState(at);
            if (state.is(Blocks.CAMPFIRE)) campfires = Math.max(campfires, 1);
            if (state.is(Blocks.FURNACE) && !at.equals(oven)) furnaces = Math.max(furnaces, 1);
        }
        boolean trip = tasks.skill(agent).equals("foodtrip");
        if (mode.equals("reports") && trip)
            check(p.getZ() >= origin.z - 8, "Set off toward a breeding pair or an out-of-range report");
        if (waystation != null && !missing && tasks.report(agent).contains("cooking at a furnace on the way")) {
            // Simulate the portable station's owner packing it before Atlas arrives.
            p.level().setBlockAndUpdate(waystation, Blocks.AIR.defaultBlockState());
            missing = true;
        }
        if (mode.equals("brush") && trip && !seenAgain) {
            var animal = wild.getFirst();
            boolean hunting = tasks.report(agent).contains("hunting a cow");
            if (intervening == null && hunting && p.distanceTo(animal) > 3) {
                // The hunter has seen this cow. Introduce one solid column on the sight line,
                // leaving both sides open to normal walking. Leave it in place for the trip.
                intervening = BlockPos.containing(p.position().lerp(animal.position(), .5));
                for (int i = 0; i < 3; i++)
                    p.level().setBlockAndUpdate(intervening.above(i), Blocks.STONE.defaultBlockState());
                check(!p.hasLineOfSight(animal), "The column must actually obscure the cow");
            }
            if (intervening != null) {
                check(hunting, "Abandoned the hunt before regaining sight");
                if (p.hasLineOfSight(animal)) seenAgain = true;
                else {
                    hidden++;
                    check(animal.getHealth() == animal.getMaxHealth(), "Hit an obscured animal");
                }
            }
        }
        if (trip && !onTrip) {
            onTrip = true;
            tripStart = ticks;
            check(bag.countItem(Items.COOKED_BEEF) == 0 && Provisions.count(p) == 0, "Food appeared before the trip");
        }
        if (mode.equals("stop")) return stop(p, command, tasks, out);
        if (!onTrip || trip) return false;
        tripEnd = ticks;
        int food = p.getFoodData().getFoodLevel();
        double home = Math.hypot(p.getX() - origin.x, p.getZ() - origin.z);
        int litter = litter(p.level());
        check(home <= 4.5, "Trip ended " + Math.round(home) + " blocks from home");
        check(litter == 0, "Left " + litter + " stations in the field");
        long killed = wild.stream().filter(a -> !a.isAlive()).count();
        switch (mode) {
            case "barren" -> check(food <= 8 && killed == 0 && farthest >= 100, "No honest give-up: food " + food
                    + " farthest " + Math.round(farthest));
            case "recovery" -> check(food <= 15 && killed == 0 && farthest >= 35 && tripEnd - tripStart < 5000,
                    "Did not cut short an empty recovery search at " + farthest + " after " + (tripEnd - tripStart));
            case "field", "pen", "stock", "reports", "furnace", "home", "lone", "brush" -> {
                if (mode.equals("brush")) {
                    check(seenAgain && hidden > 0 && hidden <= 50
                            && p.level().getBlockState(intervening).is(Blocks.STONE), "Failed the obscured approach");
                    Olympus.LOG.info("HUNT_SIGHT hidden={} regained=true", hidden);
                }
                check(killed >= 1 && killed <= 2 && farthest >= 70, "No distant hunt: killed " + killed
                        + " farthest " + Math.round(farthest));
                check(food >= 14, "Not fed: food " + food);
                if (mode.equals("home")) check(campfires == 0 && furnaces == 0, "Cooked in the field instead of at home");
                if (mode.equals("reports")) check(missing && campfires == 0 && walked < 260, "No direct trip via the missing stove");
                if (mode.equals("field") || mode.equals("pen") || mode.equals("stock") || mode.equals("lone")) {
                    check(campfires > 0, "No campfire seen in the field");
                    check(bag.countItem(Items.CHARCOAL) >= 1, "Left the charcoal of the campfire behind");
                }
                if (mode.equals("furnace")) check(furnaces > 0 && bag.countItem(Items.FURNACE) == 1, "No field furnace packed");
            }
            default -> throw new AssertionError("Unknown food trip case " + mode);
        }
        Olympus.LOG.info("FOOD_TRIP mode={} tripTicks={} waitTicks={} food={} health={} farthest={} walked={} killed={} "
                        + "spared={} cooked={} charcoal={} logs={} coal={} planks={} litter=0 home={}",
                mode, tripEnd - tripStart, tripStart, food, p.getHealth(), Math.round(farthest), Math.round(walked), killed,
                kept.size(), bag.countItem(Items.COOKED_BEEF) + bag.countItem(Items.COOKED_PORKCHOP),
                bag.countItem(Items.CHARCOAL), bag.countItem(Items.OAK_LOG), bag.countItem(Items.COAL),
                bag.countItem(Items.OAK_PLANKS), String.format(java.util.Locale.ROOT, "%.1f", home));
        return true;
    }

    private boolean stop(EntityPlayerMPFake p, Consumer<String> command, Tasks tasks, double out) {
        if (!stopped && onTrip && out >= 25 && p.onGround()) {
            command.accept("stop Atlas");
            stopped = true;
            stopTick = ticks;
            check(!tasks.busy(agent), "Stop left the trip running");
            return false;
        }
        if (!stopped) return false;
        check(!tasks.busy(agent), "Trip restarted after a stop");
        if (ticks - stopTick < 40) return false;
        check(p.getDeltaMovement().horizontalDistance() < 0.01, "Still walking after a stop");
        Olympus.LOG.info("FOOD_TRIP mode=stop tripTicks={} out={} halted=true", stopTick - tripStart, Math.round(out));
        return true;
    }

    private void setup(EntityPlayerMPFake p, Consumer<String> command) {
        var level = (ServerLevel) p.level();
        level.getServer().tickRateManager().setTickRate(80);
        origin = p.position();
        home = p.blockPosition();
        check(FoodTrip.canDepart(p), "No departure from the open flat starting ground");
        var bag = p.getInventory();
        bag.clearContent();
        if (mode.equals("furnace")) {
            // Test-only full pack. Check the ordinary hand swap and cargo before issuing the trip kit.
            for (int i = 0; i < 35; i++) bag.setItem(i, new ItemStack(Items.DIRT, 64));
            bag.setItem(35, new ItemStack(Items.SPRUCE_LOG, 12));
            var carried = new CarriedRock();
            check(FoodTrip.alcoveSpace(p, StockProbe.tasks(), carried) != null && bag.getFreeSlot() >= 0
                    && p.getOffhandItem().is(Items.DIRT) && p.getOffhandItem().getCount() == 64
                    && bag.countItem(Items.SPRUCE_LOG) == 12, "Lost cargo making room at the field furnace");
            check(carried.restore(p) && bag.countItem(Items.DIRT) == 35 * 64 && p.getOffhandItem().isEmpty(),
                    "Could not restore the held stack");
            bag.clearContent();
        }
        bag.setItem(0, new ItemStack(Items.STONE_AXE));
        switch (mode) {
            case "home", "reports" -> {
                bag.setItem(1, new ItemStack(Items.OAK_PLANKS, 4));
                oven = home.east(2);
                level.setBlockAndUpdate(oven, Blocks.FURNACE.defaultBlockState());
            }
            case "furnace" -> {
                bag.setItem(1, new ItemStack(Items.STONE_PICKAXE));
                bag.setItem(2, new ItemStack(Items.COBBLESTONE, 8));
                bag.setItem(3, new ItemStack(Items.OAK_LOG, 3));
            }
            case "barren", "recovery" -> { }
            default -> {
                bag.setItem(1, new ItemStack(Items.OAK_LOG, 6));
                bag.setItem(2, new ItemStack(Items.COAL));
            }
        }
        // The herd grazes about ninety blocks south, beyond the doorstep search and the hunter's view.
        switch (mode) {
            case "barren", "recovery" -> { }
            case "lone", "brush" -> {
                wild.add(spawn(level, EntityTypes.COW, 2, 92));
                var named = spawn(level, EntityTypes.PIG, -4, 76);
                named.setCustomName(net.minecraft.network.chat.Component.literal("Bramble"));
                kept.add(named);
            }
            case "pen" -> {
                for (int i = 0; i < 4; i++) wild.add(spawn(level, EntityTypes.COW, -6 + i * 4, 84));
                var pen = BlockPos.containing(origin.add(0, 0, 100));
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                    if (Math.abs(x) == 2 || Math.abs(z) == 2)
                        level.setBlockAndUpdate(pen.offset(x, 0, z), Blocks.OAK_FENCE.defaultBlockState());
                for (int i = 0; i < 4; i++) kept.add(spawn(level, EntityTypes.COW, -1 + (i % 2) * 2, 99 + (i / 2) * 2));
                var areas = new ArrayList<>(Protection.areas());
                areas.add(new ProtectedArea("minecraft:overworld", pen.getX() - 2, pen.getY() - 2, pen.getZ() - 2,
                        pen.getX() + 2, pen.getY() + 3, pen.getZ() + 2));
                Protection.configure(areas);
            }
            case "stock" -> {
                kept.add(spawn(level, EntityTypes.PIG, 5, 72));
                kept.add(spawn(level, EntityTypes.PIG, 8, 74));
                for (int i = 0; i < 4; i++) wild.add(spawn(level, EntityTypes.COW, -6 + i * 4, 96));
            }
            case "reports" -> {
                kept.add(spawn(level, EntityTypes.PIG, 2, -64));
                kept.add(spawn(level, EntityTypes.PIG, -2, -64));
                wild.add(spawn(level, EntityTypes.COW, 2, 96));
                waystation = home.offset(4, 0, 96);
                level.setBlockAndUpdate(waystation, Blocks.FURNACE.defaultBlockState());
                // Test-only reports. The closest on the map is far above Atlas.
                var reports = StockProbe.tasks().claims().herds;
                reports.remember("sheep", home.getX(), home.getY() + 200, home.getZ() - 30, 4, level.getGameTime());
                reports.remember("pig", home.getX(), home.getY(), home.getZ() - 64, 2, level.getGameTime());
                reports.remember("cow", home.getX() + 2, home.getY(), home.getZ() + 96, 1, level.getGameTime());
            }
            default -> {
                for (int i = 0; i < 4; i++) wild.add(spawn(level, EntityTypes.COW, -6 + i * 4, 90 + (i % 2) * 6));
            }
        }
        command.accept("sethome Atlas");
        command.accept("mode Atlas civilization");
        command.accept("combat Atlas true");
        var food = p.getFoodData();
        food.setFoodLevel(mode.equals("recovery") ? 15 : 8);
        food.setSaturation(0);
        p.setHealth(mode.equals("recovery") ? 10 : 20);
        Olympus.LOG.info("FOOD_TRIP_SETUP mode={} home={} wild={} kept={} pack={}", mode, home.toShortString(),
                wild.size(), kept.size(), bag.getNonEquipmentItems().stream().filter(s -> !s.isEmpty())
                        .map(s -> s.getCount() + " " + LiveSnapshot.item(s)).toList());
    }

    private Animal spawn(ServerLevel level, EntityType<? extends Animal> type, int dx, int dz) {
        var at = origin.add(dx + 0.5, 0, dz + 0.5);
        int cx = BlockPos.containing(at).getX() >> 4, cz = BlockPos.containing(at).getZ() >> 4;
        level.setChunkForced(cx, cz, true);
        level.getChunk(cx, cz);
        var animal = type.create(level, EntitySpawnReason.EVENT);
        animal.setNoAi(true);
        animal.snapTo(at, 0, 0);
        check(level.addFreshEntity(animal), "Food trip fixture spawn failed");
        return animal;
    }

    /** Stations left behind anywhere the trip could have gone, except the household furnace. */
    private int litter(net.minecraft.world.level.Level level) {
        int found = 0;
        var cursor = new BlockPos.MutableBlockPos();
        for (int x = -130; x <= 130; x++) for (int z = -130; z <= 130; z++) for (int y = -1; y <= 2; y++) {
            cursor.set(home.getX() + x, home.getY() + y, home.getZ() + z);
            if (!level.isLoaded(cursor)) continue;
            var state = level.getBlockState(cursor);
            if ((state.is(Blocks.CAMPFIRE) || state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FURNACE))
                    && !cursor.equals(oven)) found++;
        }
        return found;
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
