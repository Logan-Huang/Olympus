package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Test-only loaded packs at a bare mine entrance. No chest is supplied. */
public final class MineStoreProbe {
    private final PackedForageProbe forage = List.of("atlasMeal", "irisMeal").contains(System.getProperty("olympus.test.mineBay", ""))
            ? new PackedForageProbe() : null;
    private final PackedMealProbe meal = "packedMeal".equals(System.getProperty("olympus.test.mineBay"))
            ? new PackedMealProbe() : null;
    private final DirtCapProbe dirtCap = "dirtCap".equals(System.getProperty("olympus.test.mineBay"))
            ? new DirtCapProbe() : null;
    private final ExitBayProbe exitBay = java.util.Set.of("exit", "exitOne", "exitTwo")
            .contains(System.getProperty("olympus.test.mineBay", "")) ? new ExitBayProbe() : null;
    private final BendProbe branch = "bend".equals(System.getProperty("olympus.test.mineBay")) ? new BendProbe() : null;
    private final List<Agent> miners = new ArrayList<>();
    private int ticks;
    private String failure;
    private int completed;
    private final SeedPatchProbe patch = "seedPatch".equals(System.getProperty("olympus.test.mineBay"))
            ? new SeedPatchProbe() : null;
    private final MineRestProbe rest = List.of("rest", "restEmpty", "restDonor", "restOrder")
            .contains(System.getProperty("olympus.test.mineBay", "")) ? new MineRestProbe() : null;
    private final HarvestReliefProbe harvest = "loaf".equals(System.getProperty("olympus.test.mineBay"))
            ? new HarvestReliefProbe() : null;
    private final FieldRotationProbe rotation = "rotation".equals(System.getProperty("olympus.test.mineBay"))
            ? new FieldRotationProbe() : null;
    private final PantryProbe pantry = List.of("pantry", "leaf", "planter").contains(System.getProperty("olympus.test.mineBay", ""))
            ? new PantryProbe() : null;
    private final FieldRationsProbe rations = "rations".equals(System.getProperty("olympus.test.mineBay"))
            ? new FieldRationsProbe() : null;
    private final WarmKilnProbe warmKiln = "kiln".equals(System.getProperty("olympus.test.mineBay")) ? new WarmKilnProbe() : null;
    private final MineHuntProbe mineHunt = List.of("hunt", "herd", "fists").contains(System.getProperty("olympus.test.mineBay", ""))
            ? new MineHuntProbe("herd".equals(System.getProperty("olympus.test.mineBay")), "fists".equals(System.getProperty("olympus.test.mineBay"))) : null;
    private final SharedStairProbe stair = "stairs".equals(System.getProperty("olympus.test.mineBay"))
            ? new SharedStairProbe() : null;
    private final LateShiftProbe late = List.of("lateStair", "ironTurn").contains(System.getProperty("olympus.test.mineBay", ""))
            ? new LateShiftProbe() : null;
    private final PackedExitProbe packed = List.of("handles", "merge").contains(System.getProperty("olympus.test.mineBay", ""))
            ? new PackedExitProbe() : null;
    private final boolean fullHouse = Boolean.getBoolean("olympus.test.fullHouse");
    private final boolean builder = "builder".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean bulk = "surface".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean cliff = "cliff".equals(System.getProperty("olympus.test.mineBay"));
    private BlockPos blocked;
    private boolean turnedBack;
    private BlockPos roomChest;
    private Skill check;
    private final MineBayProbe bay = List.of("true", "bare", "rock", "shield", "crossing", "replace").contains(System.getProperty("olympus.test.mineBay", "false"))
            ? new MineBayProbe() : null;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (forage != null) return forage.tick(server, command);
        if (meal != null) return meal.tick(server, command);
        if (patch != null) return patch.tick(server, command);
        if (rest != null) return rest.tick(server, command);
        if (harvest != null) return harvest.tick(server, command);
        if (rotation != null) return rotation.tick(server, command);
        if (dirtCap != null) return dirtCap.tick(server, command);
        if (exitBay != null) return exitBay.tick(server, command);
        if (pantry != null) return pantry.tick(server, command);
        if (rations != null) return rations.tick(server, command);
        if (warmKiln != null) return warmKiln.tick(server, command);
        if (mineHunt != null) return mineHunt.tick(server, command);
        if (branch != null) return branch.tick(server, command);
        if (stair != null) return stair.tick(server, command);
        if (late != null) return late.tick(server, command);
        if (packed != null) return packed.tick(server, command);
        if (bay != null) return bay.tick(server, command);
        var level = server.overworld();
        var list = server.getPlayerList();
        if (miners.isEmpty()) {
            miners.add(new Agent("Hades", "Hades"));
            for (var slot : Roster.SLOTS) {
                if (miners.size() >= Integer.getInteger("olympus.test.mineStore", 1)) break;
                if (slot.equals("Hades")) continue;
                miners.add(new Agent(slot, slot));
                command.accept("spawn " + slot);
            }
        }
        for (var agent : miners) if (list.getPlayer(agent.id()) == null) return false;
        if (ticks == 0) {
            server.tickRateManager().setTickRate(200);
            var center = new BlockPos(12, 72, 12);
            if (fullHouse) {
                var plan = Blueprint.cottage("hearth",7,7,"oak",0);
                var home = new ProjectJournal.Entry(1,"Hearth house","built",9,72,14,7,7,
                        List.of("Atlas","Hermes","Athena"),plan.blocks(),
                        java.util.stream.IntStream.range(0,plan.blocks().size()).boxed().toList());
                StockProbe.tasks().settlement.record(home);
                roomChest = center.south(3);
            }
            for (var cell : BlockPos.betweenClosed(center.offset(-15, -1, -15), center.offset(15, -1, 15)))
                level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            if (fullHouse) {
                level.setBlockAndUpdate(roomChest,Blocks.CHEST.defaultBlockState());
                var room = (net.minecraft.world.Container) level.getBlockEntity(roomChest);
                for (int slot=0;slot<27;slot++) room.setItem(slot,new ItemStack(Items.COBBLESTONE,64));
            }
            int i = 0;
            for (var agent : miners) {
                command.accept("mode " + agent.slot() + " manual");
                var p = list.getPlayer(agent.id());
                double angle = 2 * Math.PI * (i - 1) / Math.max(1, miners.size() - 1);
                var where = i++ == 0 ? center
                        : center.offset((int) Math.round(Math.cos(angle) * 7), 0, (int) Math.round(Math.sin(angle) * 7));
                p.snapTo(Vec3.atBottomCenterOf(where), 0, 0);
                p.connection.resetPosition();
                var bag = p.getInventory();
                if (!bag.isEmpty()) throw new AssertionError("Expected empty miner");
                bag.setItem(0, new ItemStack(Items.CRAFTING_TABLE));
                bag.setItem(1, new ItemStack(Items.OAK_PLANKS, 8));
                if (cliff) {
                    if (miners.size() != 1 || fullHouse) throw new AssertionError("Use one miner at the cliff");
                    blocked = center.east(3);
                    level.setBlockAndUpdate(blocked, Blocks.CHEST.defaultBlockState());
                    if (!StockProbe.tasks().storage().placed((EntityPlayerMPFake) p, blocked))
                        throw new AssertionError("Missing cliff box");
                    for (var pos : BlockPos.betweenClosed(blocked.offset(-1, 0, -1), blocked.offset(1, 3, 1)))
                        if (!pos.equals(blocked)) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                    p.snapTo(Vec3.atBottomCenterOf(center.west(5)), 0, 0);
                    p.connection.resetPosition();
                }
                for (int slot = 2; slot < 34; slot++)
                    bag.setItem(slot, new ItemStack(slot < 4 ? Items.COBBLESTONE : Items.GRAVEL, 64));
                if (builder) {
                    bag.setItem(34, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                    bag.setItem(35, new ItemStack(Items.DIORITE, 64));
                }
                if (bulk) {
                    if (miners.size() != 1) throw new AssertionError("Run surface with one miner");
                    for (int slot = 2; slot < 26; slot++) bag.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
                    bag.setItem(26, new ItemStack(Items.ANDESITE, 12));
                    bag.setItem(27, new ItemStack(Items.DIORITE, 64));
                    bag.setItem(28, new ItemStack(Items.GRANITE, 23));
                    bag.setItem(29, new ItemStack(Items.TUFF, 59));
                }
            }
        }
        var tasks = StockProbe.tasks();
        if (fullHouse && (ticks==5 || ticks==6)) {
            var miner=miners.getFirst();
            var p=(EntityPlayerMPFake) list.getPlayer(miner.id());
            if (check==null) {
                if (!tasks.storage().placed(p,roomChest)) throw new AssertionError("No room witness");
                if (tasks.mineStore.unload(miner,p,tasks,new MineTrail())!=null)
                    throw new AssertionError("Opened overflow before seeing home capacity");
                check=new StockCheck(tasks.storage(),roomChest);
            }
            var result=Solo.tick(check, p);
            if (result==Skill.Outcome.FAILED || ticks==6 && result!=Skill.Outcome.SUCCESS)
                throw new AssertionError("Room inspection failed");
            if (result==Skill.Outcome.SUCCESS) check.stop(p);
        }
        boolean retry = cliff && failure != null && !turnedBack;
        if (retry) {
            if (!failure.contains("cannot reach the shared chest") && !failure.contains("walking to"))
                throw new AssertionError("Unexpected detour " + failure);
            failure = null;
            completed = 0;
            turnedBack = true;
        }
        if (++ticks == 12 || retry) for (var agent : miners) {
            var p = (EntityPlayerMPFake) list.getPlayer(agent.id());
            var job = builder ? tasks.mineStore.construction(agent, p, tasks)
                    : tasks.mineStore.unload(agent, p, tasks, new MineTrail());
            if (job == null) throw new AssertionError("Expected storage job for " + agent.slot());
            tasks.start(agent, p, UUID.randomUUID(), job, result -> {
                if (!result.status().equals("succeeded")) failure = result.toString();
                completed++;
            });
        }
        if (failure != null || ticks > 2000) throw new AssertionError("Mine storage " + completed + " " + failure
                + " at " + list.getPlayer(miners.getFirst().id()).position());
        if (completed != miners.size()) return false;
        if (cliff && (!turnedBack || !((net.minecraft.world.Container)level.getBlockEntity(blocked)).isEmpty()))
            throw new AssertionError("The blocked chest should remain untouched after a failed approach");
        var entries = tasks.storage().entries().stream()
                .filter(e -> !cliff || !new BlockPos(e.at().x(), e.at().y(), e.at().z()).equals(blocked))
                .filter(e -> !fullHouse
                || !new BlockPos(e.at().x(), e.at().y(), e.at().z()).equals(roomChest)).toList();
        if (fullHouse && ((net.minecraft.world.Container)level.getBlockEntity(roomChest))
                .countItem(Items.COBBLESTONE)!=27*64) throw new AssertionError("Private stock changed");
        if (entries.size() != 1) throw new AssertionError("Duplicate shared chests " + entries);
        var receipt = entries.getFirst();
        if (fullHouse && !tasks.claims().outsideFrontage(new BlockPos(receipt.at().x(), receipt.at().y(), receipt.at().z()),4))
            throw new AssertionError("Chest blocked the entrance");
        if (!receipt.crew() || !tasks.storage().fresh(receipt)
                || receipt.credited().getOrDefault("cobblestone", 0) != 64 * (bulk ? 23 : miners.size()))
            throw new AssertionError("Incorrect mining receipt " + receipt);
        if (bulk && (tasks.storage().space(receipt).needsSort() || !receipt.credited().equals(java.util.Map.of(
                "cobblestone", 1472, "andesite", 12, "diorite", 64, "granite", 23, "tuff", 59))))
            throw new AssertionError("Unexpected bulk stock " + receipt);
        int boards = 0;
        for (var agent : miners) {
            var inv = list.getPlayer(agent.id()).getInventory();
            if (builder && (inv.getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count() < 5
                    || inv.countItem(Items.DIORITE) != 64
                    || inv.countItem(Items.COBBLED_DEEPSLATE) != 64))
                throw new AssertionError("Did not free five slots with the build materials intact");
            boards += inv.countItem(Items.OAK_PLANKS);
            if (inv.countItem(Items.COBBLESTONE) != 64 || inv.countItem(Items.CHEST) != 0
                    || inv.countItem(Items.CRAFTING_TABLE) != 1) throw new AssertionError("Unexpected remaining kit " + agent.slot());
        }
        if (boards != 8 * (miners.size() - 1)) throw new AssertionError("Wrong payment for one chest");
        Olympus.LOG.info("MINESTORE miners={} chests=1 paid=8 credited={} ticks={}", miners.size(), receipt.credited(), ticks);
        return true;
    }
}
