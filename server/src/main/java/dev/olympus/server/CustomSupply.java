package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Select one ordinary survival action. The caller recounts the real pack after each action. */
final class CustomSupply {
    private final Tasks tasks;
    private final Agent member;
    private final EntityPlayerMPFake p;
    private final int attempts;
    private final List<Stack> stock;

    private CustomSupply(Tasks tasks, Agent member, EntityPlayerMPFake player, int attempts) {
        this.tasks = tasks;
        this.member = member;
        p = player;
        this.attempts = attempts;
        stock = MenuActions.inventory(player);
    }

    /** Most pieces of one step. */
    private static final int BATCH = 32;

    /** How many to have after the next step of a load of {@code desired}. A pack with 32 already is not the end of a larger one. */
    static int next(int have, int desired) { return Math.min(have + BATCH, desired); }

    /** One step of a load for a site, on top of what is in the pack. */
    static Skill load(Tasks tasks, Agent member, EntityPlayerMPFake p, String exactItem, int desired, int attempts) {
        int have = SchematicSupply.held(p).getOrDefault(exactItem, 0);
        return desired <= have ? null : step(tasks, member, p, exactItem, next(have, desired), attempts);
    }

    static Skill fetch(Tasks tasks, Agent member, EntityPlayerMPFake p, String exactItem, int desired, int attempts) {
        return step(tasks, member, p, exactItem, Math.min(BATCH, desired), attempts);
    }

    private static Skill step(Tasks tasks, Agent member, EntityPlayerMPFake p, String exactItem, int desired, int attempts) {
        if (attempts < 0 || attempts >= 32 || desired < 1 || exactItem == null || !StudioPalette.allowed(exactItem)
                || !Farm.ready(p) || !Protection.permits(p, p.blockPosition())) return null;
        return new CustomSupply(tasks, member, p, attempts).need(exactItem, desired);
    }

    private int count(String id) {
        return stock.stream().filter(s -> s.id().equals(id)).mapToInt(Stack::count).sum();
    }

    record Cut(String recipe, String output, String input, int boards, int sticks, int times) {
        FrameKit.Batch batch(int runs) { return new FrameKit.Batch(recipe, output, runs, Map.of(), input); }

        /** The output is species-specific even for recipes sharing an internal recipe name. */
        static Cut price(String id, int due) {
            for (var suffix : List.of("stairs", "slab", "fence", "door", "trapdoor", "fence_gate", "sign", "button", "pressure_plate")) {
                String tail = "_" + suffix;
                if (!HouseEnvelope.family(id, tail)) continue;
                String plank = id.substring(0, id.length() - tail.length()) + "_planks";
                int yield = switch (suffix) {
                    case "stairs" -> 4;
                    case "slab" -> 6;
                    case "fence", "door", "sign" -> 3;
                    case "trapdoor" -> 2;
                    default -> 1;
                };
                int times = Math.clamp(Math.ceilDiv(due, yield), 1, 8);
                int boards = switch (suffix) {
                    case "slab" -> 3;
                    case "fence" -> 4;
                    case "fence_gate", "pressure_plate" -> 2;
                    case "button" -> 1;
                    default -> 6;
                };
                int sticks = switch (suffix) { case "fence" -> 2; case "fence_gate" -> 4; case "sign" -> 1; default -> 0; };
                return new Cut(suffix, id, plank, boards * times, sticks * times, times);
            }
            return null;
        }
    }

    private boolean bench() {
        return count("crafting_table") > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
    }

    private Skill boards(int desired) {
        int have = stock.stream().filter(s -> HouseEnvelope.family(s.id(), "_planks")).mapToInt(Stack::count).sum();
        if (desired <= have) return null;
        int logs = stock.stream().filter(s -> CraftPlan.logFamily(s.id()) != null).mapToInt(Stack::count).sum();
        int due = Math.ceilDiv(desired - have, 4);
        return logs > 0 ? tasks.craft("planks", Math.min(due, logs)) : tasks.nearbyWood(Math.min(16, due));
    }

    private Skill cut(Cut cut) {
        if (Craft.needsTable(cut.recipe()) && !bench()) return need("crafting_table", 1);
        int runs = Math.min(cut.times(), count(cut.input()) / (cut.boards() / cut.times()));
        if (cut.sticks() > 0) runs = Math.min(runs, count("stick") / (cut.sticks() / cut.times()));
        if (runs > 0) return Workshop.craft(tasks, p, p.getDirection(), cut.batch(runs));
        if (count("stick") < cut.sticks()) return need("stick", cut.sticks());
        return need(cut.input(), cut.boards());
    }

    private Skill need(String id, int wanted) {
        int due = wanted - count(id);
        if (due <= 0) return null;
        if (attempts < 6 && member != null) {
            var visit = tasks.furnishings.withdraw(member, p, tasks, new HashSet<BlockPos>(),
                    new StockRun.Need(0, 0, id, due));
            if (visit != null) return visit;
        }
        // String for wool and other mob drops: a short hunt after dark, only with a source already in sight.
        var hunt = MobDropOrder.forPlanner(p, tasks.claims(), id, due);
        if (hunt != null) return hunt;
        if (HouseEnvelope.log(id) && id.endsWith("_log") && id.equals(StudioTimber.log(StudioTimber.species(id))))
            return new Gather(tasks.claims(), Math.min(32, due), null, 96).ofWood(StudioTimber.species(id)).forCrew();
        if (HouseEnvelope.family(id,"_planks")) {
            String wood = StudioTimber.species(id);
            int cuts = Math.ceilDiv(due, wood.equals("bamboo") ? 2 : 4);
            var batch = new FrameKit.Batch("planks", id, cuts, Map.of());
            int available = batch.inputs(stock).stream().mapToInt(Stack::count).sum();
            if (available > 0) return tasks.craft(new FrameKit.Batch("planks", id, Math.min(available, cuts), Map.of()));
            return need(StudioTimber.log(wood), cuts);
        }
        var wood = Cut.price(id, due);
        if (wood != null) return cut(wood);
        var ingredient = FieldMaterials.input(id);
        if (ingredient != null && count(ingredient) > 0) return heat(id, Math.min(8, due));
        if (id.equals("cobblestone") || id.equals("cobbled_deepslate")) {
            int amount = Math.min(32, due);
            var quarry = new Quarry(tasks.claims(), amount, id.equals("cobbled_deepslate")).part();
            if (quarry.supplied(p, 1)) return quarry;
            return Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0 ? need("wooden_pickaxe", 1) : null;
        }
        if (id.equals("stone") || id.equals("glass") || id.equals("charcoal")) return heat(id, Math.min(8, due));
        if (id.equals("sand") || id.equals("red_sand")) return sand(id);
        if (GalleryRoof.tile(id)) {
            boolean stairs = id.endsWith("_stairs");
            String raw = id.substring(0, id.lastIndexOf('_'));
            return craft(id, Math.ceilDiv(due, stairs ? 4 : 6),
                    raw.equals("stone_brick") ? "stone_bricks" : raw, stairs ? 6 : 3);
        }
        return switch (id) {
            case "sandstone", "red_sandstone" -> craft(id, due, id.equals("sandstone") ? "sand" : "red_sand", 4);
            case "glass_pane" -> craft(id, Math.ceilDiv(due, 16), "glass", 6);
            case "stone_bricks" -> craft(id, Math.ceilDiv(due, 4), "stone", 4);
            case "stick" -> craft("sticks", Math.ceilDiv(due, 4), null, 2);
            case "crafting_table" -> craft(id, 1, null, 4);
            case "furnace" -> craft(id, 1, "cobblestone", 8);
            case "chest" -> craft(id, 1, null, 8);
            case "barrel" -> barrel();
            case "wooden_pickaxe" -> count("stick") < 2 ? need("stick", 2) : craft(id, 1, null, 3);
            case "ladder" -> craft(id, Math.ceilDiv(due, 3), "stick", 7);
            case "torch" -> count("stick") == 0 ? need("stick", 1)
                    : count("coal") + count("charcoal") == 0 ? need("charcoal", 1) : tasks.craft(id, 1);
            case "lantern" -> count("torch") == 0 ? need("torch", 1) : craft(id, 1, "iron_nugget", 8);
            case "iron_nugget" -> craft(id, 1, "iron_ingot", 1);
            case "white_wool" -> {
                if (count("string") >= 4) yield tasks.craft(id, Math.min(due, count("string") / 4));
                var string = need("string", 4 * due);
                yield string != null ? string : Hunt.forRoom(p, tasks.claims(), tasks.settlement, true);
            }
            default -> id.endsWith("_bed") && CraftPlan.recipes().contains(id)
                    ? bed(id) : null;
        };
    }

    private Skill craft(String recipe, int times, String input, int quantity) {
        if (Craft.needsTable(recipe) && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) {
            var shared = Workshop.shared(tasks.claims(), p, false);
            if (shared != null) return shared;
            if (Workshop.waiting(tasks.claims(), p, false)) return null;
        }
        if (Craft.needsTable(recipe) && !bench()) return need("crafting_table", 1);
        // A partial batch is useful. Don't hold up a build for its entire cut list.
        for (int batch = Math.min(8, times); batch >= 1; --batch)
            if (CraftPlan.prepare(recipe, batch, 3, stock).isPresent())
                return Workshop.craft(tasks, p, p.getDirection(), recipe, batch);
        int required = Math.min(8, times) * quantity;
        return input == null ? boards(required) : need(input, required);
    }

    private Skill barrel() {
        int slabs = stock.stream().filter(s -> HouseEnvelope.family(s.id(), "_slab")).mapToInt(Stack::count).sum();
        if (slabs >= 2) return craft("barrel", 1, null, 6);
        var planks = stock.stream().filter(s -> HouseEnvelope.family(s.id(), "_planks") && s.count() >= 3)
                .findFirst();
        if (planks.isPresent()) return need(StudioTimber.species(planks.get().id()) + "_slab", 2);
        if (CraftPlan.prepare("planks", 1, 2, stock).isPresent()) return tasks.craft("planks", 1);
        return tasks.nearbyWood(1);
    }

    private Skill bed(String id) {
        String wool = id.substring(0, id.length()-4) + "_wool";
        if (count(wool) < 3) return need(wool, 3);
        return craft(id, 1, null, 3);
    }

    private BlockPos furnace() {
        // A furnace that burns for a building site is no use to anybody else until the site has emptied it, nor is one
        // that somebody is busy with.
        java.util.function.Predicate<BlockPos> idle = pos -> !tasks.claims().loads.loaded(SiteKiln.cell(pos))
                && Workshop.free(tasks.claims(), p, pos, true);
        var oven = Workshop.visible(p, Blocks.FURNACE, idle);
        if (oven != null) return oven;
        // Reuse a partially visible furnace before gathering wood and stone for another.
        for (var pos : BlockPos.withinClippedManhattan(p.blockPosition(), 4, 0, 4)) {
            if (p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 4.3 * 4.3
                    || !p.isWithinBlockInteractionRange(pos, 0) || !Protection.permits(p, pos)) continue;
            if (UseBlock.seesFurnaceTop(p, pos) && p.level().getBlockState(pos).is(Blocks.FURNACE) && idle.test(pos))
                return pos.immutable();
        }
        return null;
    }

    private Skill heat(String output, int due) {
        var oven = furnace();
        if (oven == null) {
            var shared = Workshop.shared(tasks.claims(), p, true);
            if (shared != null) return shared;
            if (Workshop.waiting(tasks.claims(), p, true)) return null;
            if (count("furnace") < 1) return need("furnace", 1);
            return Workshop.furnace(tasks, p, p.getDirection(), null);
        }
        int logs = stock.stream().filter(s -> s.id().endsWith("_log") && HouseEnvelope.log(s.id()))
                .mapToInt(Stack::count).sum();
        String ingredient = FieldMaterials.input(output);
        int held = ingredient != null ? count(ingredient) : switch (output) {
            case "glass" -> count("sand") + count("red_sand");
            case "stone" -> count("cobblestone");
            default -> logs;
        };
        if (held == 0) return switch (output) {
            case "glass" -> need("sand", due);
            case "stone" -> need("cobblestone", due);
            default -> tasks.nearbyWood(due);
        };
        int batch = Math.min(held, due);
        if (count("coal") == 0 && (output.equals("charcoal") || count("charcoal") == 0)) {
            var prep = boards(Math.ceilDiv(batch * SmeltPlan.COOK_TICKS, 300));
            if (prep != null) return prep;
        }
        if (p.level().getBlockState(oven).getValue(BlockStateProperties.LIT)) return cooling(oven);
        return tasks.smelt(output, batch, oven);
    }

    private static Skill cooling(BlockPos oven) {
        return new Skill() {
            int ticks;
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                if (++ticks > 1620 || !Farm.ready(actor)
                        || !Sight.sees(actor, oven) && !UseBlock.seesFurnaceTop(actor, oven)
                        || !Protection.permits(actor, oven)) return Outcome.FAILED;
                var state = actor.level().getBlockState(oven);
                if (!state.is(Blocks.FURNACE)) return Outcome.FAILED;
                return state.getValue(BlockStateProperties.LIT) ? Outcome.RUNNING : Outcome.SUCCESS;
            }
            @Override public String detail() { return "waiting for the furnace to cool"; }
            @Override public void stop(EntityPlayerMPFake actor) {}
        };
    }

    private Skill sand(String id) {
        if (p.getInventory().getFreeSlot() < 0) return null;
        for (var side : Direction.Plane.HORIZONTAL) for (int step = 1; step <= 2; step++) {
            BlockPos at = p.blockPosition().relative(side, step);
            if (!Protection.permits(p, at) || tasks.claims().building(at)
                    || tasks.claims().inYard(at) || !Sight.sees(p, at)) continue;
            var state = p.level().getBlockState(at);
            if (!state.is(id.equals("sand") ? Blocks.SAND : Blocks.RED_SAND)) continue;
            return new Excavate(tasks.claims(), at, state, Vec3.atCenterOf(at));
        }
        return null;
    }
}
