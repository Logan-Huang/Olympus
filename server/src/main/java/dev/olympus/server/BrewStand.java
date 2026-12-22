package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Brew one batch at a real stand through its menu. Load water bottles, add fuel only when the bar is short,
 * then put in one ingredient per stage and wait for the stand to turn every bottle into the expected potion.
 */
final class BrewStand implements Skill {
    private static final int BOTTLE_SLOTS = 3;
    private static final int INGREDIENT = 3;
    private static final int FUEL = 4;
    private final BlockPos stand;
    private final AlchemyPlan.Brew brew;
    private final int bottles;
    private BrewingStandMenu menu;
    private final List<Integer> loaded = new ArrayList<>();
    private int phase;
    private int stage;
    private int waiting;
    private boolean fueled;
    private boolean ingredientIn;
    private int brewed;
    private Outcome outcome = Outcome.RUNNING;
    private String detail;

    BrewStand(BlockPos stand, AlchemyPlan.Brew brew, int bottles) {
        if (bottles < 1 || bottles > BOTTLE_SLOTS) throw new IllegalArgumentException("Brew one to three bottles");
        this.stand = stand.immutable();
        this.brew = brew;
        this.bottles = bottles;
        detail = "opening the brewing stand";
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "brew"; }

    /** Potions this stand produced and the worker took back, once the batch is finished. */
    int brewed() { return brewed; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (menu == null) return open(p);
        if (p.containerMenu != menu || !MenuActions.canUseMenu(p) || !Stations.usable(p, stand, Blocks.BREWING_STAND))
            return fail(p, "lost the brewing stand");
        return switch (phase) {
            case 0 -> load(p);
            case 1 -> fuel(p);
            case 2 -> brew(p);
            default -> collect(p);
        };
    }

    private Outcome open(EntityPlayerMPFake p) {
        if (!UseBlock.open(p, stand, Blocks.BREWING_STAND) || !(p.containerMenu instanceof BrewingStandMenu opened))
            return fail(p, "cannot open the brewing stand");
        menu = opened;
        for (int i = 0; i <= INGREDIENT; i++)
            if (menu.getSlot(i).hasItem()) return fail(p, "the brewing stand is in use");
        if (menu.getBrewingTicks() > 0) return fail(p, "the brewing stand is busy");
        detail = "loading water bottles";
        return Outcome.RUNNING;
    }

    /** One water bottle per tick into the bottle slots. */
    private Outcome load(EntityPlayerMPFake p) {
        if (loaded.size() == bottles) {
            phase = 1;
            return Outcome.RUNNING;
        }
        int slot = Potions.slot(p, "water");
        var source = slot < 0 ? null : Stations.menuSlot(p, slot);
        int target = loaded.size();
        if (source == null || !Stations.carry(p, source, menu.getSlot(target), 1)
                || !"water".equals(Potions.kind(menu.getSlot(target).getItem()))) return fail(p, "water bottle not accepted");
        loaded.add(target);
        detail = "loaded " + loaded.size() + "/" + bottles + " water bottles";
        return Outcome.RUNNING;
    }

    /** The stand burns a use at the start of every stage. Add powder only when the bar cannot cover the batch. */
    private Outcome fuel(EntityPlayerMPFake p) {
        int stages = brew.ingredients().size();
        var fuelSlot = menu.getSlot(FUEL);
        if (!fueled && menu.getFuel() < stages && !fuelSlot.hasItem()) {
            int reserved = (int) brew.ingredients().stream().filter("blaze_powder"::equals).count();
            int powder = Stations.plain(p, "blaze_powder");
            if (powder < 0 || Progression.count(p, net.minecraft.world.item.Items.BLAZE_POWDER) <= reserved)
                return fail(p, "the brewing stand has fuel for " + menu.getFuel() + " of " + stages
                        + " stages; need one more blaze powder");
            var source = Stations.menuSlot(p, powder);
            if (source == null || !Stations.carry(p, source, fuelSlot, 1)) return fail(p, "blaze powder not accepted as fuel");
            fueled = true;
            Olympus.LOG.info("event=brew stage=fuel agent={} stand={} bar={}", p.getScoreboardName(), stand.toShortString(),
                    menu.getFuel());
        }
        phase = 2;
        return Outcome.RUNNING;
    }

    private Outcome brew(EntityPlayerMPFake p) {
        var ingredients = brew.ingredients();
        var results = brew.results();
        var ingredientSlot = menu.getSlot(INGREDIENT);
        if (!ingredientIn) {
            String item = ingredients.get(stage);
            int slot = Stations.plain(p, item);
            var source = slot < 0 ? null : Stations.menuSlot(p, slot);
            if (source == null) return fail(p, "no " + item.replace('_', ' ') + " left for stage " + (stage + 1));
            if (!Stations.carry(p, source, ingredientSlot, 1)) return fail(p, item.replace('_', ' ') + " not accepted");
            ingredientIn = true;
            waiting = 0;
            detail = "brewing " + results.get(stage).replace('_', ' ') + ", stage " + (stage + 1) + "/" + ingredients.size();
            Olympus.LOG.info("event=brew stage=ingredient agent={} item={} step={}/{} fuel={}", p.getScoreboardName(), item,
                    stage + 1, ingredients.size(), menu.getFuel());
            return Outcome.RUNNING;
        }
        // Nothing but the stand may change the bottles while a stage runs.
        for (int i : loaded) {
            String kind = Potions.kind(menu.getSlot(i).getItem());
            String before = stage == 0 ? "water" : results.get(stage - 1);
            if (kind == null || !kind.equals(before) && !kind.equals(results.get(stage)))
                return fail(p, "a bottle changed unexpectedly");
        }
        if (++waiting > 1200) return fail(p, "the stand never finished stage " + (stage + 1));
        if (ingredientSlot.hasItem() || menu.getBrewingTicks() > 0) {
            if (waiting > 40 && menu.getBrewingTicks() == 0) return fail(p, "the stand did not start; check its fuel");
            return Outcome.RUNNING;
        }
        for (int i : loaded) if (!results.get(stage).equals(Potions.kind(menu.getSlot(i).getItem())))
            return fail(p, "stage " + (stage + 1) + " did not make " + results.get(stage).replace('_', ' '));
        Olympus.LOG.info("event=brew stage=done agent={} potion={} step={}/{} ticks={}", p.getScoreboardName(),
                results.get(stage), stage + 1, ingredients.size(), waiting);
        ingredientIn = false;
        if (++stage == ingredients.size()) {
            phase = 3;
            detail = "collecting " + brew.title();
        }
        return Outcome.RUNNING;
    }

    /** One shift-click per tick back into the pack. */
    private Outcome collect(EntityPlayerMPFake p) {
        for (int i : loaded) {
            Slot slot = menu.getSlot(i);
            if (!slot.hasItem()) continue;
            if (!Stations.quick(p, slot)) return fail(p, "no room to take the potions back");
            brewed++;
            return Outcome.RUNNING;
        }
        p.closeContainer();
        detail = "brewed " + brewed + " " + brew.title() + (brewed == 1 ? " potion" : " potions");
        Olympus.LOG.info("event=brew stage=collected agent={} potion={} count={} stand={}", p.getScoreboardName(),
                brew.id(), brewed, stand.toShortString());
        outcome = Outcome.SUCCESS;
        return outcome;
    }

    private Outcome fail(EntityPlayerMPFake p, String reason) {
        detail = reason;
        outcome = Outcome.FAILED;
        return outcome;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (outcome == Outcome.RUNNING) fail(p, "cancelled while brewing");
        if (menu == null || p.containerMenu != menu || p.isRemoved()) return;
        try {
            // A stand keeps its contents when closed. Take back what this batch put in while it is still in reach.
            if (MenuActions.canUseMenu(p) && Stations.usable(p, stand, Blocks.BREWING_STAND)) {
                if (ingredientIn && menu.getSlot(INGREDIENT).hasItem()) Stations.quick(p, menu.getSlot(INGREDIENT));
                for (int i : loaded) if (menu.getSlot(i).hasItem()) Stations.quick(p, menu.getSlot(i));
            }
        } finally {
            if (p.containerMenu == menu) p.closeContainer();
        }
    }
}
