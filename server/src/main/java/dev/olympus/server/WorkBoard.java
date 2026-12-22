package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;

/** Jobs originate from explicit player requests or from the local management surface. */
final class WorkBoard {
    private final DeliveryStore store = new DeliveryStore();
    private final Map<UUID, Agent> requests = new HashMap<>();
    private final Map<UUID, Integer> last = new HashMap<>();
    // A counted diamond request applies only to the order made on the same server tick.
    private int diamonds = DiamondOrder.DEFAULT, diamondTick = -1;

    void diamonds(int count, int tick) {
        diamonds = count;
        diamondTick = tick;
    }

    Agent current(UUID player) { return requests.get(player); }

    void admit(UUID player, int tick) {
        if (requests.containsKey(player)) throw new IllegalStateException("Already working on your request. Say cancel my request to stop it.");
        if (last.containsKey(player) && tick - last.get(player) < 60) throw new IllegalStateException("Please wait three seconds between requests.");
        last.put(player, tick);
    }

    void started(UUID player, Agent agent) { requests.put(player, agent); }
    void finished(UUID player, Agent agent) { requests.remove(player, agent); }

    Skill make(WorkOrder order, Tasks tasks, Agent agent, EntityPlayerMPFake p) {
        return make(order, tasks, agent, p, 0);
    }

    /** A count only sizes a counted job (blaze rods, pearls, eyes). Zero means the job's own default. */
    Skill make(WorkOrder order, Tasks tasks, Agent agent, EntityPlayerMPFake p, int count) {
        if (count != 0 && order != WorkOrder.BLAZE_RODS && order != WorkOrder.ENDER_PEARLS && order != WorkOrder.EYES_OF_ENDER)
            throw new IllegalArgumentException("That job takes no count");
        return switch (order) {
            case NETHER -> new NetherJourney(tasks, agent, true);
            case OVERWORLD -> new NetherReturn(tasks);
            case REDSTONE, MOB_FARM, GOLD_FARM -> Engineering.create(tasks, Engineering.Plan.valueOf(order.name()));
            case BARTER, NETHERITE, MENDING, TRADING_HALL, BEACON -> Progression.plan(order.id(), tasks, p);
            case BED -> new BedOrder(tasks, p);
            case IRON_PICKAXE -> new IronPickOrder(tasks, agent);
            case DIAMONDS -> new DiamondOrder(tasks, agent,
                    diamondTick == p.level().getServer().getTickCount() ? diamonds : DiamondOrder.DEFAULT);
            case FISH -> Husbandry.fish(tasks);
            case TAME, TAME_WOLF, TAME_CAT, TAME_PARROT -> Husbandry.tame(tasks,
                    order == WorkOrder.TAME ? "any" : order.id().substring(5));
            case WATER, WATER_CHEST -> new WaterDelivery(tasks, agent, store, order == WorkOrder.WATER_CHEST);
            case SORT -> new SortItems(null, null, null);
            case SORT_CHEST -> store.sort(tasks, p);
            case END_GATEWAY -> new GatewayUse();
            case END_CITY -> new EndCity();
            case END_EXIT -> new EndExit();
            case END_CRYSTALS -> new DragonCrystals(tasks.claims());
            case NETHER_PORTAL -> new NetherJourney(tasks, agent, false);
            case BLAZE_RODS -> new BlazeRods(tasks, count == 0 ? NetherRules.DEFAULT_RODS : count, agent);
            case ENDER_PEARLS -> new EnderHunt(tasks.claims(), count > 0 ? count : EnderHunt.DEFAULT);
            case EYES_OF_ENDER -> new EnderEyes(tasks, count > 0 ? count : EnderEyes.DEFAULT);
            case STRONGHOLD -> new StrongholdSearch(tasks.claims());
            case END_PORTAL -> new PortalLight(tasks.claims(), StrongholdView.recall(p), false);
            case ENTER_END -> new EndJourney(tasks, agent);
            case ENCHANTING_TABLE -> new EnchantingSetup(tasks);
            case ENCHANT -> new EnchantJob(tasks);
            case BREW_FIRE_RESISTANCE, BREW_LONG_FIRE_RESISTANCE, BREW_HEALING, BREW_STRONG_HEALING, BREW_STRENGTH,
                 BREW_LONG_STRENGTH, BREW_STRONG_STRENGTH -> Brewery.of(tasks, order);
        };
    }

    int score(WorkOrder order, EntityPlayerMPFake p) {
        return switch (order) {
            // Anyone can use a portal. If one has to be built, start with whoever already has the hard parts.
            case NETHER -> (int) p.getHealth() + p.getFoodData().getFoodLevel() + (FieldKit.diamondPick(p) ? 30 : 0)
                    + 3 * Math.min(10, p.getInventory().countItem(net.minecraft.world.item.Items.OBSIDIAN));
            case OVERWORLD -> (int) p.getHealth() + p.getFoodData().getFoodLevel();
            case REDSTONE, MOB_FARM, GOLD_FARM -> Engineering.score(p, Engineering.Plan.valueOf(order.name()));
            case BARTER, NETHERITE, MENDING, TRADING_HALL, BEACON -> Progression.score(order.id(), p);
            case BED -> BedOrder.score(MenuActions.inventory(p));
            case IRON_PICKAXE -> 12 * Math.min(3, p.getInventory().countItem(net.minecraft.world.item.Items.IRON_INGOT));
            // Prefer a worker already holding an iron pick, then stone, then anyone.
            case DIAMONDS -> FieldKit.advancedPick(p) ? 60 : FieldTools.redundant(p, "stone_pickaxe") ? 30
                    : (int) p.getHealth();
            case WATER, WATER_CHEST -> WaterDelivery.score(p, order == WorkOrder.WATER_CHEST, store);
            case SORT_CHEST -> store.nearby(p) != null ? 100 : 0;
            case SORT -> (int) MenuActions.inventory(p).stream().filter(s -> s.count() > 0).count();
            case FISH, TAME, TAME_WOLF, TAME_CAT, TAME_PARROT -> Husbandry.score(order, p);
            case END_GATEWAY, END_CITY, END_EXIT -> p.level().dimension() == net.minecraft.world.level.Level.END
                    ? (int) p.getHealth() + EndCut.blocks(p) / 4 : 0;
            case END_CRYSTALS -> p.level().dimension() == net.minecraft.world.level.Level.END
                    && DragonCrystals.bow(p) >= 0 ? (int) p.getHealth() + 40 : 0;
            case NETHER_PORTAL -> Math.min(10, p.getInventory().countItem(net.minecraft.world.item.Items.OBSIDIAN)) * 6
                    + (FieldKit.diamondPick(p) ? 20 : 0) + (p.getInventory().countItem(net.minecraft.world.item.Items.WATER_BUCKET) > 0 ? 10 : 0);
            case BLAZE_RODS -> (int) p.getHealth() + (p.getInventory().countItem(net.minecraft.world.item.Items.SHIELD) > 0 ? 20 : 0)
                    + (p.getInventory().countItem(net.minecraft.world.item.Items.BOW) > 0 ? 10 : 0) + (NetherSafety.carriesGold(p) ? 10 : 0);
            case ENDER_PEARLS -> (int) p.getHealth() + Math.min(11, Progression.count(p, net.minecraft.world.item.Items.COBBLESTONE)
                    + Progression.count(p, net.minecraft.world.item.Items.DIRT));
            case EYES_OF_ENDER -> 4 * Math.min(Progression.count(p, net.minecraft.world.item.Items.ENDER_PEARL),
                    2 * Progression.count(p, net.minecraft.world.item.Items.BLAZE_ROD) + Progression.count(p, net.minecraft.world.item.Items.BLAZE_POWDER));
            case STRONGHOLD, END_PORTAL, ENTER_END -> p.level().dimension() == net.minecraft.world.level.Level.OVERWORLD
                    ? 8 * Progression.count(p, net.minecraft.world.item.Items.ENDER_EYE) + (int) p.getHealth() : 0;
            case ENCHANTING_TABLE -> EnchantingSetup.score(p);
            case ENCHANT -> EnchantJob.score(p);
            case BREW_FIRE_RESISTANCE, BREW_LONG_FIRE_RESISTANCE, BREW_HEALING, BREW_STRONG_HEALING, BREW_STRENGTH,
                 BREW_LONG_STRENGTH, BREW_STRONG_STRENGTH -> Brewery.score(p, order);
        };
    }
}
