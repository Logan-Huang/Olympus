package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable mining stop. Eco's next decision is later than the portable furnace's initial grace.
 * -PlabCase=balanced runs the same kit and checks with the shorter ordinary decision interval. */
public final class FieldShieldProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(-72, SiteStage.FLOOR, 20);
    private static final BlockPos MINE = new BlockPos(154, 13, 121);
    private static final int BATCH = 4; // One for the shield and three for the next ore pick.
    private final Agent miner = new Agent("Hades", "Hades");
    private final String profile = System.getProperty("olympus.test.labCase", "eco");
    private EntityPlayerMPFake p;
    private Initiative initiative;
    private Tasks tasks;
    private FurnaceBlockEntity oven;
    private int ticks, staged, start, placed, firstPlace, packed, picked, firstPack, menus, cooking;
    private int ignited, lit, peak, taken, crafted;
    private boolean shieldGoal, loaded;
    private String last = "";

    @Override public int limit() { return 5000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        check(start != 0 || ticks < 900, "SHIELD_SETUP miner never settled at home and mine");
        if (++ticks == 1) {
            check(profile.equals("eco") || profile.equals("balanced"), "Use eco or balanced");
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("profile " + profile);
            command.accept("spawn Hades");
        } else if (p == null) {
            p = SiteStage.player(server, miner);
            if (p == null) return false;
            command.accept("mode Hades manual");
            command.accept("combat Hades true");
            tasks = StockProbe.tasks();
            initiative = field(AgentManager.class, field(Olympus.class, null, "manager"), "initiative");
            SiteStage.put(p, HOME);
        } else if (staged == 0) {
            if (!p.onGround() || !p.blockPosition().equals(HOME)) return false;
            command.accept("sethome Hades");
            check(initiative.home(miner) != null && initiative.home(miner).position().equals(HOME)
                    && Workshop.visible(p, Blocks.FURNACE) == null, "SHIELD_SETUP expected a remote home without a kiln");
            cave();
            staged = ticks;
        } else if (start == 0) {
            if (ticks - staged < 24 || !p.onGround() || !p.level().isPositionEntityTicking(MINE)) return false;
            check(!tasks.busy(miner) && p.blockPosition().equals(MINE) && !p.level().canSeeSky(MINE)
                    && tasks.settlement.completed().isEmpty() && KilnArchive.of(p.level()).stands().isEmpty()
                    && Workshop.visible(p, Blocks.FURNACE) == null && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null
                    && !tasks.claims().inYard(MINE) && p.getHealth() == 20 && p.getFoodData().getFoodLevel() == 20
                    && p.getMainHandItem().is(Items.STONE_PICKAXE) && p.getOffhandItem().isEmpty()
                    && Olympus.performance().active().name().equals(profile), "SHIELD_SETUP wrong station, profile or miner");
            command.accept("mode Hades civilization");
            start = ticks;
            Olympus.LOG.info("SHIELD_SETUP profile={} interval={} home={} cave={} raw=8 coal=6 boards=8 furnaces=2",
                    profile, Olympus.performance().active().decisionInterval(), HOME.toShortString(), MINE.toShortString());
        } else return observe(ticks - start);
        return false;
    }

    // Synthetic stone room. Public slot counts, fresh tools where remaining durability was unknown.
    private void cave() {
        var level = p.level();
        level.getChunk(MINE.getX() >> 4, MINE.getZ() >> 4);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) for (int y = -1; y <= 4; y++) {
            if (y == -1 || y == 4 || Math.abs(x) == 4 || Math.abs(z) == 4)
                level.setBlock(MINE.offset(x, y, z), Blocks.STONE.defaultBlockState(), 2);
        }
        p.snapTo(new Vec3(154.332107, 13, 121.459503), 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
        p.getInventory().clearContent();
        slot(0, Items.FURNACE, 2);
        slot(1, Items.OAK_LOG, 5);
        slot(2, Items.WOODEN_AXE, 1);
        slot(3, Items.STONE_PICKAXE, 1);
        slot(4, Items.COAL, 6);
        slot(5, Items.DIRT, 8);
        slot(6, Items.DIORITE, 11);
        slot(7, Items.STONE_PICKAXE, 1);
        slot(8, Items.OAK_PLANKS, 8);
        slot(9, Items.ARROW, 2);
        slot(10, Items.GRANITE, 42);
        slot(11, Items.STONE_SWORD, 1);
        slot(12, Items.COBBLESTONE, 51);
        slot(13, Items.ANDESITE, 9);
        slot(14, Items.GRAVEL, 11);
        slot(15, Items.FLINT, 1);
        slot(16, Items.RAW_IRON, 8);
        slot(17, Items.ANDESITE, 64);
        slot(18, Items.COBBLESTONE, 34);
        slot(19, Items.WOODEN_PICKAXE, 1);
        slot(20, Items.ANDESITE, 64);
        slot(21, Items.COBBLESTONE, 44);
        slot(22, Items.CRAFTING_TABLE, 1);
        slot(34, Items.COBBLESTONE, 64);
        slot(35, Items.STICK, 2);
        p.getInventory().setSelectedSlot(3);
    }

    private void slot(int slot, Item item, int count) {
        p.getInventory().setItem(slot, new ItemStack(item, count));
    }

    /** Observation only from here. No direct planner, skill starts or delayed turns. */
    private boolean observe(int age) {
        var stats = p.getStats();
        var bag = p.getInventory();
        String state = tasks.state(miner);
        var goal = initiative.goal(miner, state);
        String step = goal == null ? "-" : goal.objective() + "/" + goal.current();
        if (goal != null && goal.objective().equals("Make shield")) shieldGoal = true;
        check(p.isAlive() && initiative.mode(miner).equals("civilization"), "SHIELD_FAILURE lost miner");
        int uses = stats.getValue(Stats.ITEM_USED, Items.FURNACE);
        packed = stats.getValue(Stats.BLOCK_MINED, Blocks.FURNACE);
        picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.FURNACE);
        if (uses != placed) {
            var stands = KilnArchive.of(p.level()).stands();
            check(uses == placed + 1 && stands.size() == 1 && stands.getFirst().site().equals(stands.getFirst().at())
                    && FieldKilns.crews(p.level(), stands.getFirst().at()), "SHIELD_FAILURE unverified field installation");
            oven = (FurnaceBlockEntity) p.level().getBlockEntity(stands.getFirst().at());
            check(oven.isEmpty() && !hot(), "SHIELD_FAILURE preloaded oven");
            placed = uses;
            if (firstPlace == 0) firstPlace = age;
            Olympus.LOG.info("SHIELD_PLACE age={} n={} at={} goal={}", age, placed, oven.getBlockPos().toShortString(), step);
        }
        if (packed > 0 && firstPack == 0) firstPack = age;
        if (oven != null && oven.isRemoved()) oven = null;
        if (oven != null) {
            if (p.containerMenu instanceof FurnaceMenu menu) {
                check(menu.getSlot(AbstractFurnaceMenu.INGREDIENT_SLOT).container == oven, "SHIELD_FAILURE other oven");
                menus++;
                if (menu.isLit() && menu.getBurnProgress() > 0) cooking++;
            }
            loaded |= oven.getItem(0).is(Items.RAW_IRON);
            if (hot()) {
                // A START_SERVER_TICK menu click can burn its coal before this end-of-tick sample.
                // Require the actual net debit including any fuel still waiting in slot 1.
                if (ignited == 0) {
                    ignited = age;
                    Olympus.LOG.info("SHIELD_HEAT age={} coalHeld={} fuelSlot={} rawSlot={}",
                            age, bag.countItem(Items.COAL), oven.getItem(1), oven.getItem(0));
                }
                lit++;
            }
            if (oven.getItem(2).is(Items.IRON_INGOT)) peak = Math.max(peak, oven.getItem(2).getCount());
        }
        var stock = new Stock();
        int raw = stock.count(Items.RAW_IRON), iron = stock.count(Items.IRON_INGOT);
        int coal = stock.count(Items.COAL), boards = stock.count(Items.OAK_PLANKS);
        int shields = stats.getValue(Stats.ITEM_CRAFTED, Items.SHIELD);
        if (taken == 0 && bag.countItem(Items.IRON_INGOT) == BATCH) taken = age;
        if (crafted == 0 && shields > 0) crafted = age;
        String key = step + " " + state;
        if (!key.equals(last) || age % 200 == 0) {
            last = key;
            Olympus.LOG.info("SHIELD_STEP age={} work={} put={} mined={} pickup={} raw={} iron={} coal={} lit={} peak={} shields={}",
                    age, key, placed, packed, picked, raw, iron, coal, lit, peak, shields);
        }
        check(raw + iron + shields == 8 && boards + shields * 6 == 8 && stock.count(Items.OAK_LOG) == 5
                && coal == (ignited == 0 ? 6 : 5) && stock.count(Items.SHIELD) == shields
                && stock.count(Items.FURNACE) == 2 && stock.count(Items.CRAFTING_TABLE) == 1,
                "SHIELD_BALANCE age=" + age + " work=" + key + " stock=" + stock.items);
        // Allow two complete cold pickup cycles to be witnessed before stopping the baseline.
        boolean cycle = placed >= 3 && picked >= 2 && packed >= 2 && raw == 8 && coal == 6 && shieldGoal;
        boolean equipped = p.getOffhandItem().is(Items.SHIELD);
        if (!cycle && (!equipped || bag.countItem(Items.CRAFTING_TABLE) == 0) && age < 4000) return false;
        Olympus.LOG.info("SHIELD_RESULT profile={} age={} goal={} work={} placed={} first={} packed={} firstPack={} picked={} "
                        + "menus={} loaded={} coalBurned={} ignition={} lit={} cooking={} peak={} taken={} crafted={} equipped={} stock={}",
                profile, age, shieldGoal, key, placed, firstPlace, packed, firstPack, picked,
                menus, loaded, 6 - coal, ignited, lit, cooking, peak, taken, crafted, equipped, stock.items);
        check(shieldGoal && firstPlace > 0, "SHIELD_SETUP no automatic field shield installation");
        check(!cycle, "SHIELD_CYCLE repeatedly packed and replaced the cold furnace without smelting");
        check(equipped, "SHIELD_BLOCKED no equipped shield within 4000 ticks");
        check(placed == 1 && packed == picked && packed == (oven == null ? 1 : 0)
                && (oven == null || oven.isEmpty()) && bag.countItem(Items.FURNACE) == 1 + picked
                && loaded && coal == 5 && cooking > 0 && peak == BATCH && lit >= BATCH * SmeltPlan.COOK_TICKS
                && ignited > firstPlace && taken >= ignited + BATCH * SmeltPlan.COOK_TICKS - 1 && crafted > taken,
                "SHIELD_FAILURE missing paid smelt or repeat installation");
        check(shields == 1 && bag.countItem(Items.RAW_IRON) == 4 && bag.countItem(Items.IRON_INGOT) == 3
                && bag.countItem(Items.COAL) == 5 && bag.countItem(Items.OAK_PLANKS) == 2
                && bag.countItem(Items.CRAFTING_TABLE) == 1 && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 1 && p.containerMenu == p.inventoryMenu
                && p.containerMenu.getCarried().isEmpty() && stock.drops == 0, "SHIELD_FAILURE kit or table not recovered");
        return true;
    }

    private boolean hot() { return oven.getBlockState().getValue(AbstractFurnaceBlock.LIT); }

    /** Count the grid and cursor, never the recipe preview or a second copy of a menu's inventory. */
    private final class Stock {
        final Map<Item, Integer> items = new HashMap<>();
        int drops;
        Stock() {
            for (var stack : p.getInventory().getNonEquipmentItems()) add(stack);
            add(p.getOffhandItem());
            for (var slot : p.containerMenu.slots) if (slot.container instanceof CraftingContainer) add(slot.getItem());
            add(p.containerMenu.getCarried());
            if (oven != null) {
                items.merge(Items.FURNACE, 1, Integer::sum);
                for (int i = 0; i < oven.getContainerSize(); i++) add(oven.getItem(i));
            }
            var stats = p.getStats();
            int tables = stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) - stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
            if (tables > 0) items.merge(Items.CRAFTING_TABLE, tables, Integer::sum);
            for (var drop : p.level().getEntitiesOfClass(ItemEntity.class, new AABB(MINE).inflate(7))) {
                drops++;
                add(drop.getItem());
            }
        }
        void add(ItemStack stack) {
            if (!stack.isEmpty()) items.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        int count(Item item) { return items.getOrDefault(item, 0); }
    }
}
