package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Once the starter is up, uncommitted workers can grow food and upgrade their tools. */
final class VillageWork {
    private final Map<Agent, KitchenGarden> gardens = new HashMap<>();
    private static final List<String> KIT = List.of("Prepare handles", "Craft a pickaxe", "Find exposed stone",
            "Cut a short stair away from town", "Carry the stone back", "Upgrade tools at a workbench");
    private final Map<Agent, Integer> fishing = new HashMap<>();
    private final Map<Agent, Integer> lastQuarry = new HashMap<>();
    private final Map<Agent, Integer> checkedStone = new HashMap<>();
    private final Map<Agent, Integer> nextLedge = new HashMap<>();
    private final Map<Agent, Integer> nextMeal = new HashMap<>();
    private final Map<Agent, LoggingTrip> timber = new HashMap<>();
    private record LoggingTrip(int stock, int until) {}
    private static final List<String> STONE = List.of("Inspect exposed ledges", "Walk clear of the settlement",
            "Work a short quarry stair", "Bring the stone back");
    private static final List<String> SUPPLY = List.of("Catch fresh fish", "Cook food at the furnace", "Keep a spare meal");
    private static final List<String> TOOL = List.of("Prepare handles", "Set up a workbench", "Craft a useful axe");

    /** A reserve is for later. A working axe and pick let a stranded builder earn it. */
    Civilization.Decision firstTools(Agent a, EntityPlayerMPFake p, Tasks tasks, MineTrail trail,
                                     int turns, int retries, int boards, boolean pick) {
        var pack = p.getInventory();
        if (retries >= 2 || trail.active() || pack.getFreeSlot() < 0 || p.getHealth() <= 6
                || tasks.claims().inYard(p.blockPosition())) return null;
        boolean axe = pack.getNonEquipmentItems().stream().anyMatch(s -> s.is(ItemTags.AXES) && FieldTools.usable(s));
        if (axe && pick) return null;
        int stone = Prospect.stone(p);
        boolean sticks = pack.countItem(Items.STICK) >= 2;
        boolean bench = pack.countItem(Items.CRAFTING_TABLE) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        int need = (bench ? 0 : 4) + (sticks ? 0 : 2) + (stone >= 3 ? 0 : 3);
        Skill work;
        if (boards < need) {
            int batches = Math.ceilDiv(need - boards, 4);
            if (CraftPlan.prepare("planks", batches, 2, MenuActions.inventory(p)).isEmpty()) return null;
            work = tasks.craft("planks", batches);
        } else if (!sticks) work = tasks.craft("sticks", 1);
        else {
            var material = stone >= 3 ? "stone_" : "wooden_";
            work = Workshop.craft(tasks, p, Civilization.heading(a, turns), material + (axe ? "pickaxe" : "axe"), 1, trail);
        }
        int stage = boards < need || !sticks ? 0 : 2;
        return axe ? kit(stage == 0 ? 0 : 1, stone, 3, work) : tool(stage, work);
    }

    static boolean grower(Agent agent) {
        return switch (agent.slot()) {
            case "Persephone", "Demeter", "Apollo", "Artemis" -> true;
            default -> false;
        };
    }

    KitchenGarden gardenFor(Agent agent) {
        return gardens.computeIfAbsent(agent, ignored -> new KitchenGarden());
    }

    private final Map<Agent,Integer> helpAfter = new HashMap<>();
    private int nextHelp;

    Skill helpFields(Agent volunteer, EntityPlayerMPFake p, Tasks tasks) {
        return helpFields(volunteer, p, tasks, null);
    }

    /** Count only visible wheat. The worker checks the aisle again on arrival. */
    private static boolean canHarvest(EntityPlayerMPFake p, RiversideGarden.Site patch, boolean feed, boolean bake) {
        int need = Math.max(1, 3 - p.getInventory().countItem(Items.WHEAT));
        for (var at : patch.plots()) {
            if (!Protection.permits(p, at) || Farm.cropAim(p, at) == null) continue;
            var crop = p.level().getBlockState(at);
            if (!crop.is(Blocks.WHEAT)) continue;
            if (((net.minecraft.world.level.block.CropBlock) Blocks.WHEAT).isMaxAge(crop)) {
                if (bake && --need <= 0) return true;
            } else if (feed) return true;
        }
        return false;
    }

    Skill helpFields(Agent volunteer, EntityPlayerMPFake p, Tasks tasks, EntityPlayerMPFake patient) {
        return helpFields(volunteer, p, tasks, patient, false);
    }

    Skill helpFields(Agent volunteer, EntityPlayerMPFake p, Tasks tasks, EntityPlayerMPFake patient, boolean resting) {
        int tick = p.level().getServer().getTickCount();
        var own = gardenFor(volunteer).site();
        boolean emergency = patient == p && MealPolicy.critical(p.getFoodData().getFoodLevel(), p.getHealth());
        if (tick < nextHelp || tick < helpAfter.getOrDefault(volunteer,0) || !p.onGround() || !Farm.ready(p, emergency)
                || p.level() != p.level().getServer().overworld()
                || patient == null && own != null && own.accessible(p, tasks.claims())) return null;
        boolean feed = !emergency && (Farm.slot(p, Items.BONE_MEAL) >= 0 || Farm.slot(p, Items.BONE) >= 0
                && p.getInventory().getFreeSlot() >= 0);
        boolean table = Farm.slot(p, Items.CRAFTING_TABLE) >= 0;
        boolean self = patient == p;
        if (self) {
            if (MealRun.portions(p) > 0 || !Protection.permits(p, p.blockPosition())
                    || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 12000L) return null;
            helpAfter.put(volunteer, tick + 80);
        }
        int slots = table ? 3 : 4;
        // Three wheat become a single loaf. A carried bench frees its
        // own slot while baking and existing seeds can take the next crop.
        if (emergency && table && p.getInventory().countItem(Items.CRAFTING_TABLE) == 1
                && p.getInventory().countItem(Items.WHEAT) < 3) {
            int seeds = p.getInventory().countItem(Items.WHEAT_SEEDS);
            if (seeds > 0 && seeds <= 52) slots = 1;
        }
        boolean bake = MealRun.portions(p) < 2
                && p.getInventory().getNonEquipmentItems().stream().filter(net.minecraft.world.item.ItemStack::isEmpty)
                .limit(slots).count() >= slots
                && (table || patient != null && CraftPlan.prepare("crafting_table", 1, 2, MenuActions.inventory(p)).isPresent());
        if (!bake && (!feed || patient != null)) return null;
        int radius = !self && p.getHealth() >= 14 && p.getFoodData().getFoodLevel() >= 14 ? 48 : 24;
        // Do not repeatedly send the whole crew to the closest immature
        // plot. Prefer useful visible work, then check an unvisited aisle.
        RiversideGarden.Site patch = null, inspect = null;
        double best = Double.POSITIVE_INFINITY, nearest = Double.POSITIVE_INFINITY;
        for (var garden : gardens.values()) {
            var site = garden.site();
            if (site == null || Math.abs(site.center().getY() - p.getBlockY()) > 5) continue;
            double d = site.center().distSqr(p.blockPosition());
            if (d > radius * radius || d >= best || patient != null && site.center().distSqr(patient.blockPosition()) > 48 * 48
                    || !site.accessible(p, tasks.claims())) continue;
            if (canHarvest(p, site, feed, bake)) {
                best = d;
                patch = site;
            } else if (!self && d < nearest && garden.worthChecking(tick)) {
                nearest = d;
                inspect = site;
            }
        }
        if (patch == null) patch = inspect;
        // A hungry resident can check an older crew plot across the hill
        // before setting out on a long hunt. No remote crop reads. On arrival
        // FieldHelp verifies the aisle and enough visible wheat for a loaf.
        if (patch == null && self && (resting || emergency || p.getHealth() >= 8 && p.getFoodData().getFoodLevel() <= 12)
                && !CaveAscent.underBank(p) && !CaveAscent.minePassage(p)) {
            patch = gardens.values().stream().filter(g -> g.worthChecking(tick)).map(KitchenGarden::site)
                    .filter(f -> Math.abs(f.center().getY() - p.getBlockY()) <= (resting || emergency ? 6 : 16)
                            && f.center().distSqr(p.blockPosition()) <= (resting || emergency ? 24 * 24 : 64 * 64)
                            && f.accessible(p, tasks.claims()))
                    .min(java.util.Comparator.comparingDouble(f -> f.center().distSqr(p.blockPosition()))).orElse(null);
        }
        if (patch == null) return null;
        for (var g : gardens.values()) if (patch.equals(g.site())) g.checking(tick);
        nextHelp = tick + 200;
        helpAfter.put(volunteer,tick + (feed ? 600 : 1200));
        if (self) Olympus.LOG.info("event=field_meal agent={} center={}", p.getScoreboardName(), patch.center().toShortString());
        return emergency ? FieldHelp.recovery(tasks, patch) : new FieldHelp(tasks,patch,bake);
    }

    Civilization.Decision next(Agent agent, EntityPlayerMPFake p, Tasks tasks, int turns, int retries,
                               boolean defense) {
        var pack = p.getInventory();
        int tick = p.level().getServer().getTickCount();
        // A failed tool placement should not disable food production. Gardeners need
        // their fourth decision to scout after three unsuccessful seed searches.
        if (defense && retries < 4 && pack.getNonEquipmentItems().stream().noneMatch(s -> s.is(ItemTags.AXES) && FieldTools.usable(s))) {
            if (pack.countItem(Items.STICK) < 2) return tool(0, tasks.craft("sticks", 1));
            return tool(2, Workshop.craft(tasks, p, Civilization.heading(agent, retries),
                    Prospect.stone(p) >= 3 ? "stone_axe" : "wooden_axe", 1));
        }
        int meals = Provisions.count(p);
        if (meals >= 3) return null;
        int cod = pack.countItem(Items.COD), salmon = pack.countItem(Items.SALMON);
        // Keep the last fish of each kind for taming. Never consume a pufferfish.
        if (Math.max(cod, salmon) >= 2) {
            var oven = Workshop.visible(p, Blocks.FURNACE);
            if (oven != null) {
                var recipe = cod >= salmon ? "cooked_cod" : "cooked_salmon";
                return food(1, meals, tasks.smelt(recipe, Math.min(3 - meals, Math.max(cod, salmon) - 1), oven));
            }
        }
        if (cod + salmon < 5 && tick >= fishing.getOrDefault(agent, 0) && Husbandry.rod(p) >= 0
                && Fishing.nearWater(p)) {
            fishing.put(agent, tick + 1200);
            return food(0, meals, Husbandry.fish(tasks));
        }
        // Relief gardeners need the same full irrigated layout as Demeter.
        if (agent.slot().equals("Apollo") || agent.slot().equals("Artemis")) {
            var decision = gardenFor(agent).plan(agent, p, tasks, turns);
            if (decision.action() != null) return decision;
        }
        return null;
    }

    /** Use a spare shift only after the baseline stock and urgent tasks are covered. */
    Civilization.Decision restock(Agent agent, EntityPlayerMPFake p, Tasks tasks, int logs, int boards,
                                  int failures, MineTrail trail) {
        if (trail.active() || !Farm.ready(p) || !p.onGround() || p.getHealth() < 12
                || p.getFoodData().getFoodLevel() < 8 || tasks.claims().inYard(p.blockPosition())
                || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(3).count() < 3)
            return null;
        int tick = p.level().getServer().getTickCount();
        if (tick >= nextMeal.getOrDefault(agent, 0) && Provisions.count(p) < 3
                && Provisions.nearby(p, 10) != null) {
            nextMeal.put(agent, tick + 200);
            return new Civilization.Decision(new Civilization.Goal("Collect food for the crew",
                    List.of("Approach a visible meal", "Pick it up"), 0, Provisions.count(p) + "/3 meals", ""),
                    new Provisions(tasks.claims(), false));
        }
        if (tick >= nextLedge.getOrDefault(agent, 0) && failures < 2 && p.getInventory().getNonEquipmentItems()
                .stream().anyMatch(s -> s.is(ItemTags.PICKAXES) && FieldTools.usable(s))) {
            nextLedge.put(agent, tick + 80);
            var ore = ExposedOre.find(p, tasks.claims());
            if (ore != null) return new Civilization.Decision(new Civilization.Goal("Collect exposed ore for equipment",
                    List.of("Inspect the ledge", "Mine the visible ore", "Recover the drop"), 1, ore.detail(), ""), ore);
            var lead = tasks.claims().vision.ledge(p, tasks.claims());
            if (lead != null) return new Civilization.Decision(new Civilization.Goal("Collect exposed ore for equipment",
                    List.of("Walk to the ledge", "Verify the ore and collect it"), 0, lead.detail(), ""), lead);
        }
        var goal = LumberReserve.forRole(agent.slot());
        var prior = timber.get(agent);
        int stock = logs * 4 + boards;
        // A successful saw cut changes form, not the total stock. Do not send an
        // unsuccessful scout straight back to the same exhausted patch.
        int batches = goal.mill(logs, boards);
        if (batches == 0 && prior != null && stock <= prior.stock() && tick < prior.until()) return null;
        int request = goal.gather(logs, boards);
        if (batches == 0 && request == 0) return null;
        Skill action;
        if (batches > 0) {
            if (CraftPlan.prepare("planks", batches, 2, MenuActions.inventory(p)).isEmpty()) return null;
            action = tasks.craft("planks", batches);
        } else {
            boolean night = Math.floorMod(p.level().getOverworldClockTime(), 24000L) > 11500;
            if (night && (failures >= 2 || p.getHealth() < 14)) return null;
            // A miss pauses this patch briefly. The next search changes its bearing
            // and may use a shared report. Keep exhausted trips bounded at night.
            timber.put(agent, new LoggingTrip(stock, tick + Math.min(200, 60 + failures * 30)));
            // A failed seed search says nothing about nearby timber. Check local trees
            // before travelling to another logger's possibly exhausted pickup site.
            action = night || prior == null || stock > prior.stock()
                    ? new Gather(tasks.claims(), request, null, night ? 8 : 16).search(GroveMemory.bearing(agent.slot(), failures))
                    : tasks.forage(agent, p, request, Math.max(1, failures));
        }
        return new Civilization.Decision(new Civilization.Goal("Stock building timber",
                List.of("Gather logs for posts", "Saw extra logs into boards"), batches == 0 ? 0 : 1,
                logs + "/" + goal.posts() + " logs · " + boards + "/" + goal.boards() + " boards", ""), action);
    }

    /** Spare builders need workable tools too. Prefer exposed ledges before cutting a short, retraceable stair. */
    Civilization.Decision outfit(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement,
                                  int turns, int failures, MineTrail trail, boolean defense) {
        var pack = p.getInventory();
        var items = pack.getNonEquipmentItems();
        boolean pick = FieldTools.redundant(p, "stone_pickaxe");
        boolean axe = items.stream().anyMatch(s -> s.is(ItemTags.AXES) && !s.is(Items.WOODEN_AXE) && FieldTools.usable(s));
        boolean shovel = items.stream().anyMatch(s -> s.is(ItemTags.SHOVELS) && FieldTools.usable(s));
        boolean sword = !defense || items.stream().anyMatch(s -> s.is(ItemTags.SWORDS) && FieldTools.usable(s));
        int stone = Prospect.stone(p);
        int want = (pick ? 0 : 3) + (axe ? 0 : 3) + (shovel ? 0 : 1) + (sword ? 0 : 2);
        var dir = Civilization.heading(agent, turns);
        // Once tools and timber are stocked, keep one stack apiece for the next roof and its sills.
        // Finish an existing stair even if the sun sets or supplies run short on the way back.
        boolean builder = switch (agent.slot()) {
            case "Atlas", "Athena", "Hermes", "Daedalus", "Hestia" -> true;
            default -> false;
        };
        boolean equipped = want == 0 && builder && defense;
        long daylight = Math.floorMod(p.level().getOverworldClockTime(), 24000L);
        boolean fresh = equipped && daylight < 10500 && p.getHealth() >= 14 && p.getFoodData().getFoodLevel() >= 14
                && tasks.storage().entries().stream().noneMatch(e -> e.crew()
                    && e.at().dimension().equals(p.level().dimension().identifier().toString())
                    && e.credited().getOrDefault("cobblestone", 0) >= 64)
                && items.stream().filter(s -> s.isEmpty()).count() >= 4
                && items.stream().anyMatch(s -> s.is(ItemTags.PICKAXES) && FieldTools.usable(s)
                        && !s.is(Items.WOODEN_PICKAXE) && s.getMaxDamage() - s.getDamageValue() > 30);
        if (trail.active()) {
            // This volunteer chose iron or diamonds after stocking their tools.
            // The short quarry's zero stone demand must not send them straight
            // back up the entrance. Keep the ordinary banking and reserve rules.
            if (trail.miningOre() && !trail.returning() && pick && p.getHealth() >= 12
                    && p.getFoodData().getFoodLevel() > 8 && failures < 6)
                return Civilization.diamonds(agent, p, tasks, failures, turns, trail, tasks.landmarks);
            var ret = trail.retrace(tasks, p, false, stone >= (fresh ? 64 : want) || trail.length() >= 12 || failures >= 2
                    || pack.getFreeSlot() < 0 || !pick && (stone >= 3 || pack.countItem(Items.WOODEN_PICKAXE) == 0));
            if (ret != null) return equipped ? material(3, stone, ret.action()) : kit(4, stone, want, ret.action());
        }
        // Use last night's haul before looking for a fresh quarry. A full
        // household should not send builders to dig another supply staircase.
        int tickNow = p.level().getServer().getTickCount();
        int shortfall = (fresh ? 64 : want) - stone;
        if (shortfall > 0 && !trail.active() && !settlement.completed().isEmpty()
                && tickNow >= checkedStone.getOrDefault(agent, 0)) {
            checkedStone.put(agent, tickNow + 200);
            var stock = tasks.furnishings.withdraw(agent, p, tasks, new java.util.HashSet<>(),
                    new StockRun.Need(0, 0, "cobblestone", shortfall));
            if (stock != null) return kit(4, stone, stone + shortfall, stock);
        }
        if (fresh && stone < 64) return masonry(agent, p, tasks, settlement, trail, dir, failures, stone);
        if (want == 0 || pack.getFreeSlot() < 0) return null;
        String recipe = !pick ? stone >= 3 ? "stone_pickaxe" : !FieldTools.redundant(p, "wooden_pickaxe") ? "wooden_pickaxe" : null
                : !axe && stone >= 3 ? "stone_axe" : !sword && stone >= 2 ? "stone_sword"
                : !shovel && stone >= 1 ? "stone_shovel" : null;
        if (recipe != null) {
            if (pack.countItem(Items.STICK) < (recipe.equals("stone_sword") ? 1 : 2))
                return kit(0, stone, want, tasks.craft("sticks", 1));
            return kit(pick ? 5 : 1, stone, want, Workshop.craft(tasks, p, dir, recipe, 1, trail));
        }
        if (!trail.active() && failures == 0) {
            // A failed ledge survey followed by a successful two-block walk is not fresh evidence
            // of stone. Leave room for the rest of the crew before inspecting this district again.
            int tick = p.level().getServer().getTickCount();
            if (tick < lastQuarry.getOrDefault(agent, -1200) + 1200) return null;
            lastQuarry.put(agent, tick);
            return kit(2, stone, want, tasks.quarry(Math.min(3, want - stone)));
        }
        var here = p.blockPosition();
        // Prospect now digs a staircase through soil, but never beside the homes or the yard: walk out first.
        if (!trail.active() && (p.getHealth() < 12 || p.getFoodData().getFoodLevel() < 10 || p.getBlockY() < 48
                || tasks.claims().nearSettlement(here)
                || settlement.completed().stream().anyMatch(e -> here.distSqr(new net.minecraft.core.BlockPos(
                e.x() + e.width() / 2, e.y(), e.z() + e.depth() / 2)) < 24 * 24)))
            return kit(2, stone, want, new Relocate(tasks.claims()));
        var branch = trail.branch(here, dir);
        if (branch == null) return kit(2, stone, want, new Relocate(tasks.claims()));
        return kit(3, stone, want, new Prospect(tasks, branch, false, trail));
    }

    private Civilization.Decision masonry(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement,
                                           MineTrail trail, net.minecraft.core.Direction heading, int failures, int stone) {
        int tick = p.level().getServer().getTickCount();
        if (!trail.active()) {
            if (failures == 0) {
                if (tick - lastQuarry.getOrDefault(agent, -1200) < 1200) return null;
                lastQuarry.put(agent, tick);
                return material(0, stone, tasks.quarry(Math.min(12, 64 - stone)));
            }
            if (failures > 1 || p.getBlockY() < 48) return null;
            // Only start a quarry after the exposed-stone search actually failed.
            if (tick - lastQuarry.getOrDefault(agent, -1200) > 400) return null;
            if (settlement.completed().stream().anyMatch(e -> p.blockPosition().distSqr(
                    new net.minecraft.core.BlockPos(e.x() + e.width() / 2, e.y(), e.z() + e.depth() / 2)) < 28 * 28))
                return material(1, stone, new Relocate(tasks.claims()));
        }
        var direction = trail.branch(p.blockPosition(), heading);
        if (direction == null) return null;
        return material(2, stone, new Prospect(tasks, direction, false, trail));
    }

    private static Civilization.Decision material(int step, int stone, Skill action) {
        return new Civilization.Decision(new Civilization.Goal("Stock roof and foundation stone", STONE, step,
                stone + "/64 stone", ""), action);
    }

    private static Civilization.Decision kit(int step, int stone, int need, Skill action) {
        return new Civilization.Decision(new Civilization.Goal("Upgrade the work kit", KIT, step,
                stone + "/" + need + " stone for remaining tools", ""), action);
    }

    private static Civilization.Decision tool(int step, Skill skill) {
        return new Civilization.Decision(new Civilization.Goal("Prepare a work axe", TOOL, step,
                "Melee defense enabled", ""), skill);
    }

    private static Civilization.Decision food(int step, int meals, Skill skill) {
        return new Civilization.Decision(new Civilization.Goal("Supply fish for the crew", SUPPLY, step,
                meals + "/3 ready meals", ""), skill);
    }
}
