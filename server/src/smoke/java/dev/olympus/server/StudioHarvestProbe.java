package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Disposable field. No player skill receives coordinates for the cuttings or sheep. */
public final class StudioHarvestProbe {
    private final Agent worker = new Agent("Hades", "Hades");
    private final List<String> requests = List.of("spruce_leaves", "spruce_leaves", "pink_tulip",
            "fern", "moss_block", "white_wool", "sugar_cane", "grass_block");
    private int ticks, step;
    private Tasks.Completion end;
    private Skill current;
    private BlockPos home;
    private Sheep pet, wild;
    private List<SchematicMaterials.Recipe> recipes;
    private final List<String> furniture = List.of("bookshelf", "purple_bed", "red_banner", "yellow_carpet",
            "lantern", "iron_chain", "flower_pot");
    private int crafted, actions, stocked;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (step == requests.size()) return furnish(tasks, p);
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(130);
            recipes = SchematicPlan.executable(SchematicRecipes.capture(server));
            var estimate = SchematicMaterials.plan(Map.of("bookshelf", 10, "purple_bed", 2, "red_carpet", 21,
                            "purple_carpet", 8, "red_banner", 2, "purple_banner", 2, "yellow_carpet", 1),
                    Map.of(), recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
            Olympus.LOG.info("HARVEST vanilla bill={} missing={}", estimate.gather(), estimate.missing());
            if (!estimate.missing().isEmpty() || estimate.gather().getOrDefault("leather", 0) != 30
                    || estimate.gather().getOrDefault("sugar_cane", 0) != 90)
                throw new AssertionError("No furnishing route");
            home = p.blockPosition().immutable();
            if (SchematicSupply.next(tasks, worker, p, "grass_block", 1, 0, recipes, null, null) != null)
                throw new AssertionError("Silk Touch required");
            p.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 2));
            var stalk = home.west(3);
            level.setBlockAndUpdate(stalk.below().west(), Blocks.WATER.defaultBlockState());
            level.setBlockAndUpdate(stalk, Blocks.SUGAR_CANE.defaultBlockState());
            level.setBlockAndUpdate(stalk.above(), Blocks.SUGAR_CANE.defaultBlockState());
            var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState();
            level.setBlockAndUpdate(home.north(2), leaves.setValue(BlockStateProperties.PERSISTENT, true));
            level.setBlockAndUpdate(home.north(3).east(2), Blocks.SPRUCE_LOG.defaultBlockState());
            level.setBlockAndUpdate(home.north(2).east(2), leaves.setValue(BlockStateProperties.DISTANCE, 1));
            level.setBlockAndUpdate(home.south(2), Blocks.FERN.defaultBlockState());
            level.setBlockAndUpdate(home.south(2).west(2), Blocks.MOSS_BLOCK.defaultBlockState());
        }
        if (ticks % 50 == 0 && current != null) Olympus.LOG.info("HARVEST step={} movement={} at={}", step, current.detail(), p.position());
        if (current != null && end == null && ticks < 3000 && p.blockPosition().distSqr(home) <= 32 * 32) return false;
        if (current != null) {
            String wanted = step == 0 ? "shears" : requests.get(step);
            if (end == null || !end.status().equals("succeeded") || p.blockPosition().distSqr(home) > 36
                    || (step == 0 ? StudioHarvest.shears(p) < 0 : Procure.stock(p, wanted) < 1))
                throw new AssertionError("Failed " + wanted + " " + end + " " + current.detail() + " " + p.position());
            Olympus.LOG.info("HARVEST collected {} ticks={} at={}", wanted, ticks, p.position());
            step++;
            if (step == requests.size()) {
                if (!pet.isAlive() || !wild.isAlive() || !wild.isSheared() || pet.isSheared()
                        || !level.getBlockState(home.north(2)).is(Blocks.SPRUCE_LEAVES)
                        || !level.getBlockState(home.west(3)).is(Blocks.SUGAR_CANE)
                        || p.getInventory().countItem(Items.IRON_INGOT) != 0)
                    throw new AssertionError("Lost paid inputs or damaged a protected source");
                current = null;
                end = null;
                return false;
            }
            end = null;
        }
        if (!p.onGround()) { current = null; return false; }
        if (requests.get(step).equals("pink_tulip")) {
            if (!level.getBlockState(p.blockPosition()).isAir()) throw new AssertionError("Underfoot flower setup");
            level.setBlockAndUpdate(p.blockPosition(), Blocks.PINK_TULIP.defaultBlockState());
        }
        if (requests.get(step).equals("white_wool")) {
            pet = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
            wild = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
            for (var sheep : List.of(pet, wild)) {
                sheep.setNoAi(true);
                sheep.setColor(DyeColor.WHITE);
                sheep.snapTo(home.getX() + (sheep == pet ? 1.5 : -1.5), home.getY(), home.getZ() + 3.5, 0, 0);
                if (!level.addFreshEntity(sheep)) throw new AssertionError("Missing sheep");
            }
            pet.setCustomName(Component.literal("Kept"));
        }
        if (requests.get(step).equals("grass_block")) {
            var tool = new ItemStack(Items.IRON_SHOVEL);
            tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
            p.getInventory().setItem(p.getInventory().getFreeSlot(), tool);
        }
        current = SchematicSupply.next(tasks, worker, p, requests.get(step), 1, 0, recipes, null, null);
        if (current == null) throw new AssertionError("No supply action for " + requests.get(step));
        tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
        return false;
    }

    /** Exercise the same supply loop with the real server recipes, starting at the raw ingredients. */
    private boolean furnish(Tasks tasks, EntityPlayerMPFake p) {
        if (++ticks > 6200) throw new AssertionError("Fittings timeout " + current.detail());
        if (current != null && end == null || !p.onGround()) return false;
        if (current == null) {
            // The last grass cut can leave the worker one block below ground. Keep the stations above it.
            var surface = p.blockPosition().atY(home.getY());
            p.level().setBlockAndUpdate(surface.east(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            p.level().setBlockAndUpdate(surface.west(2), Blocks.FURNACE.defaultBlockState());
            var supply = Map.ofEntries(Map.entry("white_wool", 11), Map.entry("poppy", 9), Map.entry("cornflower", 3),
                    Map.entry("dandelion", 2), Map.entry("stick", 3), Map.entry("oak_planks", 12), Map.entry("sugar_cane", 8),
                    Map.entry("leather", 3), Map.entry("iron_ingot", 3), Map.entry("coal", 2), Map.entry("clay_ball", 3));
            for (var e : supply.entrySet())
                p.getInventory().setItem(p.getInventory().getFreeSlot(), new ItemStack(
                        BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(e.getKey())), e.getValue()));
        } else if (!end.status().equals("succeeded")) throw new AssertionError("Craft " + end);
        while (crafted < furniture.size() && Procure.stock(p, furniture.get(crafted)) > 0) {
            Olympus.LOG.info("HARVEST crafted {} in {} actions", furniture.get(crafted++), actions);
            actions = 0;
        }
        if (crafted == furniture.size()) return stocked(tasks, p);
        var wanted = furniture.get(crafted);
        current = SchematicSupply.next(tasks, worker, p, wanted, 1, actions++, recipes, null, null);
        if (current == null || current instanceof MaterialTrip || actions > 16)
            throw new AssertionError("No local recipe for " + wanted + " via "
                    + (current == null ? "none" : current.detail()) + " with " + SchematicSupply.held(p));
        end = null;
        tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
        return false;
    }

    /** Full inventory with no output stack, a spare partial stack and then real bench cuts. */
    private boolean stocked(Tasks tasks, EntityPlayerMPFake p) {
        var bag = p.getInventory();
        String wanted;
        int amount;
        switch (stocked++) {
            case 0 -> {
                for (int i = 0; i < 36; i++) bag.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                wanted = "polished_deepslate";
                amount = 64;
                if (SchematicSupply.packedCraft(p, wanted, 4))
                    throw new AssertionError("Cannot free a full stack for a single run");
            }
            case 1 -> {
                if (bag.countItem(Items.POLISHED_DEEPSLATE) != 64 || bag.countItem(Items.COBBLED_DEEPSLATE) != 35 * 64)
                    throw new AssertionError("Full pack stack conversion");
                bag.setItem(35, new ItemStack(Items.COBBLED_DEEPSLATE, 4));
                wanted = "polished_deepslate";
                amount = 4;
            }
            case 2 -> {
                if (bag.countItem(Items.POLISHED_DEEPSLATE) != 68 || bag.countItem(Items.COBBLED_DEEPSLATE) != 34 * 64)
                    throw new AssertionError("Use smallest stack first");
                bag.setItem(34, ItemStack.EMPTY);
                wanted = "polished_deepslate_stairs";
                amount = 8;
            }
            case 3 -> {
                if (bag.countItem(Items.POLISHED_DEEPSLATE_STAIRS) != 8 || bag.countItem(Items.POLISHED_DEEPSLATE) != 56)
                    throw new AssertionError("Cut two paid stair batches");
                Olympus.LOG.info("HARVEST packed stack, partial stack and stairs succeeded");
                bag.clearContent();
                bag.setItem(0, new ItemStack(Items.SAND, 6));
                bag.setItem(1, new ItemStack(Items.COAL, 2));
                bag.setItem(2, new ItemStack(Items.OAK_LOG, 4));
                bag.setItem(3, new ItemStack(Items.IRON_AXE));
                actions = 6;
                return windows(tasks, p);
            }
            default -> { return windows(tasks, p); }
        }
        if (!SchematicSupply.readyCraft(wanted, SchematicSupply.held(p)) || !SchematicSupply.packedCraft(p, wanted, amount))
            throw new AssertionError("Missed funded recipe for " + wanted);
        current = SchematicSupply.next(tasks, worker, p, wanted, amount, 0, recipes, null, null);
        if (!(current instanceof SchematicCraft)) throw new AssertionError("Did not use local inventory for " + wanted);
        end = null;
        tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
        return false;
    }

    private boolean windows(Tasks tasks, EntityPlayerMPFake p) {
        if (renew != 0) return nursery(tasks, p);
        var level = p.level();
        var bag = p.getInventory();
        String wanted = "glass_pane";
        if (bag.countItem(Items.GLASS_PANE) == 16) {
            if (bag.countItem(Items.SAND) != 0 || bag.countItem(Items.GLASS) != 0 || bag.countItem(Items.COAL) != 1)
                throw new AssertionError("Six sand and one fuel should pay for sixteen panes");
            if (bag.countItem(Items.SPRUCE_STAIRS) == 4) {
                if (bag.countItem(Items.OAK_LOG) != 4 || bag.countItem(Items.SPRUCE_LOG) < 1)
                    throw new AssertionError("Wrong species paid for spruce stairs");
                Olympus.LOG.info("HARVEST glass after retry, exact spruce harvest and bench stairs succeeded");
                return nursery(tasks, p);
            }
            if (!planted) {
                var base = p.blockPosition().atY(home.getY());
                for (var trunk : List.of(base.north(5), base.south(17))) {
                    boolean oak = trunk.getZ() < base.getZ();
                    for (int y = 0; y < 5; y++) level.setBlockAndUpdate(trunk.above(y),
                            (oak ? Blocks.OAK_LOG : Blocks.SPRUCE_LOG).defaultBlockState());
                    level.setBlockAndUpdate(trunk.above(5), (oak ? Blocks.OAK_LEAVES : Blocks.SPRUCE_LEAVES)
                            .defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
                }
                planted = true;
            }
            wanted = "spruce_stairs";
        }
        current = SchematicSupply.next(tasks, worker, p, wanted, 1, actions++, recipes, null, null);
        if (current == null || current instanceof Gather || current instanceof MaterialTrip trip && !trip.item().equals("spruce_log")
                || actions > 20)
            throw new AssertionError("Requested " + wanted + " got " + (current == null ? "none" : current.detail()));
        Olympus.LOG.info("HARVEST {} via {}", wanted, current.detail());
        end = null;
        tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
        return false;
    }

    private boolean planted;
    private int renew;
    private int legs;
    private BlockPos seed, origin, crown;

    private boolean nursery(Tasks tasks, EntityPlayerMPFake p) {
        var level = p.level();
        var bag = p.getInventory();
        // The mining fixture has a protected overhead plane to X=64. Walk outside the
        // protected spread margin, including all eight blocks around the proposed patch.
        if (renew == 0 && p.getBlockX() < 80) {
            if (++legs > 6) throw new AssertionError("Cannot reach unprotected growing field");
            current = new Walk(p.blockPosition().east(28), 2).timberTrip(p.blockPosition(), tasks.claims());
            end = null;
            tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
            return false;
        }
        if (renew++ == 0) {
            // One visible patch and a real bone. The seed must survive, and only paid pickups count.
            origin = p.blockPosition();
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                var at = origin.offset(x, 0, z);
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(at.above(), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(at.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            }
            bag.clearContent();
            bag.setItem(0, new ItemStack(Items.BONE));
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var soil = origin.below().relative(side, 2);
                level.setBlockAndUpdate(soil, Blocks.MOSS_BLOCK.defaultBlockState());
                if (SeedPatch.moss(p, tasks.claims(), soil) != null) { seed = soil; break; }
                level.setBlockAndUpdate(soil, Blocks.GRASS_BLOCK.defaultBlockState());
            }
            if (seed == null) throw new AssertionError("No growable fixture pad at " + origin);
            current = SchematicSupply.next(tasks, worker, p, "moss_block", 2, 0, recipes, null, null);
        } else if (renew == 2) {
            if (!level.getBlockState(seed).is(Blocks.MOSS_BLOCK) || bag.countItem(Items.MOSS_BLOCK) < 1
                    || bag.countItem(Items.BONE) != 0 || bag.countItem(Items.BONE_MEAL) != 2)
                throw new AssertionError("Paid moss propagation " + SchematicSupply.held(p));
            Olympus.LOG.info("HARVEST moss grown and recovered with source intact");
            origin = p.blockPosition();
            bag.setItem(bag.getFreeSlot(), new ItemStack(Items.SHEARS));
            var trip = new MaterialTrip(tasks.claims(), p, "spruce_leaves", 1, null, null);
            var direction = trip.heading().getClockWise();
            crown = origin.relative(direction, 32);
            level.setBlockAndUpdate(crown.below(), Blocks.SPRUCE_LOG.defaultBlockState());
            level.setBlockAndUpdate(crown, Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
            // Another observation supplies the route, without supplying the trip with coordinates.
            var hit = Sight.ray(p, net.minecraft.world.phys.Vec3.atCenterOf(crown));
            if (!Sight.hits(hit, crown)) throw new AssertionError("Missing visible spruce crown");
            tasks.claims().vision.fieldSource(level.getBlockState(hit.getBlockPos()), hit.getBlockPos(),
                    level.getServer().getTickCount());
            current = trip;
        } else {
            if (!level.getBlockState(crown).isAir() || bag.countItem(Items.SPRUCE_LEAVES) != 1
                    || origin.distSqr(p.blockPosition()) > 9) throw new AssertionError("Missing spruce return");
            Olympus.LOG.info("HARVEST off-course spruce report followed and recovered");
            return true;
        }
        end = null;
        tasks.start(worker, p, UUID.randomUUID(), current, result -> end = result);
        return false;
    }
}
