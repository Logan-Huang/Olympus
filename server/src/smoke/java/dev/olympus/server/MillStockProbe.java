package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Disposable full-pack replay of the Briarwest supply bill, before and
 * after registering a household chest. Never load a player's save. */
final class MillStockProbe {
    private final Agent iris = new Agent("Iris", "Iris");
    private int ticks, stage;
    private boolean invited, opened;
    private BlockPos box, door;
    private Tasks.Completion result;
    private Map<String,Integer> original;

    boolean selected() { return "millStock".equals(System.getProperty("olympus.test.shaftReturn")); }

    private void load(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        bag.clearContent();
        String[] ids = ("cobbled_deepslate stone_sword cobbled_deepslate iron_pickaxe oak_log cobbled_deepslate stick "
                + "diamond_pickaxe wooden_sword oak_sapling leaf_litter wooden_pickaxe coal cobblestone cobblestone "
                + "stone_pickaxe cobblestone cobblestone dirt andesite granite raw_iron diorite cobbled_deepslate "
                + "cobbled_deepslate tuff cobbled_deepslate crafting_table rotten_flesh cobbled_deepslate gravel "
                + "cobbled_deepslate flint tuff furnace oak_planks").split(" ");
        int[] counts = {64,1,64,1,27,64,4,1,1,7,5,1,7,54,64,1,64,40,20,37,12,2,8,64,64,64,64,1,2,64,22,63,1,4,1,64};
        for (int i = 0; i < 36; i++)
            bag.setItem(i, new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(ids[i])), counts[i]));
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.getFoodData().setFoodLevel(10);
        original = StorageLedger.totals(MenuActions.inventory(p));
        if (bag.getFreeSlot() >= 0 || original.get("cobbled_deepslate") != 511)
            throw new AssertionError("Wrong test pack " + original);
    }

    private void start(EntityPlayerMPFake p, Tasks tasks) {
        var plan = StudioHouses.timber(StudioHouses.local(Blueprint.cottage("briarwest", 7, 7, "oak", 3), "oak"));
        var layout = new BuildLayout(plan, false, true);
        var reports = new CrewReports(p.level().getServer(), null,
                List.of(new Agent("Atlas","Atlas"), new Agent("Athena","Athena"), iris), null);
        var supplies = new BaseSupplies(tasks, new BlockPos(-9, 108, -60), layout, 2, reports, 0, -1, null);
        supplies.masonry(Map.of());
        result = null;
        tasks.start(iris, p, UUID.randomUUID(), supplies, done -> result = done);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Iris");
        }
        if (!(server.getPlayerList().getPlayer(iris.id()) instanceof EntityPlayerMPFake p)) return false;
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Iris manual");
            server.tickRateManager().setTickRate(100);
            var target = new HouseVisitProbe().shell(server.overworld(), tasks);
            box = target.at();
            door = Interior.from(tasks.settlement.completed().getFirst()).door();
            // Replacing naturally generated grass below the fixture can
            // dislodge seeds. Start the exact inventory replay on clean ground.
            for (var drop : p.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(door).inflate(10),
                    entity -> entity.getItem().is(Items.WHEAT_SEEDS))) drop.discard();
            p.snapTo(Vec3.atBottomCenterOf(target.stance()));
            p.connection.resetPosition();
            load(p);
            return false;
        }
        if (ticks > 1400) throw new AssertionError("Mill timeout " + tasks.state(iris));
        if (ticks < 30 || stage == 2 && ticks < 60 || !p.onGround()) return false;
        boolean open = p.level().getBlockState(door).getValue(DoorBlock.OPEN);
        opened |= open;
        if (stage == 0 || stage == 2) {
            start(p, tasks);
            stage++;
            return false;
        }
        if (result == null) return false;
        var stock = StorageLedger.totals(MenuActions.inventory(p));
        if (stage == 1) {
            if (!result.status().equals("failed") || !result.detail().contains("No room for output (planks 0/8)")
                    || !original.equals(stock) || !tasks.storage().placed(p, box))
                throw new AssertionError("No authorized storage " + result + " " + stock);
            p.snapTo(Vec3.atBottomCenterOf(new BlockPos(0, 104, -26)));
            p.connection.resetPosition();
            stage++;
            return false;
        }
        var expected = new HashMap<>(original);
        expected.put("cobbled_deepslate", 255);
        expected.put("oak_log", 19);
        expected.put("oak_planks", 94);
        expected.put("stick", 8);
        var receipt = tasks.storage().remembered(p, box);
        if (!result.status().equals("succeeded") || !expected.equals(stock) || open || !opened
                || !p.getOffhandItem().is(Items.SHIELD) || p.containerMenu != p.inventoryMenu
                || !tasks.storage().fresh(receipt) || !receipt.credited().equals(Map.of("cobbled_deepslate", 256)))
            throw new AssertionError("Milling failed " + result + " " + stock + " " + receipt);
        Olympus.LOG.info("MILL_STOCK ticks={} paid={} posts=19 boards=94 sticks=8 doorClosed=true", ticks, receipt.credited());
        return true;
    }
}
