package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SmeltPlan.Product;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Glass and stone for one building site. A worker fills a furnace, goes back to the wall, and whoever needs the pieces
 * later takes them out. Sixteen pieces burn for 3,200 ticks, which is why nobody waits for them.
 */
final class SiteKiln {
    private SiteKiln() {}

    /** Installations and searches in one job after which a worker leaves it to the furnaces that are there. */
    private static final int ATTEMPTS = 8;
    private static final int ATTENDED = 8;
    /** Longer than a full load burns. */
    private static final int PATIENCE = 4000;

    /**
     * What to do next: an action, or a raw item to gather the usual way, or neither when every furnace is busy and the
     * wall has other work. {@code due} is how many of the item this step stands for, so that the rest of the crew can
     * go on with what is still open.
     */
    record Step(Skill skill, String gather, int count, int due) {
        static final Step LATER = new Step(null, null, 0, 0);
        static Step of(Skill skill, int due) { return skill == null ? LATER : new Step(skill, null, 0, due); }
    }

    static BlockPos pos(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }
    static Cell cell(BlockPos p) { return new Cell(p.getX(), p.getY(), p.getZ()); }

    static boolean handles(String item) { return SmeltPlan.product(item) != null; }

    /** How many of this item lie in the furnaces of the site and are not ready to be collected. */
    static int smelting(Claims claims, BlockPos site, String item, int now) {
        var product = SmeltPlan.product(item);
        return product == null ? 0 : product.items(claims.loads.smelting(cell(site), product.id(), now));
    }

    /**
     * The next step toward an item, or null when this material does not come out of a furnace or the worker already
     * holds enough of the smelted pieces to craft it. {@code outstanding}, {@code held} and {@code smelting} are the
     * crew's own counts of the item, and {@code crew} tells how much of a raw material teammates carry or are bringing.
     * {@code needed} names what the plan still needs, so that it is not burnt. {@code kilns} is how many furnaces the
     * site is worth.
     */
    static Step step(Tasks tasks, Agent agent, EntityPlayerMPFake p, BlockPos site, String item, int outstanding, int held,
                     int smelting, int attempts, ToIntFunction<String> crew, Predicate<String> needed, int kilns) {
        var product = SmeltPlan.product(item);
        if (product == null || p.level().dimension() != Level.OVERWORLD || !Farm.ready(p)) return null;
        var pack = SchematicSupply.held(p);
        int own = item.equals(product.id()) ? 0 : pack.getOrDefault(product.id(), 0);
        // Enough for one turn of the recipe. Stairs take six stones, bricks four.
        if (own >= product.in()) return null;
        int now = p.level().getServer().getTickCount();
        var loads = tasks.claims().loads;
        var home = cell(site);
        var here = cell(p.blockPosition());
        // The crew shares what it has before it burns more.
        if (attempts < 6 && agent != null) {
            int due = Math.min(64, outstanding - held - smelting);
            var visit = withdraw(tasks, agent, p, item, due);
            if (visit != null) return Step.of(visit, due);
        }
        learn(tasks, p, site, now);
        var ripe = loads.ripe(home, product.id(), here, now);
        if (ripe != null) return room(p, product.id(), ripe.ready(now))
                ? Step.of(new KilnVisit(tasks, ripe, KilnMenu.empty(loads, ripe)), product.items(ripe.total())) : Step.LATER;

        int open = product.pieces(outstanding - held - smelting) - own;
        int batch = Math.min(open, SmeltPlan.batch(product, outstanding, held, smelting, kilns));
        if (batch < 1) return Step.LATER;
        String raw = product.raw().stream().max(java.util.Comparator.comparingInt(id -> pack.getOrDefault(id, 0))).orElseThrow();
        int have = pack.getOrDefault(raw, 0);
        var kiln = loads.free(home, here, now);
        if (kiln != null) loads.installed(p.getUUID());
        // Nobody goes to the woods for a bench to smelt the last handful while a furnace of the site is about to be empty.
        boolean wait = kiln == null && batch < SmeltPlan.LEAST && loads.soon(home, p.getUUID(), now) && !bench(tasks, p, pack);
        boolean install = kiln == null && !wait && attempts < ATTEMPTS && loads.install(home, p.getUUID(), kilns, now);
        // A furnace costs eight stones more.
        int extra = install && product.raw().contains("cobblestone") && !pack.containsKey("furnace") ? 8 : 0;
        // A trip for sand can take a day. Nobody leaves for what the crew has in its packs or is bringing already, unless
        // those who have it do nothing with it. The trip stands for the raw pieces and not for the item, so that everybody
        // who does have some goes on.
        if (have < batch && (have < product.unit() || have < SmeltPlan.LEAST && attempts < 3)) {
            int others = loads.idle(home, now) > PATIENCE ? 0 : product.raw().stream().mapToInt(crew).sum();
            int missing = open + extra - have - others;
            if (missing > 0) {
                int count = Math.min(64, have + Math.max(missing, SmeltPlan.LEAST));
                // What goes in may come out of a furnace itself, as the bricks do that are to be cracked.
                var before = SmeltPlan.product(raw) == null ? null
                        : step(tasks, agent, p, site, raw, count, have, smelting(tasks.claims(), site, raw, now), attempts, crew, needed, kilns);
                if (before != null) return before;
                // Whoever looks for clay takes a hill of terracotta as well.
                boolean bank = raw.equals("clay") && have == 0 && pack.getOrDefault("clay_ball", 0) < 4;
                return new Step(null, bank ? "terracotta" : raw, count, 0);
            }
            if (have < product.unit()) return Step.LATER;
        }
        batch = Math.min(batch, have < batch ? have / product.unit() * product.unit() : batch);

        if (kiln == null) {
            // Any finished load makes room, also one that this worker does not need.
            var other = loads.ripe(home, null, here, now);
            if (other != null && room(p, other.product() == null ? product.id() : other.product(), Math.max(1, other.ready(now))))
                return Step.of(new KilnVisit(tasks, other, KilnMenu.empty(loads, other)), product.items(batch));
            if (install) return pack.containsKey("furnace") ? Step.of(Workshop.furnace(tasks, p, p.getDirection(), null), product.items(batch))
                    : new Step(null, "furnace", furnaces(have, batch, kilns - loads.count(home, now), product.raw().contains("cobblestone")), product.items(batch));
            return loads.count(home, now) > 0 ? Step.LATER : attended(tasks, p, product, batch);
        }
        var fuel = SmeltPlan.fuel(batch, fuels(p), needed).orElse(null);
        // Wood for everything in the pack in one go, and not for one furnace after the other.
        if (fuel == null) return Step.of(gatherFuel(tasks, agent, p, Math.clamp(have, batch, 64), attempts), product.items(batch));
        return Step.of(new KilnVisit(tasks, kiln, KilnMenu.fill(loads, kiln, product.id(), raw, batch, fuel)), product.items(batch));
    }

    /** A furnace or a bench is in the pack or close by, or wood for one. */
    private static boolean bench(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> pack) {
        return pack.containsKey("furnace") || pack.containsKey("crafting_table")
                || pack.entrySet().stream().anyMatch(e -> CraftPlan.logFamily(e.getKey()) != null || e.getKey().endsWith("_planks") && e.getValue() >= 4)
                || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null || Workshop.shared(tasks.claims(), p, false) != null;
    }

    /** Furnaces for one visit to the bench: as many as this pack can fill and the site still wants, four at most. Rock pays for both. */
    static int furnaces(int have, int batch, int wanted, boolean rock) {
        return Math.clamp(Math.min(wanted, have / ((rock ? 8 : 0) + Math.max(1, batch))), 1, 4);
    }

    /** Something in the pack burns, or makes boards that do. */
    static boolean fuelled(Map<String, Integer> held) {
        return held.entrySet().stream().anyMatch(e -> e.getValue() > 0 && (e.getKey().equals("coal") || e.getKey().equals("charcoal")
                || CraftPlan.logFamily(e.getKey()) != null || e.getKey().endsWith("_planks") && e.getValue() >= 6));
    }

    /** Fuel or furnaces in a pack beyond what its own rock and sand take. */
    static int spare(Map<String, Integer> held, String item) {
        int raw = held.entrySet().stream().filter(e -> SmeltPlan.smelted(e.getKey()) != null).mapToInt(Map.Entry::getValue).sum();
        int own = switch (item) {
            case "coal" -> Math.ceilDiv(raw, SmeltPlan.LEAST);
            // Stones are in every pack and mostly for the wall. Only sand and the like keep the furnace here.
            case "furnace" -> raw > held.getOrDefault("cobblestone", 0) ? 1 : 0;
            default -> item.endsWith("_planks") ? SmeltPlan.boards(raw) : Math.ceilDiv(SmeltPlan.boards(raw), 4);
        };
        return Math.max(0, held.getOrDefault(item, 0) - own);
    }

    /** Take up a furnace of the crew that this worker sees and the crew does not know of, as after a restart. */
    private static void learn(Tasks tasks, EntityPlayerMPFake p, BlockPos site, int now) {
        var claims = tasks.claims();
        var at = Workshop.visible(p, Blocks.FURNACE, pos -> !claims.loads.known(cell(pos)) && FieldKilns.crews(p.level(), pos));
        if (at == null) return;
        claims.loads.learn(cell(at), cell(site), cell(p.blockPosition()), FieldKilns.left(p.level(), at), now);
        // Taken up means taken down again, like one that was set up in this session.
        claims.kilns.adopted(p, at);
    }

    /** No place for a furnace of the crew. One that somebody else built is used only while the worker stands beside it. */
    private static Step attended(Tasks tasks, EntityPlayerMPFake p, Product product, int batch) {
        var at = Workshop.visible(p, Blocks.FURNACE, pos -> !FieldKilns.crews(p.level(), pos)
                && !p.level().getBlockState(pos).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT));
        return at == null ? Step.LATER : Step.of(tasks.smelt(product.id(), Math.min(ATTENDED, batch), at), product.items(batch));
    }

    private static Skill gatherFuel(Tasks tasks, Agent agent, EntityPlayerMPFake p, int pieces, int attempts) {
        if (attempts < 6 && agent != null) {
            var coal = withdraw(tasks, agent, p, "coal", Math.ceilDiv(pieces, SmeltPlan.LEAST));
            if (coal != null) return coal;
        }
        int logs = MenuActions.inventory(p).stream().filter(s -> CraftPlan.logFamily(s.id()) != null).mapToInt(CraftPlan.Stack::count).sum();
        int cuts = Math.ceilDiv(SmeltPlan.boards(pieces), 4);
        return logs > 0 ? tasks.craft("planks", Math.min(cuts, logs)) : SiteWood.fetch(tasks, p, cuts);
    }

    private static Skill withdraw(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int count) {
        return count < 1 ? null : tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, item, count));
    }

    private static boolean room(EntityPlayerMPFake p, String item, int count) {
        return MenuActions.hasRoom(p, new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item)), Math.clamp(count, 1, 64)));
    }

    private static Map<String, Integer> fuels(EntityPlayerMPFake p) {
        var fuels = new HashMap<String, Integer>();
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            var plain = MenuActions.read(stack);
            if (stack.isEmpty() || plain.id().startsWith("reserved:")) continue;
            if (List.of("coal", "charcoal").contains(plain.id()) || stack.is(ItemTags.PLANKS) && stack.has(DataComponents.COOKING_FUEL))
                fuels.merge(plain.id(), plain.count(), Integer::sum);
        }
        return fuels;
    }
}
