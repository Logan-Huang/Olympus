package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Phase 32 only. The fixture supplies the box, packs and injury. All
 * inventory transfers, recovery and work after setup use server players. */
public final class RecoveryShiftProbe {
    private final Agent worker = new Agent("Demeter", "Demeter");
    private final Agent helper = new Agent("Hermes", "Hermes");
    private final BlockPos box = new BlockPos(3, -60, 0);
    private final UUID id = UUID.randomUUID();
    private enum Mode { PANTRY, STORE, CHANGED_LOAD, BLOCKED, STACKED }
    private final Mode mode;
    private final BlockPos alternate = new BlockPos(-9, -60, 0);
    private int ticks, callbacks;
    private boolean injured, paused, picked;
    private Tasks.Completion result, other;

    public static RecoveryShiftProbe select(String mode) {
        return switch (mode) {
            case "pantryResume" -> new RecoveryShiftProbe(Mode.PANTRY);
            case "storeResume" -> new RecoveryShiftProbe(Mode.STORE);
            case "loadResume" -> new RecoveryShiftProbe(Mode.CHANGED_LOAD);
            case "blockedDoor" -> new RecoveryShiftProbe(Mode.BLOCKED);
            case "stackedCache" -> new RecoveryShiftProbe(Mode.STACKED);
            default -> null;
        };
    }

    private RecoveryShiftProbe(Mode mode) { this.mode = mode; }

    public boolean tick(ServerPlayer patient, ServerPlayer volunteer, Consumer<String> command) {
        var p = (EntityPlayerMPFake) patient;
        var h = (EntityPlayerMPFake) volunteer;
        var tasks = StockProbe.tasks();
        var level = p.level();
        if (mode == Mode.BLOCKED) return blockedDoor(p, h, tasks, command);
        if (mode == Mode.STACKED) return stackedCache(p, tasks, command);
        if (++ticks == 1) {
            check(level.getSeed() == 20261217L && p.getInventory().isEmpty() && h.getInventory().isEmpty(),
                    "Use the empty phase 32 flat fixture");
            command.accept("mode Hermes manual");
            command.accept("mode Demeter manual");
            level.getServer().tickRateManager().setTickRate(100);
            stand(p, box.west(mode == Mode.PANTRY ? 2 : 9));
            stand(h, box.south(2));
            level.setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
            check(tasks.storage().placed(h, box), "No crew placement");
            if (mode == Mode.STORE) {
                load(p);
                load(h);
            } else {
                // One pre-existing loaf belongs to someone else. It must
                // survive inspection, the rock deposit and the withdrawal.
                ((Container) level.getBlockEntity(box)).setItem(0, new ItemStack(Items.BREAD));
                h.getInventory().setItem(0, new ItemStack(Items.BREAD));
                load(p);
                p.getInventory().setItem(34, new ItemStack(Items.DIAMOND_PICKAXE));
                p.getInventory().setItem(35, new ItemStack(Items.DIAMOND, 3));
            }
        }
        if (ticks < 10) return false;
        if (ticks > 1450) throw new AssertionError("Recovery timeout " + tasks.state(worker) + " " + p.position()
                + " food=" + p.getFoodData().getFoodLevel() + " hp=" + p.getHealth() + " other=" + other);
        return mode == Mode.STORE ? storage(tasks, p, h) : pantry(tasks, p, h, command);
    }

    private boolean blockedDoor(EntityPlayerMPFake p, EntityPlayerMPFake h, Tasks tasks, Consumer<String> command) {
        var level = p.level();
        if (++ticks == 1) {
            check(level.getSeed() == 20261217L && p.getInventory().isEmpty(), "Use the flat food fixture");
            command.accept("mode Hermes manual");
            command.accept("mode Demeter civilization");
            level.getServer().tickRateManager().setTickRate(100);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14000L);
            stand(h, new BlockPos(-8, -60, -8));
            stand(p, new BlockPos(0, -60, 0));
            p.setHealth(4);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            var sealed = new BlockPos(5, -60, 0);
            for (var door : java.util.List.of(alternate, sealed)) {
                var plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
                var home = new ProjectJournal.Entry(1, "Hearth house", "built",
                        door.getX() - 3, door.getY(), door.getZ() + 1, 7, 7,
                        java.util.List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                        java.util.stream.IntStream.range(0, plan.blocks().size()).boxed().toList());
                check(Interior.from(home).outside().equals(door), "Wrong entrance");
                tasks.settlement.record(home);
            }
            // Keep the patient outside the recorded footprint. Walking into
            // that footprint would already count as being at a house.
            for (var at : BlockPos.betweenClosed(sealed.offset(-4, 0, -16), sealed.offset(-4, 3, 16)))
                level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
        }
        check(ticks < 900 && p.getHealth() >= 4, "Stalled at blocked entrance " + p.position());
        if (!picked && p.blockPosition().distSqr(alternate) <= 6 && p.onGround()) {
            var bread = new net.minecraft.world.entity.item.ItemEntity(level, alternate.getX() + .5, alternate.getY() + .1,
                    alternate.getZ() + .5, new ItemStack(Items.BREAD));
            bread.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(bread);
            picked = true;
        }
        if (!picked || p.getFoodData().getFoodLevel() <= 16) return false;
        check(p.getInventory().countItem(Items.BREAD) == 0, "No consumption evidence");
        Olympus.LOG.info("BLOCKED_MEAL ticks={} alternate=true ate=true", ticks);
        return true;
    }

    private boolean pantry(Tasks tasks, EntityPlayerMPFake p, EntityPlayerMPFake h, Consumer<String> command) {
        if (ticks == 10) tasks.start(helper, h, UUID.randomUUID(),
                new AtBlock(tasks.claims(), box, new StockCheck(tasks.storage(), box)), r -> other = r);
        var bag = p.getInventory();
        if (ticks == 20) {
            check(other != null && other.status().equals("succeeded"), "Missing initial menu observation");
            // Changing mode cancels an active order. Set it before the walk
            // so only the simulated injury interrupts the assigned work.
            command.accept("mode Demeter civilization");
            if (mode == Mode.CHANGED_LOAD) start(tasks, p, tasks.mineStore.unload(worker, p, tasks, new MineTrail()));
        }
        if (ticks < 20) return false;
        if (!injured) {
            if (mode == Mode.CHANGED_LOAD) {
                check(ticks < 100 && result == null, "No approach to interrupt");
                if (p.getEyePosition().distanceTo(Vec3.atCenterOf(box)) > 4.25) return false;
                check(tasks.state(worker).contains("walking to"), "Deposit already started");
            }
            injured = true;
            p.setHealth(4);
            p.getFoodData().setFoodLevel(14);
            p.getFoodData().setSaturation(0);
            if (mode == Mode.PANTRY) start(tasks, p, new Walk(box.west(7), .45));
            return false;
        }
        paused |= tasks.state(worker).startsWith("returning to ");
        if (ticks < 300) {
            check(bag.countItem(Items.BREAD) == 0 && p.getFoodData().getFoodLevel() == 14 && result == null,
                    "Used uncredited food or resumed while critical");
            return false;
        }
        if (ticks == 300) {
            check(paused && bag.getFreeSlot() >= 0 && bag.countItem(Items.COBBLESTONE) == 64,
                    "No verified space after waiting for food");
            other = null;
            tasks.start(helper, h, UUID.randomUUID(), new AtBlock(tasks.claims(), box,
                    new Transfer("bread", 1, true, box, tasks.storage()).shared()), r -> other = r);
        }
        picked |= bag.countItem(Items.BREAD) == 1;
        if (result == null) return false;
        var stock = tasks.storage().remembered(p, box);
        check(result.id().equals(id) && callbacks == 1, "Wrong work completion " + result);
        if (mode == Mode.CHANGED_LOAD)
            check(result.status().equals("failed") && result.detail().contains("load changed") && ticks < 800,
                    "Replayed a deposit after recovery already banked the surplus " + result);
        else check(result.status().equals("succeeded") && p.blockPosition().distSqr(box.west(7)) <= 1,
                    "Original walk did not finish " + result);
        check(picked && p.getHealth() > 6 && p.getFoodData().getFoodLevel() > 14
                && bag.countItem(Items.BREAD) == 0 && h.getInventory().countItem(Items.BREAD) == 0
                && other != null && other.status().equals("succeeded"), "No meal and regeneration evidence");
        check(stock.items().getOrDefault("bread", 0) == 1 && !stock.credited().containsKey("bread")
                && stock.credited().getOrDefault("cobblestone", 0) == 64 && bag.countItem(Items.COBBLESTONE) == 64
                && bag.countItem(Items.DIAMOND_PICKAXE) == 1 && bag.countItem(Items.DIAMOND) == 3
                && p.containerMenu == p.inventoryMenu, "Private stock, pack or menu changed");
        Olympus.LOG.info("PANTRY_RESUME ticks={} creditedMeal=1 protectedLoaf=1 stored=64 hp={} work={}",
                ticks, p.getHealth(), mode == Mode.PANTRY ? "walk completed" : "changed load retired");
        return true;
    }

    private boolean storage(Tasks tasks, EntityPlayerMPFake p, EntityPlayerMPFake h) {
        if (ticks == 10) start(tasks, p, tasks.mineStore.unload(worker, p, tasks, new MineTrail()));
        if (ticks == 14) {
            check(tasks.state(worker).contains("walking to"), "Expected active walk to the shared chest");
            p.getFoodData().setSaturation(0);
            p.getFoodData().setFoodLevel(0);
        }
        if (ticks == 20) {
            check(tasks.state(worker).startsWith("returning to "), "No suspended visit");
            var work = tasks.mineStore.unload(helper, h, tasks, new MineTrail());
            check(work != null, "Missing second visit");
            tasks.start(helper, h, UUID.randomUUID(), work, r -> other = r);
        }
        if (ticks == 240) check(other != null && other.status().equals("succeeded") && result == null,
                "Paused miner held the landing " + other);
        if (ticks == 850) {
            check(result == null && tasks.current(worker, id), "Checkpoint lost during recovery");
            p.getInventory().setItem(35, new ItemStack(Items.BREAD));
        }
        if (result == null) return false;
        check(ticks > 850 && callbacks == 1 && result.id().equals(id) && result.status().equals("failed")
                && result.detail().contains("extended recovery") && p.getFoodData().getFoodLevel() > 0,
                "Stale task was replayed " + result);
        check(tasks.storage().remembered(h, box).credited().getOrDefault("cobblestone", 0) == 64
                && p.getInventory().countItem(Items.COBBLESTONE) == 128 && h.getInventory().countItem(Items.COBBLESTONE) == 64,
                "Duplicate payment or lost load");
        Olympus.LOG.info("STORE_RESUME ticks={} secondMiner=paid staleVisit=retired stored=64", ticks);
        return true;
    }

    private final java.util.Map<String, Integer> expected = new java.util.HashMap<>();

    /** Bot1's observed pack on a synthetic clearing. All four straight tosses are blocked. */
    private boolean stackedCache(EntityPlayerMPFake p, Tasks tasks, Consumer<String> command) {
        var level = p.level();
        var bag = p.getInventory();
        if (++ticks == 1) {
            check(level.getSeed() == 20261217L && bag.isEmpty() && tasks.storage().entries().isEmpty(),
                    "Use the empty phase 32 flat fixture");
            command.accept("mode Hermes manual");
            level.getServer().tickRateManager().setTickRate(100);
            var here = new BlockPos(0, 72, 0);
            for (var pos : BlockPos.betweenClosed(here.offset(-6,-1,-6), here.offset(6,-1,6)))
                level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(here.relative(side, 3), Blocks.STONE.defaultBlockState());
            stand(p, here);
            var pack = new ItemStack[] {
                    new ItemStack(Items.COBBLESTONE,64), new ItemStack(Items.OAK_SAPLING,10), new ItemStack(Items.LEAF_LITTER,64),
                    new ItemStack(Items.WHEAT_SEEDS,4), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.STRING,2),
                    new ItemStack(Items.WOODEN_AXE), new ItemStack(Items.STONE_AXE), new ItemStack(Items.OAK_PLANKS,37),
                    new ItemStack(Items.SPIDER_EYE,2), new ItemStack(Items.PHANTOM_MEMBRANE,4), new ItemStack(Items.FURNACE,3),
                    new ItemStack(Items.OAK_LOG,10), new ItemStack(Items.GRAVEL,6), new ItemStack(Items.FLINT),
                    new ItemStack(Items.STONE_SHOVEL), new ItemStack(Items.ANDESITE,44), new ItemStack(Items.DIORITE,64),
                    new ItemStack(Items.RAW_IRON,15), new ItemStack(Items.WHEAT), new ItemStack(Items.STONE_PICKAXE),
                    new ItemStack(Items.WOODEN_PICKAXE), new ItemStack(Items.DIORITE,14), new ItemStack(Items.CRAFTING_TABLE,3),
                    new ItemStack(Items.GUNPOWDER,7), new ItemStack(Items.STONE_SHOVEL), new ItemStack(Items.GRANITE,34),
                    new ItemStack(Items.BONE_MEAL), new ItemStack(Items.COBBLESTONE_SLAB,16), new ItemStack(Items.EGG,4),
                    new ItemStack(Items.COAL,10), new ItemStack(Items.CALCITE,2), new ItemStack(Items.RAW_COPPER,4),
                    new ItemStack(Items.COBBLESTONE,64), new ItemStack(Items.DIRT,50), new ItemStack(Items.STICK,17)
            };
            for (int i = 0; i < pack.length; i++) {
                bag.setItem(i, pack[i]);
                expected.merge(LiveSnapshot.item(pack[i]), pack[i].getCount(), Integer::sum);
            }
            expected.put("oak_planks", 29);
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setHealth(6.18f);
            p.getFoodData().setFoodLevel(0);
            p.getFoodData().setSaturation(0);
            check(bag.getFreeSlot() < 0 && MealPolicy.surplus(MenuActions.inventory(p)) == 2, "Wrong full pack");
            command.accept("mode Demeter civilization");
            return false;
        }
        check(ticks < 600 && p.isAlive(), "No cache meal " + tasks.storage().entries() + " " + MenuActions.inventory(p));
        check(p.getOffhandItem().is(Items.SHIELD) && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE),
                "Lost protective equipment");
        if (tasks.storage().entries().isEmpty()) return false;
        var entry = tasks.storage().entries().getFirst();
        if (!entry.crew() || entry.credited().isEmpty() || bag.getFreeSlot() < 0) return false;
        var actual = new java.util.HashMap<>(entry.credited());
        for (var stack : bag.getNonEquipmentItems())
            if (!stack.isEmpty()) actual.merge(LiveSnapshot.item(stack), stack.getCount(), Integer::sum);
        if (!picked) {
            if (!actual.equals(expected)) return false;
            var bread = new ItemEntity(level, p.getX(), p.getY(), p.getZ(), new ItemStack(Items.BREAD));
            bread.setDeltaMovement(Vec3.ZERO);
            check(level.addFreshEntity(bread), "No test ration");
            picked = true;
            return false;
        }
        if (p.getFoodData().getFoodLevel() == 0) return false;
        check(actual.equals(expected) && entry.items().equals(entry.credited()), "Cache contents changed " + actual);
        Olympus.LOG.info("STACKED_CACHE ticks={} food={} stored={} tables=3 planks=29", ticks,
                p.getFoodData().getFoodLevel(), entry.credited());
        return true;
    }

    private void start(Tasks tasks, EntityPlayerMPFake p, Skill work) {
        check(work != null, "No original task");
        tasks.start(worker, p, id, work, r -> { result = r; callbacks++; });
    }

    private static void load(EntityPlayerMPFake p) {
        for (int i = 0; i < 34; i++)
            p.getInventory().setItem(i, new ItemStack(i < 2 ? Items.COBBLESTONE : Items.GRAVEL, 64));
    }

    private static void stand(EntityPlayerMPFake p, BlockPos pos) {
        p.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
        p.connection.resetPosition();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
