package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Choose the next real survival action toward one schematic material: take it from settlement storage,
 * use an existing crew skill, or craft it from the server's own recipes. Returns null when only a
 * supply from the owner or another player can provide it.
 */
final class SchematicSupply {
    private SchematicSupply() {}

    static boolean readyCraft(String item, Map<String, Integer> held) {
        return SchematicRecipes.stocked(item, held) != null;
    }

    /** Reuse a free station before walking out to set up another one. AtBlock
     * still acquires the station and Smelt checks the real menu and contents. */
    static Skill heatHere(Tasks tasks, EntityPlayerMPFake p, String item, int due, Map<String,Integer> held) {
        return heatHere(tasks,p,item,due,held,0);
    }

    static Skill heatHere(Tasks tasks, EntityPlayerMPFake p, String item, int due, Map<String,Integer> held, int sparePlanks) {
        int batch = SchematicMaterials.heatable(item, due, held, sparePlanks);
        return fireHere(tasks, p, item.equals("glass") ? item : "stone", batch);
    }

    private static Skill fireHere(Tasks tasks, EntityPlayerMPFake p, String output, int batch) {
        if (batch == 0 || !p.onGround() || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
        var oven = Workshop.visible(p, Blocks.FURNACE, pos -> tasks.claims().availableStation(p, pos)
                && !p.level().getBlockState(pos).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT));
        return oven == null ? null : tasks.smelt(output, batch, oven);
    }

    /** A payable craft that requires neither a trip nor placing a temporary workbench. */
    static Skill onSite(Tasks tasks, EntityPlayerMPFake p, String item, int due) {
        return onSite(tasks, p, item, due, null);
    }

    static Skill onSite(Tasks tasks, EntityPlayerMPFake p, String item, int due, SchematicMaterials.Step quote) {
        if (due < 1 || !p.onGround() || p.containerMenu != p.inventoryMenu || !MenuActions.canUseMenu(p)) return null;
        var cut = Stonecutting.here(tasks, p, item, due);
        if (cut != null) return cut;
        var have = held(p);
        var recipe = quote == null ? SchematicRecipes.stocked(item, have) : quote.recipe();
        if (recipe == null || !recipe.output().equals(item)) return null;
        var run = quote == null ? SchematicMaterials.allocate(recipe, have) : SchematicMaterials.allocate(quote, have);
        if (run.affordable() == 0) return null;
        int batches = SchematicMaterials.batches(recipe, run, due);
        if (p.getInventory().getFreeSlot() < 0
                && !SchematicCraft.fits(p, recipe, run.inputs(), batches, MenuActions.inventory(p))) return null;
        if (recipe.table() && Workshop.withinReach(p, Blocks.CRAFTING_TABLE, pos -> true) == null) return null;
        return new SchematicCraft(tasks.claims(), recipe, run.inputs(), batches);
    }

    /** Can this exact first run pay for its own output space? Used before sending a builder to storage. */
    static boolean packedCraft(EntityPlayerMPFake p, String item, int due) {
        var have = held(p);
        var recipe = SchematicRecipes.stocked(item, have);
        if (recipe == null || due < 1) return false;
        if (p.getInventory().getFreeSlot() >= 0) return true;
        if (recipe.table() && !have.containsKey("crafting_table") && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null)
            return false;
        var run = SchematicMaterials.allocate(recipe, have);
        int batches = SchematicMaterials.batches(recipe, run, Math.min(64, due));
        return SchematicCraft.fits(p, recipe, run.inputs(), batches, MenuActions.inventory(p));
    }

    static boolean mineral(String item) {
        return item.contains("deepslate") || item.contains("blackstone") || item.contains("diorite")
                || item.contains("andesite") || item.contains("quartz") || item.startsWith("crimson_")
                || item.equals("iron_chain") || item.equals("lantern") || item.equals("lightning_rod")
                || item.equals("iron_ingot") || item.equals("copper_ingot") || item.startsWith("stone_brick")
                || item.equals("glass") || item.equals("glass_pane") || nether(item);
    }

    /** Made from something that only the Nether has. */
    static boolean nether(String item) {
        return NetherMaterial.source(item) != null || item.contains("quartz") || item.contains("blackstone") || item.contains("nether")
                || item.startsWith("crimson_") || item.startsWith("warped_") || item.contains("basalt") || item.startsWith("soul_")
                || item.equals("glowstone") || item.equals("redstone_lamp");
    }

    static Map<String, Integer> held(EntityPlayerMPFake p) {
        var counts = new HashMap<String, Integer>();
        for (var s : MenuActions.inventory(p)) if (s.count() > 0 && !s.id().startsWith("reserved:")) counts.merge(s.id(), s.count(), Integer::sum);
        return counts;
    }

    /** A scout can eat before setting out, but a meal cannot waive the health limit. */
    static boolean fieldReady(EntityPlayerMPFake p) {
        int food = p.getFoodData().getFoodLevel();
        float health = p.getHealth();
        return Farm.ready(p) && p.getInventory().getFreeSlot() >= 0 && p.level() == p.level().getServer().overworld()
                && fieldReady(health, food, MealPolicy.low(food, health) && Meal.slot(p) >= 0);
    }

    static boolean fieldReady(float health, int food, boolean meal) {
        return health > 10 && food > 0 && (!MealPolicy.low(food, health) || meal);
    }

    /** Only a direction for a real trip. OutcropSight checks the actual plant and permissions on arrival. */
    static boolean vineLead(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> remaining) {
        return safeVine(tasks, p, remaining, false);
    }

    /** A volunteer or a tool already in progress gets first refusal. Never send a miner for this preparation. */
    static SchematicMaterials.Step vineTool(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> remaining,
                                           Map<String, Integer> held, List<SchematicMaterials.Recipe> recipes,
                                           BooleanSupplier covered) {
        if (held.getOrDefault("iron_ingot", 0) < 2 || p.getInventory().countItem(Items.SHEARS) > 0
                || !p.onGround() || !fieldReady(p) || !safeVine(tasks, p, remaining, true) || covered.getAsBoolean()) return null;
        return MossRecipes.shears(remaining, held, SchematicMaterials.routes(recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS));
    }

    private static boolean safeVine(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> remaining, boolean preparing) {
        if (remaining.getOrDefault("mossy_cobblestone", 0) <= 0) return false;
        var claims = tasks.claims();
        var level = p.level();
        var report = MossRecipes.vineLead(remaining, preparing || StudioHarvest.shears(p) >= 0, claims.vision.forage,
                p.getBlockX(), p.getBlockZ(), level.getServer().getTickCount());
        if (report == null) return false;
        var at = new BlockPos(report.x(), report.y(), report.z());
        return level.isInWorldBounds(at) && level.getWorldBorder().isWithinBounds(at)
                && !Protection.blocked(level, at) && !level.getServer().isUnderSpawnProtection(level, at, p)
                && !claims.building(at) && !claims.inYard(at) && !claims.nearSettlement(at) && !claims.inUse(p, at);
    }

    static Skill next(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                      List<SchematicMaterials.Recipe> recipes, BlockPos avoidFrom, BlockPos avoidTo) {
        // What is in the pack already counts, and a load for a big site comes on top of it.
        return next(tasks, agent, p, item, Math.clamp(due, 1, held(p).getOrDefault(item, 0) + 256), attempts, recipes, avoidFrom, avoidTo, 0, new HashSet<>());
    }

    /** The single-cell path can select the vine recipe independently of the crew's errand planner. */
    static Skill siteNext(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                          List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to, BooleanSupplier allowShears) {
        var inputs = new HashSet<String>();
        var step = next(tasks, agent, p, item, Math.clamp(due, 1, 256), attempts, recipes, from, to, 0, inputs);
        if (step instanceof Craft && inputs.contains("mossy_cobblestone") && inputs.contains("vine")
                && !allowShears.getAsBoolean()) return null;
        return step;
    }

    private static Skill next(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                              List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to, int depth,
                              HashSet<String> visiting) {
        if (depth > 5 || !visiting.add(item)) return null;
        var have = held(p);
        // The stonecutter gives more for the same blocks. Whoever has them goes there, or sets one up when that pays.
        var cut = Stonecutting.step(tasks, agent, p, item, due, attempts, have, recipes, from, to);
        if (cut != null) return cut;
        var ready = SchematicRecipes.stocked(item, have);
        if (ready != null) {
            // Don't skip a payable run for a chest trip or another expedition for the raw ingredient.
            return craft(tasks, agent, p, ready, due, attempts, recipes, from, to, depth, visiting, have);
        }
        if (attempts < 6 && agent != null) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, item, Math.min(64, due)));
            if (visit != null) return visit;
        }
        // Only the final in-world placement has an axe step. Ingredients in crafting recipes
        // still have to match the exact recipe inputs.
        String bark = SchematicRules.unstripped(item);
        if (depth == 0 && bark != null) {
            if (FieldTools.best(p, "axe") < 0)
                return next(tasks, agent, p, "wooden_axe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return next(tasks, agent, p, bark, due, attempts, recipes, from, to, depth + 1, visiting);
        }
        if (item.equals("wooden_axe")) return prepareAxe(tasks, p);
        if (HouseEnvelope.log(item) && item.endsWith("_log")) {
            if (agent == null || !fieldReady(p)) return null;
            return new MaterialTrip(tasks.claims(), p, item, due - have.getOrDefault(item, 0), from, to);
        }
        if (FieldMaterials.ORES.contains(item)) {
            if (agent == null) return null;
            if (!fieldReady(p)) {
                // Procure may open a mine or go for wood. An existing furnace can still fire carried ore.
                int batch = localOre(item, due, have);
                return batch > 0 ? fireHere(tasks, p, item, batch) : null;
            }
            return new Procure(tasks, agent, item, FieldMaterials.dig(item, have.getOrDefault(item, 0), due), new MineTrail(), null);
        }
        if (FieldMaterials.GAME.contains(item)) {
            if (agent == null || !Farm.ready(p)) return null;
            if (!MobDropOrder.weapon(p)) return next(tasks, agent, p, "wooden_sword", 1, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? MobDropOrder.forCrew(p, tasks.claims(), item, due) : null;
        }
        if (item.equals("obsidian")) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0 || p.level() != p.level().getServer().overworld()) return null;
            // One bucket of water over the lava deep down gives the miner some ten blocks.
            String lacking = !FieldKit.diamondPick(p, 150) ? "diamond_pickaxe" : !have.containsKey("water_bucket") ? "water_bucket" : null;
            if (lacking != null) return next(tasks, agent, p, lacking, 1, attempts, recipes, from, to, depth + 1, visiting);
            // The stairs down begin beside the site, not in it.
            if (!fieldReady(p)) return null;
            return near(p.blockPosition(), from, to, 14) ? away(p, from, to, 14) : new LavaMine(tasks, agent);
        }
        if (CopperGrid.stage(item) > 0) return copper(tasks, agent, p, item, due, attempts, recipes, from, to, depth, visiting, have);
        if (item.equals("wheat")) return wheat(tasks, agent, p, due, attempts, recipes, from, to, depth, visiting, have);
        var nether = NetherMaterial.source(item);
        if (nether != null) {
            if (agent == null || !HaulPlan.fetched(item) || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (nether.needsPick && Excavate.pick(p, nether.block.defaultBlockState()) < 0)
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? new QuartzTrip(tasks, agent, p, due, nether) : null;
        }
        if (item.equals("cobbled_deepslate")) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (!new Quarry(tasks.claims(), 1, true).supplied(p, 1))
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? new SlateTrip(tasks, agent, p, due) : null;
        }
        if (item.equals("glass") || item.equals("stone") || item.equals("charcoal")) {
            if (item.equals("glass") && have.getOrDefault("sand", 0) + have.getOrDefault("red_sand", 0) == 0)
                return next(tasks, agent, p, "sand", due, attempts, recipes, from, to, depth + 1, visiting);
            // The fourth action is often just placing the furnace. Don't abandon a smelt part way through.
            return crew(tasks, agent, p, item, due, attempts);
        }
        var ingredient = FieldMaterials.input(item);
        if (ingredient != null) {
            if (have.getOrDefault(ingredient, 0) > 0)
                return crew(tasks, agent, p, item, due, attempts);
            if (!item.equals("terracotta") || have.getOrDefault("clay_ball", 0) >= 4)
                return next(tasks, agent, p, ingredient, due, attempts, recipes, from, to, depth + 1, visiting);
        }
        var wild = WildSource.of(item);
        // Black or brown sheep are rare. Without one in sight white wool and a dye are the shorter way.
        boolean dyed = item.endsWith("_wool") && !item.equals("white_wool") && !sighted(tasks, p, item)
                && recipe(tasks, p, item, have, recipes, SchematicPlan.BENCH) != null;
        if (wild != null && !dyed) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            int missing = Math.max(1, due - have.getOrDefault(item, 0));
            if (item.equals("white_wool") && have.getOrDefault("string", 0) >= 4)
                return tasks.craft("white_wool", Math.min(missing, have.get("string") / 4));
            // A real building order can send a scout without a sighting. Ad-hoc requests stay local.
            if (from == null && wild.yield() == WildSource.Yield.LEAD && !sighted(tasks, p, item)) return null;
            if (!wild.animal() && StudioHarvest.slot(p, item) < 0 || wild.tool() == WildSource.Tool.SHEARS && StudioHarvest.shears(p) < 0) {
                switch (wild.tool()) {
                    case SHEARS -> {
                        if (have.getOrDefault("iron_ingot", 0) >= 2) return tasks.craft("shears", 1);
                        var iron = next(tasks, agent, p, "iron_ingot", 2, attempts, recipes, from, to, depth + 1, visiting);
                        if (iron != null || !item.equals("white_wool")) return iron;
                        return crew(tasks, agent, p, item, due, attempts);
                    }
                    case SHOVEL -> { return next(tasks, agent, p, "wooden_shovel", 1, attempts, recipes, from, to, depth + 1, visiting); }
                    case PICK -> { return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting); }
                    default -> { return null; }
                }
            }
            if ((item.equals("leather") || item.equals("ink_sac")) && !Hunt.axe(p)) return prepareAxe(tasks, p);
            // A fire for every nest that this trip can empty.
            int fires = Math.ceilDiv(Math.min(missing, wild.load()), 3);
            if (item.equals("honeycomb") && have.getOrDefault("campfire", 0) < fires)
                return next(tasks, agent, p, "campfire", fires, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? new MaterialTrip(tasks.claims(), p, item, missing, from, to, tasks.settlement) : null;
        }
        // A local recipe wins over crossing the map when its ingredients are already in the pack.
        boolean local = item.endsWith("_terracotta") && have.getOrDefault("terracotta", 0) >= 8
                && have.getOrDefault(item.replace("_terracotta", "_dye"), 0) > 0
                || item.endsWith("sandstone") && have.getOrDefault(item.replace("sandstone", "sand"), 0) >= 4;
        if (FieldMaterials.source(item) && !local) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (from == null && FieldMaterials.BURIED.contains(item) && !sighted(tasks, p, item)) return null;
            if (!FieldMaterials.BANK.contains(item) && FieldTools.level(p, "pickaxe") < 1)
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? new MaterialTrip(tasks.claims(), p, item, due - have.getOrDefault(item, 0), from, to) : null;
        }
        // The crew's tuned skills first. After repeated failures, for example a bench job that cannot see
        // a table, fall back to the server's own recipe for this item.
        // Use the recipe's exact plank tag all the way down to the species-specific forest trip.
        // Nobody looks for iron to cut out of smooth stone what lies under the grass.
        boolean dug = item.equals("cobblestone");
        if ((attempts < 4 || depth > 0 || dug) && !HouseEnvelope.family(item, "_planks") && CustomSupply.Cut.price(item, 1) == null
                && !item.contains("deepslate") && !nether(item)) {
            var crew = crew(tasks, agent, p, item, due, attempts);
            if (crew != null || dug) return crew;
        }
        if (item.equals("dirt")) return dig(tasks, p, from, to, null);
        if (item.equals("water_bucket")) {
            if (have.getOrDefault("bucket", 0) > 0) return fieldReady(p) ? new FillBucket(tasks.claims()) : null;
            return next(tasks, agent, p, "bucket", 1, attempts, recipes, from, to, depth + 1, visiting);
        }
        var recipe = recipe(tasks, p, item, have, recipes, SchematicPlan.SKILLS);
        if (recipe != null && recipe.kind() == SchematicMaterials.Kind.STONECUT) {
            // Get the station before the blocks when it saves a lot of them, and then only what it takes.
            var station = Stonecutting.prepare(tasks, agent, p, recipe, due, attempts, have, recipes, from, to);
            if (station != null) return station;
            if (Stonecutting.station(p, have) == CutPlan.Station.STANDING)
                return next(tasks, agent, p, recipe.slots().getFirst().getFirst(), Math.ceilDiv(due, recipe.count()), attempts, recipes,
                        from, to, depth + 1, visiting);
            recipe = recipe(tasks, p, item, have, recipes, SchematicPlan.BENCH);
        }
        if (recipe != null && recipe.kind() == SchematicMaterials.Kind.WORLD)
            return world(tasks, agent, p, recipe, due, attempts, recipes, from, to, depth, visiting, have);
        if (recipe == null || recipe.kind() != SchematicMaterials.Kind.CRAFT) return null;
        return craft(tasks, agent, p, recipe, due, attempts, recipes, from, to, depth, visiting, have);
    }

    /** Work with a tool in the open: first what goes in, then the tool, then the work itself. */
    private static Skill world(Tasks tasks, Agent agent, EntityPlayerMPFake p, SchematicMaterials.Recipe recipe, int due, int attempts,
                               List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to, int depth, HashSet<String> visiting,
                               Map<String, Integer> have) {
        String input = recipe.slots().getFirst().getFirst();
        int ready = have.getOrDefault(input, 0);
        boolean bath = recipe.output().endsWith("_concrete"), strip = recipe.output().startsWith("stripped_");
        if (ready == 0) return next(tasks, agent, p, input, due, attempts, recipes, from, to, depth + 1, visiting);
        String lacking = bath ? FieldTools.level(p, "pickaxe") < 1 ? "wooden_pickaxe" : have.containsKey("water_bucket") ? null : "water_bucket"
                : BlockWork.tool(p, recipe.output()) >= 0 ? null : strip ? "wooden_axe" : "shears";
        if (lacking != null) return next(tasks, agent, p, lacking, 1, attempts, recipes, from, to, depth + 1, visiting);
        return bath ? new ConcreteBath(tasks, recipe.output(), Math.min(due, ready), from, to)
                : new BlockWork(tasks, input, recipe.output(), Math.min(due, ready), from, to);
    }

    /**
     * Grain comes from the crew's own fields beside the site: what is ripe is cut, and as long as there are too few of them
     * another one is sown. In between it only grows, and nobody goes there.
     */
    private static Skill wheat(Tasks tasks, Agent agent, EntityPlayerMPFake p, int due, int attempts, List<SchematicMaterials.Recipe> recipes,
                               BlockPos from, BlockPos to, int depth, HashSet<String> visiting, Map<String, Integer> have) {
        if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0 || p.level() != p.level().getServer().overworld()) return null;
        var fields = CrewFields.of(p.level().getServer()).near(p.blockPosition(), CrewFields.WHEAT);
        long now = p.level().getGameTime();
        for (var field : fields) if (field.ripe() <= now)
            return fieldReady(p) ? new WheatField(tasks, field.at(), from, to) : null;
        if (fields.size() >= WheatRows.fields(due)) return null;
        String lacking = Cultivate.tool(p, true, 80) < 0 ? "stone_hoe" : !have.containsKey("water_bucket") ? "water_bucket"
                : have.getOrDefault("wheat_seeds", 0) < WheatRows.SEEDS ? "wheat_seeds" : null;
        if (lacking != null) return next(tasks, agent, p, lacking,
                lacking.equals("wheat_seeds") ? WheatRows.SEEDS : 1, attempts, recipes, from, to, depth + 1, visiting);
        return fieldReady(p) ? new WheatField(tasks, null, from, to) : null;
    }

    /** Green copper is plain copper that has lain in the open for some hours. The crew sets blocks out beside the site and comes back for them. */
    private static Skill copper(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts, List<SchematicMaterials.Recipe> recipes,
                                BlockPos from, BlockPos to, int depth, HashSet<String> visiting, Map<String, Integer> have) {
        if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0 || p.level() != p.level().getServer().overworld()) return null;
        String base = CopperGrid.base(item);
        var yards = CrewFields.of(p.level().getServer()).near(p.blockPosition(), base);
        long now = p.level().getGameTime();
        String tool = FieldTools.level(p, "pickaxe") < 2 ? "stone_pickaxe" : FieldTools.best(p, "axe") < 0 ? "wooden_axe" : null;
        for (var yard : yards) if (yard.ripe() <= now) {
            if (tool != null) return next(tasks, agent, p, tool, 1, attempts, recipes, from, to, depth + 1, visiting);
            return fieldReady(p) ? new CopperYard(tasks, yard.at(), item, due, from, to) : null;
        }
        if (yards.size() >= CopperGrid.yards(due)) return null;
        int blocks = Math.clamp(due, 1, CopperGrid.CELLS.size());
        if (have.getOrDefault(base, 0) < blocks)
            return next(tasks, agent, p, base, blocks, attempts, recipes, from, to, depth + 1, visiting);
        return fieldReady(p) ? new CopperYard(tasks, null, item, due, from, to) : null;
    }

    /** Has the crew seen some of this within a day's walk? */
    private static boolean sighted(Tasks tasks, EntityPlayerMPFake p, String item) {
        return tasks.claims().vision.forage.sighted(item, p.getBlockX(), p.getBlockZ(), MaterialTrip.KNOWN, p.level().getServer().getTickCount());
    }

    /** The cheapest recipe. Where several plants give the same dye, one that somebody has seen comes before a search for another. */
    private static SchematicMaterials.Recipe recipe(Tasks tasks, EntityPlayerMPFake p, String item, Map<String, Integer> have,
                                                    List<SchematicMaterials.Recipe> recipes, java.util.Set<SchematicMaterials.Kind> kinds) {
        if (MossRecipes.supports(item)) {
            var ways = SchematicMaterials.routes(recipes, SchematicPlan.SOURCES, kinds).ways(item);
            var choice = MossRecipes.choose(ways, have, StudioHarvest.shears(p) >= 0,
                    tasks.claims().vision.forage, p.getBlockX(), p.getBlockZ(), p.level().getServer().getTickCount());
            if (choice != null) return choice;
        }
        if (item.endsWith("_dye") || item.startsWith("mossy_")) {
            var near = new HashSet<>(SchematicPlan.SOURCES);
            near.removeIf(source -> WildSource.of(source) != null && !have.containsKey(source) && !sighted(tasks, p, source));
            var known = SchematicMaterials.recipe(item, have, recipes, near, kinds);
            if (known != null) return known;
        }
        return SchematicMaterials.recipe(item, have, recipes, SchematicPlan.SOURCES, kinds);
    }

    static int localOre(String item, int due, Map<String, Integer> held) {
        if (!FieldMaterials.ORES.contains(item) || !item.endsWith("_ingot")) return 0;
        int raw = held.getOrDefault("raw_" + item.substring(0, item.length() - "_ingot".length()), 0);
        int batch = Math.min(raw, Math.clamp(due - held.getOrDefault(item, 0), 0, SmeltPlan.LEAST));
        return batch > 0 && SmeltPlan.fuel(batch, held, id -> false).isPresent() ? batch : 0;
    }

    /** The crew's tuned skill for the next step. For stone any face does that somebody has seen, and one load is for a furnace
     * and the first bricks. */
    private static Skill crew(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts) {
        var skill = CustomSupply.load(tasks, agent, p, item, due, attempts);
        if ((skill instanceof Gather || skill instanceof Quarry || skill instanceof MobDropOrder || skill instanceof Hunt)
                && !fieldReady(p)) return null;
        // Any wood does for a box, a bench or a handle. At a site without trees the crew knows where some stand.
        if (skill instanceof Gather && agent != null) return SiteWood.fetch(tasks, p, Math.clamp(2 * due, 4, 16));
        return skill instanceof Quarry stone && agent != null ? new RockFaces(tasks.claims(), RockFaces.load(due), stone.slate()) : skill;
    }

    /** A top-level craft orders additional output. A nested craft fills its parent's ingredient slots. */
    static int craftDue(String item, int due, int depth, Map<String, Integer> have) {
        return depth == 0 ? due : Math.max(0, due - have.getOrDefault(item, 0));
    }

    private static Skill craft(Tasks tasks, Agent agent, EntityPlayerMPFake p, SchematicMaterials.Recipe recipe,
                               int due, int attempts, List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to,
                               int depth, HashSet<String> visiting, Map<String, Integer> have) {
        due = craftDue(recipe.output(), due, depth, have);
        if (due <= 0) return null;
        int batches = Math.ceilDiv(due, recipe.count());
        var run = SchematicMaterials.allocate(recipe, have);
        if (!run.missing().isEmpty()) {
            // Prefer conversions from held raw ingredients, then field sources, then deeper recipes.
            var slot = run.missing();
            String lacking = slot.stream().filter(o -> readyCraft(o, have)).findFirst()
                    .or(() -> slot.stream().filter(SchematicPlan.SOURCES::contains).findFirst())
                    .or(() -> slot.stream().filter(SchematicMaterials.sourcing(recipes, SchematicPlan.SOURCES,
                            SchematicPlan.SKILLS)).findFirst()).orElse(slot.getFirst());
            int units = batches * Math.max(1, count(recipe, lacking));
            if (slot.size() > 1 && HouseEnvelope.family(lacking, "_planks") && !readyCraft(lacking, have)) {
                // Any wood will do, and the first on the list may not grow anywhere near.
                lacking = grown(tasks, p, slot);
                if (lacking == null) return agent == null || !fieldReady(p) ? null
                        : TimberRange.search(tasks.claims(), agent, p, Math.clamp(Math.ceilDiv(units, 4), 1, 12), 0, 0);
            }
            return next(tasks, agent, p, lacking, units, attempts, recipes, from, to, depth + 1, visiting);
        }
        if (run.affordable() < 1) return null;
        batches = SchematicMaterials.batches(recipe, run, due);
        if (recipe.table() && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) {
            // A furnace is made where the others stand. A table further off is for somebody without wood.
            // The way goes on to the others from there: at a house of the 26th two came from the pit and took the table nearest to them, 44 blocks in all where 28 would do.
            boolean wood = SiteKiln.benches(have);
            var shared = from != null && recipe.output().equals("furnace")
                    ? Workshop.shared(tasks.claims(), p, false, at -> !wood || SiteKiln.handy(tasks.claims().loads, SiteKiln.cell(from), SiteKiln.cell(p.blockPosition()), SiteKiln.cell(at)),
                            at -> tasks.claims().loads.by(SiteKiln.cell(from), SiteKiln.cell(p.blockPosition()), SiteKiln.cell(at))) : Workshop.shared(tasks.claims(), p, false);
            if (shared != null) return shared;
            // Waiting for one's turn at the crew's table is shorter than a walk to a tree for another one.
            if (have.getOrDefault("crafting_table", 0) == 0 && !CraftPlan.tableWood(have) && Workshop.taken(tasks.claims(), p)) return null;
            if (have.getOrDefault("crafting_table", 0) == 0)
                return next(tasks, agent, p, "crafting_table", 1, attempts, recipes, from, to, depth + 1, visiting);
            var spot = bench(p, tasks.claims(), from, to);
            if (spot == null) {
                var cut = drift(p, tasks.claims(), from, to);
                return cut != null ? cut : Workshop.elsewhere(tasks.claims(), p);
            }
            Workshop.placed(p);
            return new Bench(tasks.place("crafting_table", spot), spot.immutable());
        }
        return new SchematicCraft(tasks.claims(), recipe, run.inputs(), batches);
    }

    /** No tree where this worker stands: the nearest wood that somebody has reported, or a look further out. */
    static Skill wood(Tasks tasks, Agent agent, EntityPlayerMPFake p, int logs, BlockPos from, BlockPos to) {
        if (agent == null || !fieldReady(p)) return null;
        String planks = grown(tasks, p, CraftPlan.woods().stream().map(wood -> wood + "_planks").toList());
        return planks == null ? TimberRange.search(tasks.claims(), agent, p, logs, 0, 0)
                : new MaterialTrip(tasks.claims(), p, StudioTimber.log(planks.substring(0, planks.length() - "_planks".length())), logs, from, to);
    }

    /** The planks of the nearest wood that somebody has reported, or null. At most one look at the map for each of the dozen woods. */
    private static String grown(Tasks tasks, EntityPlayerMPFake p, List<String> planks) {
        String best = null;
        double nearest = Double.MAX_VALUE;
        for (var item : planks) {
            if (!HouseEnvelope.family(item, "_planks")) continue;
            var lead = tasks.claims().vision.forage.lead(StudioTimber.log(item.substring(0, item.length() - "_planks".length())), p.getBlockX(), p.getBlockZ(),
                    p.getBlockX(), p.getBlockZ(), MaterialTrip.KNOWN, p.level().getServer().getTickCount());
            if (lead == null) continue;
            double away = Math.hypot(lead.x() - p.getX(), lead.z() - p.getZ());
            if (away < nearest) { nearest = away; best = item; }
        }
        return best;
    }

    /**
     * Dig one visible dirt or grass block from the ground beside the worker, well outside the site. Grass drops dirt.
     * Pillars and temporary faces use it, and the crew can gather it for the plan. A trip for a whole load names the ground
     * that would not come out, stays near the site and does its own walking. Earth comes from one layer only. For that the
     * worker looks at 81 columns at most, with up to nine rays each, once for every block. Grass on it is struck off first.
     */
    static Skill dig(Tasks tasks, EntityPlayerMPFake p, BlockPos from, BlockPos to, java.util.function.Predicate<BlockPos> refused) {
        if (!MenuActions.hasRoom(p, new net.minecraft.world.item.ItemStack(Items.DIRT))) return null;
        var feet = p.blockPosition();
        var level = p.level();
        var eye = p.getEyePosition();
        var choices = new ArrayList<BlockPos>();
        var hidden = new java.util.HashSet<BlockPos>();
        var ground = ground(p);
        BlockPos snow = null;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy : new int[]{-1, 0}) {
            if (Math.abs(dx) + Math.abs(dz) < 2) continue;
            var at = feet.offset(dx, dy, dz);
            if (refused != null && (refused.test(at) || !near(at, from, to, EarthLoad.FARTHEST))) continue;
            // The swing follows the real look ray, which ends at the interaction range. Aim well inside it.
            double reach = eye.distanceTo(top(at));
            if (reach > 4.3 || near(at, from, to, 3)) continue;
            if (seesSnow(p, at.above()) && Protection.permits(p, at.above()) && !tasks.claims().building(at.above()) && !tasks.claims().inYard(at)
                    && p.isWithinBlockInteractionRange(at.above(), 0)
                    && (snow == null || at.above().distSqr(feet) < snow.distSqr(feet))) snow = at.above();
            if (!seesGround(p, at)) continue;
            var state = level.getBlockState(at);
            if (!EarthLoad.soil(state) || trodden(p, at)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at.above()))) continue;
            // Never undermine a block above or open a hole into liquid.
            var above = level.getBlockState(at.above());
            if (!above.isAir() && !above.canBeReplaced() || !above.getFluidState().isEmpty()) continue;
            if (CaveLid.hollow(p, at) || CaveLid.taken(p, at) || !Protection.permits(p, at) || tasks.claims().building(at) || tasks.claims().inYard(at)
                    || !p.isWithinBlockInteractionRange(at, 0) || Place.occupied(p, at.above())) continue;
            // Nobody falls into a pit this leaves behind.
            if (!ShallowCut.leavesAWayOut(new SchematicRoute.Cell(at.getX(), at.getY(), at.getZ()), cell -> {
                var pos = new BlockPos(cell.x(), cell.y(), cell.z());
                return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
            }, cell -> seesGround(p, new BlockPos(cell.x(), cell.y(), cell.z())))) continue;
            // Off a bump or along the edge of a layer, never deeper into a hole.
            if (!LevelDig.allowed(cell(at), ground)) continue;
            var tuft = BareEarth.tuft(p, at);
            if (tuft != null && !BareEarth.wild(p, tasks.claims(), tuft)) continue;
            if (tuft != null) hidden.add(at);
            choices.add(at);
        }
        choices.sort(java.util.Comparator.comparingInt((BlockPos at) -> -LevelDig.score(cell(at), ground)).thenComparing(hidden::contains)
                .thenComparingDouble(at -> eye.distanceToSqr(top(at))));
        for (var at : choices) {
            if (!tasks.claims().salvage.safePath(p, top(at))) continue;
            var cut = new Excavate(tasks.claims(), at, level.getBlockState(at), top(at));
            if (tasks.claims().acquire(p, at, cut)) return new CaveLid(tasks.claims(), new BareEarth(tasks.claims(), at, new FieldCut(tasks.claims(), cut, p, Items.DIRT)), at);
        }
        // In winter the ground lies under snow. Nobody knows what is there before it is swept.
        if (snow != null) return new SchematicBreak(tasks.claims(), snow).snowOnly();
        // Nothing to dig from here. Walk out past the site edge.
        return refused != null || from == null ? null : away(p, from, to, 5);
    }

    private static SchematicRoute.Cell cell(BlockPos at) { return new SchematicRoute.Cell(at.getX(), at.getY(), at.getZ()); }

    /** The ground as the digger sees it from here, a block up or down. Snow hides the ground it lies on, but not its height. */
    private static LevelDig.Heights ground(EntityPlayerMPFake p) {
        var seen = new java.util.HashMap<Long, Integer>();
        return (x, z) -> seen.computeIfAbsent((long) x << 32 | z & 0xffffffffL, key -> {
            for (int dy = 1; dy >= -2; dy--) {
                var at = new BlockPos(x, p.getBlockY() + dy, z);
                if (seesGround(p, at)) return at.getY();
                if (seesSnow(p, at)) return at.getY() - 1;
            }
            return LevelDig.UNKNOWN;
        });
    }

    /** Beside a path, or where somebody else is walking right now. A hole there is in everybody's way. */
    private static boolean trodden(EntityPlayerMPFake p, BlockPos at) {
        for (var side : Direction.Plane.HORIZONTAL) {
            // A path is a little lower than a full block.
            var next = at.relative(side);
            if (Sight.hits(Sight.throughGrass(p, net.minecraft.world.phys.Vec3.atBottomCenterOf(next).add(0, 0.9, 0), Sight.VIEW, net.minecraft.world.level.ClipContext.Fluid.NONE), next)
                    && p.level().getBlockState(next).is(Blocks.DIRT_PATH)) return true;
        }
        return p.level().players().stream().anyMatch(other -> other != p && other.blockPosition().distManhattan(at.above()) <= 1);
    }

    /**
     * A walk to visible footing more than {@code margin} blocks outside the site, away from its middle. Null when none shows.
     * It stays near enough to the site for a builder to keep the job.
     */
    static Skill away(EntityPlayerMPFake p, BlockPos from, BlockPos to, int margin) {
        // Earth stays by the house. A shaft, a field or a row of copper lies further out than that.
        int farthest = margin < EarthLoad.FARTHEST ? EarthLoad.FARTHEST : margin + 8;
        var feet = p.blockPosition();
        var level = p.level();
        double cx = (from.getX() + to.getX()) / 2.0, cz = (from.getZ() + to.getZ()) / 2.0;
        var sides = new ArrayList<>(Direction.Plane.HORIZONTAL.stream().toList());
        sides.sort(java.util.Comparator.comparingDouble(d -> -(d.getStepX() * (feet.getX() - cx) + d.getStepZ() * (feet.getZ() - cz))));
        for (var side : sides) for (int r = 2; r <= 24; r++) for (int dy : new int[]{0, -1, 1}) {
            var spot = feet.relative(side, r).above(dy);
            if (near(spot, from, to, margin) || !near(spot, from, to, farthest)) continue;
            var below = spot.below();
            if (!level.getBlockState(spot).getCollisionShape(level, spot).isEmpty()
                    || !level.getBlockState(spot.above()).getCollisionShape(level, spot.above()).isEmpty()
                    || !level.getBlockState(spot).getFluidState().isEmpty() || !Protection.permits(p, spot)
                    // A layer of snow is footing, too, and hides what carries it.
                    || !seesSnow(p, spot) && (!level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
                    || !seesGround(p, below))) continue;
            return new Walk(spot, 0.6).surfaceTrip(feet);
        }
        return null;
    }

    /** Ground seen at a shallow angle shows only its top face. */
    static net.minecraft.world.phys.Vec3 top(BlockPos pos) {
        return new net.minecraft.world.phys.Vec3(pos.getX() + 0.5, pos.getY() + 0.98, pos.getZ() + 0.5);
    }

    static boolean seesTop(EntityPlayerMPFake p, BlockPos pos) { return Sight.hits(Sight.ray(p, top(pos)), pos); }

    /** The same through grass, for choosing a place. Whoever digs there strikes the grass off first, see {@link BareEarth}. */
    private static boolean seesGround(EntityPlayerMPFake p, BlockPos pos) {
        return Sight.hits(Sight.throughGrass(p, top(pos), Sight.VIEW, net.minecraft.world.level.ClipContext.Fluid.NONE), pos);
    }

    private static boolean seesSnow(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).is(Blocks.SNOW)
                && Sight.hits(Sight.ray(p, net.minecraft.world.phys.Vec3.atBottomCenterOf(pos).add(0, 0.06, 0)), pos);
    }

    static boolean near(BlockPos at, BlockPos from, BlockPos to, int margin) {
        return from != null && at.getX() >= from.getX() - margin && at.getX() <= to.getX() + margin
                && at.getZ() >= from.getZ() - margin && at.getZ() <= to.getZ() + margin;
    }

    /** Tool handles and a portable table can use local planks regardless of the design's timber. */
    private static Skill prepareAxe(Tasks tasks, EntityPlayerMPFake p) {
        if (FieldTools.best(p, "axe") >= 0) return null;
        var stock = held(p);
        boolean sticks = stock.getOrDefault("stick", 0) >= 2;
        boolean table = stock.getOrDefault("crafting_table", 0) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        int boards = stock.entrySet().stream().filter(e -> HouseEnvelope.family(e.getKey(), "_planks"))
                .mapToInt(Map.Entry::getValue).sum();
        int due = 3 + (sticks ? 0 : 2) + (table ? 0 : 4) - boards;
        if (due > 0) {
            int logs = stock.entrySet().stream().filter(e -> HouseEnvelope.log(e.getKey())).mapToInt(Map.Entry::getValue).sum();
            int cuts = Math.ceilDiv(due, 4);
            return boards(tasks, p, logs, cuts);
        }
        if (!sticks) return tasks.craft("sticks", 1);
        if (!table) return tasks.craft("crafting_table", 1);
        if (Workshop.waiting(tasks.claims(), p, false) && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) return null;
        return Workshop.craft(tasks, p, p.getDirection(), "wooden_axe", 1);
    }

    /** The sawyer and the furnace can both use carried logs without leaving the site. */
    static Skill boards(Tasks tasks, EntityPlayerMPFake p, int logs, int cuts) {
        if (logs > 0) return tasks.craft("planks", Math.min(cuts, logs));
        return fieldReady(p) ? SiteWood.fetch(tasks, p, cuts) : null;
    }

    private static int count(SchematicMaterials.Recipe recipe, String item) {
        int n = 0;
        for (var slot : recipe.slots()) if (slot.contains(item)) n++;
        return n;
    }

    /** The crew's own crafting table beside the site. The builder records it and takes it down in cleanup. */
    record Bench(Skill place, BlockPos spot) implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return place.tick(p); }
        @Override public String detail() { return place.detail(); }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return place.yieldForRetreat(p); }
        @Override public void stop(EntityPlayerMPFake p) { place.stop(p); }
    }

    /** In deep snow no cell is free. One beside the worker is cleared then, and the next look finds it. Looks at eight cells. */
    static Skill drift(EntityPlayerMPFake p, Claims claims, BlockPos from, BlockPos to) {
        var level = p.level();
        for (var d : Direction.Plane.HORIZONTAL) for (int reach = 1; reach <= 2; reach++) {
            var spot = p.blockPosition().relative(d, reach);
            if (near(spot, from, to, 1) || claims.inYard(spot) || claims.building(spot) || !Protection.permits(p, spot)
                    || !p.isWithinBlockInteractionRange(spot, 0) || !seesSnow(p, spot) || !level.getBlockState(spot.above()).isAir()
                    || !level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(spot)) || Place.occupied(p, spot)) continue;
            return new SchematicBreak(claims, spot).snowOnly();
        }
        return null;
    }

    /** A free, visible cell beside the worker but outside the site for a portable crafting table, off the outermost path if there is one. Null says why in the log. */
    static BlockPos bench(EntityPlayerMPFake p, Claims claims, BlockPos from, BlockPos to) {
        var feet = p.blockPosition();
        var refused = new StationRefusal();
        BlockPos other = null;
        boolean yard = claims.inYard(feet);
        for (int dy : new int[]{0, 1, -1}) for (var d : Direction.Plane.HORIZONTAL) {
            for (int reach = 1; reach <= 2; reach++) {
                var spot = feet.relative(d, reach).above(dy);
                // Place.occupied excludes the actor, whose feet can straddle the cell boundary. The server refuses that click.
                if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(spot))) {
                    refused.count(StationRefusal.Cause.BODY);
                    continue;
                }
                if (from != null && spot.getX() >= from.getX() - 1 && spot.getX() <= to.getX() + 1
                        && spot.getZ() >= from.getZ() - 1 && spot.getZ() <= to.getZ() + 1) {
                    refused.count(StationRefusal.Cause.BUILDING);
                    continue;
                }
                var level = p.level();
                // Off the sites one layer of snow is built over like the ground it hides.
                boolean snow = !claims.inYard(spot) && Place.stationSnow(p, spot) != null;
                boolean ground = (snow || seesTop(p, spot.below()) && level.getBlockState(spot).isAir()
                        && level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP))
                        && level.getBlockState(spot.above()).isAir();
                var cause = !ground ? StationRefusal.Cause.FOOTING
                        : claims.building(spot) ? StationRefusal.Cause.BUILDING
                        : !Protection.permits(p, spot) ? StationRefusal.Cause.PROTECTED
                        : Place.occupied(p, spot) ? StationRefusal.Cause.OCCUPIED
                        : snow || Place.support(p, spot, true) != null ? null : StationRefusal.Cause.FOOTING;
                if (cause != null) {
                    refused.count(cause);
                    continue;
                }
                // The outermost path is for those at the furnaces, and the ground beside it for the next furnace. At r7-n47a a table stood in front of one.
                if (yard ? claims.inYard(spot) && !claims.lane(spot, p.getUUID()) : !claims.loads.shuts(SiteKiln.cell(spot))) return spot;
                if (other == null) other = spot;
            }
        }
        if (other == null) Workshop.benchless(claims, p, refused);
        return other;
    }
}
