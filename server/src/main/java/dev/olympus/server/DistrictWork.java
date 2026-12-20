package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;

/** Prepare supplies with ordinary recipes before walking to the specific work lane. */
final class DistrictWork extends JobSteps {
    private final Tasks tasks;
    private final Agent agent;
    private final DistrictLayout.Row row;
    private final Groundworks work;
    private int attempts;
    private boolean sent, approached;

    DistrictWork(Tasks tasks, Agent agent, DistrictLayout.Row row, Groundworks work) {
        this.tasks = tasks;
        this.agent = agent;
        this.row = row;
        this.work = work;
    }

    @Override String name() { return "building the " + row.kind(); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (sent) return null;
        var missing = work.missing(p);
        if (missing != null) {
            if (++attempts > 18) return fail("still need " + missing);
            var inv = p.getInventory();
            int boards = 0, logs = 0;
            for (var stack : inv.getNonEquipmentItems()) {
                if (stack.is(ItemTags.PLANKS)) boards += stack.getCount();
                if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
            }
            var split = missing.split(" ");
            int count = split.length == 1 ? 1 : Integer.parseInt(split[0]);
            String item = split[split.length-1];
            if (item.equals("wheat_seeds")) return new KitchenGarden().gatherSeeds(tasks.claims());
            if (item.equals("log")) return tasks.forage(agent,p,count,attempts-1);
            if (item.equals("planks")) return tasks.assistedCraft(p,"planks",Math.ceilDiv(count,4));
            if (item.equals("cobblestone") && inv.getNonEquipmentItems().stream().anyMatch(s -> s.is(ItemTags.PICKAXES) && FieldTools.usable(s)))
                return tasks.quarry(Math.min(8,count));
            String recipe = switch (item) {
                case "shovel", "hoe" -> "wooden_" + item;
                case "cobblestone" -> "wooden_pickaxe";
                case "stairs", "torch" -> item;
                default -> null;
            };
            if (recipe == null) return fail("need " + missing);
            if (recipe.equals("torch") && inv.countItem(Items.COAL) + inv.countItem(Items.CHARCOAL) == 0)
                return fail("need coal for lights");
            boolean sticks = !recipe.equals("stairs") && inv.countItem(Items.STICK) < 2;
            int cost = switch (recipe) {
                case "stairs" -> 6;
                case "wooden_pickaxe" -> 3;
                case "wooden_hoe" -> 2;
                case "wooden_shovel" -> 1;
                default -> 0;
            };
            if (sticks) cost += 2;
            if (Craft.needsTable(recipe) && inv.countItem(Items.CRAFTING_TABLE) == 0) cost += 4;
            if (cost > boards) {
                int batches = Math.ceilDiv(cost-boards,4);
                return logs < batches ? tasks.forage(agent,p,batches-logs,attempts-1) : tasks.craft("planks",batches);
            }
            if (sticks) return tasks.craft("sticks",1);
            return Workshop.craft(tasks,p,row.direction(),recipe,1);
        }
        if (!approached) {
            approached = true;
            return new Walk(row.access(),0.23).surfaceTrip(p.blockPosition());
        }
        sent = true;
        return work;
    }
}
