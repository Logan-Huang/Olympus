package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import java.util.List;

/** One requested bed. Use the furnishing recipes, but keep the result in inventory. */
final class BedOrder extends JobSteps {
    private final Tasks tasks;
    private final int before;
    private int batches;
    private boolean crafting;

    BedOrder(Tasks tasks, EntityPlayerMPFake worker) {
        this.tasks = tasks;
        before = FurnitureStock.count(MenuActions.inventory(worker), Interior.Kind.BED);
    }

    static int score(List<Stack> stock) {
        if (FurnitureStock.next(Interior.Kind.BED, stock, count(stock, "crafting_table") > 0) != null) return 180;
        if (FurnitureStock.next(Interior.Kind.BED, stock, true) != null) return 130;
        return 25 * Math.min(3, bestWool(stock));
    }

    private static int count(List<Stack> stock, String id) {
        return stock.stream().filter(stack -> stack.id().equals(id)).mapToInt(Stack::count).sum();
    }

    private static int bestWool(List<Stack> stock) {
        return stock.stream().map(Stack::id).filter(id -> id.endsWith("_wool") && !id.contains(":"))
                .mapToInt(id -> count(stock, id)).max().orElse(0);
    }

    private static boolean bench(EntityPlayerMPFake p) {
        return p.getInventory().countItem(Items.CRAFTING_TABLE) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
    }

    static String shortage(List<Stack> stock, boolean bench) {
        int white = count(stock, "white_wool") + count(stock, "string") / 4;
        int best = Math.max(white, bestWool(stock));
        int planks = 0;
        for (Stack s : stock) {
            String wood = CraftPlan.logFamily(s.id());
            if (wood != null) planks += s.count() * (wood.equals("bamboo") ? 2 : 4);
            else if (HouseEnvelope.family(s.id(), "_planks")) planks += s.count();
        }
        var needs = new java.util.ArrayList<String>();
        if (best < 3) needs.add((3 - best) + (best == 0 ? " wool of one color" : " more matching wool"));
        if (planks < (bench ? 3 : 7)) needs.add((bench ? 3 : 7) - planks
                + " more planks" + (bench ? "" : " including wood for a table"));
        return needs.isEmpty() ? "" : "I need " + String.join(" and ", needs) + ".";
    }

    static String missing(EntityPlayerMPFake p) {
        return shortage(MenuActions.inventory(p), bench(p));
    }

    static String report(EntityPlayerMPFake p) {
        var stock = MenuActions.inventory(p);
        int beds = FurnitureStock.count(stock, Interior.Kind.BED);
        if (beds > 0) return "I have " + beds + (beds == 1 ? " bed" : " beds") + " in my inventory.";
        String missing = shortage(stock, bench(p));
        return missing.isEmpty() ? "I have the ingredients. Ask me to craft a bed to start." : "No bed yet. " + missing;
    }

    @Override String name() { return done() ? "crafted a bed and kept it in inventory" : "making a bed"; }
    @Override public int step() { return crafting ? 2 : batches > 0 ? 1 : 0; }

    @Override Skill next(EntityPlayerMPFake p) {
        var stock = MenuActions.inventory(p);
        if (crafting) return FurnitureStock.count(stock, Interior.Kind.BED) > before ? null : fail("no new bed in inventory");
        boolean table = bench(p);
        var batch = FurnitureStock.next(Interior.Kind.BED, stock, table);
        if (batch == null) {
            String missing = shortage(stock, table);
            return fail(missing.isEmpty() ? "no matching recipe for these items" : missing);
        }
        if (++batches > 6) return fail("could not prepare the bed materials");
        crafting = batch.recipe().equals("bed");
        return Workshop.craft(tasks, p, p.getDirection(), batch.recipe(), batch.times());
    }
}
