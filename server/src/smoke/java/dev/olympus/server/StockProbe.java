package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Map;

/** Disposable phase 64 extension. Two agents have already stocked the verified house. */
public final class StockProbe {
    private Skill trip;
    private boolean opened;
    private boolean entered;
    private BlockPos barrel;
    private int phase;
    private int ticks;

    public static void verifyCommons(MinecraftServer server, BlockPos pos, int boards) {
        var stock = StockArchive.of(server.overworld());
        var key = new StorageLedger.Location(server.overworld().dimension().identifier().toString(),
                pos.getX(), pos.getY(), pos.getZ());
        var record = stock.known(key);
        check(record != null && stock.fresh(record) && record.credited().getOrDefault("oak_planks", 0) == boards,
                "Missing shared outdoor supplies " + record);
    }

    public boolean tick(MinecraftServer server, ServerPlayer player, BlockPos pos, BlockPos door, ChestBlockEntity box) {
        var p = (EntityPlayerMPFake) player;
        var stock = StockArchive.of(p.level());
        var key = StorageLedger.Location.of(p, pos);
        var before = stock.known(key);
        var bag = p.getInventory();
        check(++ticks < 900, "Supply visit timed out");
        if (phase == 0) {
            if (!p.onGround()) return false;
            check(before != null && before.items().equals(Map.of("cobblestone", 8, "birch_planks", 8))
                    && before.credited().equals(before.items()) && stock.fresh(before), "Missing receipts " + before);
            persist(server, stock, box, before);
            bag.clearContent();
            var tasks = tasks();
            var agent = new Agent("Athena", "Athena");
            check(agent.id().equals(p.getUUID()), "Visitor identity mismatch");
            trip = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 5, "", 0));
            check(trip != null, "No stock selected from known box");
            phase++;
        }
        if (phase == 1) {
            var result = trip.tick(p);
            entered |= p.blockPosition().getZ() > door.getZ();
            if (p.containerMenu instanceof ChestMenu menu) {
                check(menu.getContainer() == box, "Wrong chest opened");
                opened = true;
            }
            if (result == Skill.Outcome.RUNNING) return false;
            trip.stop(p);
            check(result == Skill.Outcome.SUCCESS && opened && entered && p.containerMenu == p.inventoryMenu
                    && !p.level().getBlockState(door).getValue(DoorBlock.OPEN) && p.getBlockZ() < door.getZ(),
                    "Failed to return and close the door " + trip.detail());
            check(before.items().equals(Map.of("cobblestone", 8, "birch_planks", 3))
                    && before.credited().equals(before.items()) && stock.fresh(before)
                    && bag.countItem(Items.BIRCH_PLANKS) == 5 && box.countItem(Items.BIRCH_PLANKS) == 3,
                    "Wrong withdrawal " + before + " " + trip.detail());
            // A resident removing and replacing the same stack must invalidate the receipt.
            var item = box.removeItemNoUpdate(0);
            box.setItem(0, item);
            check(!stock.fresh(before), "Foreign edit still credited");
            p.snapTo(Vec3.atBottomCenterOf(pos.getX() > door.getX() ? pos.west() : pos.east()));
            p.connection.resetPosition();
            trip = new Transfer("birch_planks", 1, false, pos, stock).shared();
            phase++;
            return false;
        }
        var result = trip.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        trip.stop(p);
        if (phase == 2) {
            var after = stock.known(key);
            check(result == Skill.Outcome.FAILED && stock.fresh(after) && after.credited().isEmpty()
                    && bag.countItem(Items.BIRCH_PLANKS) == 5 && box.countItem(Items.BIRCH_PLANKS) == 3,
                    "Changed contents spent or failed to recheck " + after + " " + trip.detail());
            barrel = stock.entries().stream().filter(e -> e.kind().equals("barrel") && e.crew()
                    && e.at().y() == door.getY()).map(e -> new BlockPos(e.at().x(), e.at().y(), e.at().z()))
                    .findFirst().orElseThrow(() -> new AssertionError("Lost pantry placement"));
            trip = new StockCheck(stock, barrel);
            phase++;
            return false;
        }
        var pantry = stock.remembered(p, barrel);
        check(result == Skill.Outcome.SUCCESS && pantry != null && stock.fresh(pantry)
                && p.containerMenu == p.inventoryMenu, "Pantry " + phase + " " + pantry + " " + trip.detail());
        if (phase == 3) {
            check(pantry.items().isEmpty(), "Expected empty pantry");
            trip = new Transfer("birch_planks", 4, true, barrel, stock).shared();
            phase++;
            return false;
        }
        if (phase == 4) {
            check(pantry.credited().equals(Map.of("birch_planks", 4)), "Uncredited pantry deposit");
            trip = new Transfer("birch_planks", 2, false, barrel, stock).shared();
            phase++;
            return false;
        }
        check(pantry.credited().equals(Map.of("birch_planks", 2)) && pantry.items().equals(pantry.credited())
                && bag.countItem(Items.BIRCH_PLANKS) == 3, "Pantry stock mismatch");
        Olympus.LOG.info("STOCK_RUN ticks={} deposited=16 withdrewBoards=5 leftBoards=3 stone=8 pantry=2 persisted=true foreignEditRejected=true", ticks);
        return true;
    }

    // No production test hook. Drive the existing supply skill with the same room locks and ledger.
    public static String roadWorker() {
        var tasks = tasks();
        for (String name : java.util.List.of("Atlas", "Athena", "Hermes"))
            if (tasks.skill(new Agent(name, name)).equals("road")) return name;
        return null;
    }

    static Tasks tasks() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var tasks = AgentManager.class.getDeclaredField("tasks");
            tasks.setAccessible(true);
            return (Tasks) tasks.get(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void persist(MinecraftServer server, StorageLedger ledger, ChestBlockEntity box, StorageLedger.Entry entry) {
        var dir = server.getWorldPath(LevelResource.ROOT).resolve("stock-test");
        var registries = server.registryAccess();
        try (var saved = new SavedDataStorage(dir, server.getFixerUpper(), registries)) {
            var copy = saved.computeIfAbsent(StockArchive.TYPE);
            for (var record : ledger.entries()) copy.ledger.put(record, null);
            saved.saveAndJoin();
        }
        try (var saved = new SavedDataStorage(dir, server.getFixerUpper(), registries)) {
            var copy = saved.get(StockArchive.TYPE);
            check(copy != null && copy.ledger.entries().equals(ledger.entries()), "Lost saved stock");
            check(copy.ledger.snapshot().stream().noneMatch(c -> c.fresh() || !c.available().isEmpty()),
                    "Restored stock usable without seeing the container again");
        }
        var loaded = BlockEntity.loadStatic(box.getBlockPos(), box.getBlockState(), box.saveWithFullMetadata(registries), registries);
        check(loaded instanceof StorageMark mark && mark.olympus$placement() == entry.placement()
                && mark.olympus$revision() == entry.revision(), "Lost placement identity on reload");
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
