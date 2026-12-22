package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.stream.Collectors;

/**
 * The enchant job. Pick the most valuable plain sword, pickaxe, armor piece or bow the worker carries or
 * wears, take worn armor off with an ordinary click, then pay lapis and levels at a visible table for the
 * best offer it can afford. Worn armor goes back on afterwards.
 */
final class EnchantJob extends JobSteps {
    private final Tasks tasks;
    private final boolean armorOnly;
    private ItemStack piece;
    private int wornSlot = -1;
    private boolean unworn;
    private BlockPos table;
    private EnchantTable enchanting;
    private boolean rewear;
    private int stage;
    private int rounds;
    private int ticks;
    private String progress = "choosing something to enchant";

    EnchantJob(Tasks tasks) { this(tasks, false); }
    EnchantJob(Tasks tasks, boolean armorOnly) {
        this.tasks = tasks;
        this.armorOnly = armorOnly;
    }

    static int score(EntityPlayerMPFake p) {
        if (choose(p) == null) return 0;
        return Math.min(30, p.experienceLevel) + 4 * Math.min(3, Progression.count(p, Items.LAPIS_LAZULI))
                + (Stations.visible(p, Blocks.ENCHANTING_TABLE) != null ? 20 : 0);
    }

    @Override public int step() { return stage; }
    @Override String name() { return progress; }
    @Override public String skillName() { return "enchant"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 2400) {
            fail("enchanting timed out");
            return Outcome.FAILED;
        }
        return super.tick(p);
    }

    /** A single plain vanilla item with nothing on it but wear. Renamed or already enchanted gear is left alone. */
    static boolean plain(ItemStack stack) {
        if (stack.isEmpty() || stack.getCount() != 1 || !stack.isEnchantable() || stack.isEnchanted()) return false;
        var patch = stack.getComponentsPatch();
        if (!(patch.isEmpty() || patch.size() == 1 && stack.isDamaged())) return false;
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minecraft");
    }

    /** The chosen inventory slot (0-35 carried, 36-39 worn), or null when nothing qualifies. */
    static EnchantPlan.Piece choose(EntityPlayerMPFake p) {
        return choose(p, false);
    }

    static EnchantPlan.Piece choose(EntityPlayerMPFake p, boolean armorOnly) {
        var pieces = new ArrayList<EnchantPlan.Piece>();
        var inventory = p.getInventory();
        for (int i = armorOnly ? Inventory.INVENTORY_SIZE : 0; i < Inventory.INVENTORY_SIZE + 4; i++) {
            var stack = inventory.getItem(i);
            if (!plain(stack)) continue;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            if (!armorOnly || id.startsWith("diamond_"))
                pieces.add(new EnchantPlan.Piece(i, id, i >= Inventory.INVENTORY_SIZE));
        }
        return EnchantPlan.best(pieces);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (++rounds > 12) return fail("too many steps");
        if (!Farm.ready(p) || !p.onGround()) return fail("need safe footing and a free hand");
        if (enchanting != null) {
            if (rewear || wornSlot < 0) return null;
            rewear = true;
            stage = 3;
            progress = "putting the " + name(piece) + " back on";
            return new Swap(piece, false);
        }
        if (piece == null) {
            var choice = choose(p, armorOnly);
            if (choice == null) return fail("nothing plain to enchant. Carry or wear a sword, pickaxe, armor piece or bow without enchantments");
            int lapis = Progression.count(p, Items.LAPIS_LAZULI);
            if (lapis == 0) return fail("need lapis lazuli to enchant");
            if (p.experienceLevel < 1)
                return fail("need at least one experience level. Levels come from mining ore, smelting and fighting");
            table = Stations.visible(p, Blocks.ENCHANTING_TABLE);
            if (table == null) return fail("no enchanting table in sight. Ask me to set one up first");
            piece = p.getInventory().getItem(choice.slot()).copy();
            if (choice.worn()) wornSlot = choice.slot();
            Olympus.LOG.info("event=enchant stage=chosen agent={} item={} worn={} levels={} lapis={} table={}",
                    p.getScoreboardName(), choice.id(), choice.worn(), p.experienceLevel, lapis, table.toShortString());
        }
        stage = 1;
        if (wornSlot >= 0 && !unworn) {
            unworn = true;
            progress = "taking off the " + name(piece);
            return new Swap(piece, true);
        }
        stage = 2;
        progress = "enchanting the " + name(piece);
        enchanting = new EnchantTable(table, piece);
        return new AtBlock(tasks.claims(), table, enchanting);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof AtBlock) {
            progress = enchanting.detail();
            Stations.remember(p, Blocks.ENCHANTING_TABLE, table, p.blockPosition());
        } else if (child instanceof Swap swap && rewear) {
            progress = enchanting.detail() + (swap.moved() ? " and wore it again" : "");
        }
    }

    private static String name(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().replace('_', ' ');
    }

    /**
     * Move a worn armor piece into the pack or a carried one back into its armor slot, with one ordinary
     * shift click in the inventory screen. The piece is matched by item and components, wear included.
     */
    private static final class Swap implements Skill {
        private final ItemStack like;
        private final boolean off;
        private boolean moved;
        private String detail;

        Swap(ItemStack like, boolean off) {
            this.like = like.copy();
            this.off = off;
            detail = off ? "taking armor off" : "putting armor on";
        }

        boolean moved() { return moved; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (p.containerMenu != p.inventoryMenu || !MenuActions.canUseMenu(p)) return fail("inventory busy");
            var inventory = p.getInventory();
            if (off) {
                int worn = -1;
                for (int i = Inventory.INVENTORY_SIZE; i < Inventory.INVENTORY_SIZE + 4; i++)
                    if (ItemStack.matches(inventory.getItem(i), like)) worn = i;
                if (worn < 0) return fail("the armor piece is no longer worn");
                if (inventory.getFreeSlot() < 0) return fail("need a free pack slot to take armor off");
                var slot = Stations.menuSlot(p, worn);
                if (slot == null) return fail("armor slot not found");
                MenuActions.click(p, slot.index, 0, ContainerInput.QUICK_MOVE);
                int carried = 0;
                for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (ItemStack.matches(inventory.getItem(i), like)) carried++;
                if (!inventory.getItem(worn).isEmpty() || !p.inventoryMenu.getCarried().isEmpty() || carried != 1)
                    return fail("armor did not come off");
                moved = true;
                return Outcome.SUCCESS;
            }
            // Back on: the enchanted piece now differs from the plain one only by its enchantments.
            int carried = -1;
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                var stack = inventory.getItem(i);
                if (stack.is(like.getItem()) && stack.isEnchanted() && stack.getCount() == 1
                        && stack.getDamageValue() == like.getDamageValue()) carried = i;
            }
            var equipment = like.get(DataComponents.EQUIPPABLE);
            if (carried < 0 || equipment == null) {
                detail = "the enchanted piece stays in my pack";
                return Outcome.SUCCESS;
            }
            int wornIndex = Inventory.INVENTORY_SIZE + equipment.slot().getIndex();
            if (!inventory.getItem(wornIndex).isEmpty()) {
                detail = "something else is worn there now; the enchanted piece stays in my pack";
                return Outcome.SUCCESS;
            }
            var stack = inventory.getItem(carried).copy();
            var slot = Stations.menuSlot(p, carried);
            if (slot != null) MenuActions.click(p, slot.index, 0, ContainerInput.QUICK_MOVE);
            moved = ItemStack.matches(inventory.getItem(wornIndex), stack) && p.inventoryMenu.getCarried().isEmpty();
            detail = moved ? "wearing the enchanted piece" : "the enchanted piece stays in my pack";
            return Outcome.SUCCESS;
        }

        private Outcome fail(String reason) {
            detail = reason;
            return Outcome.FAILED;
        }

        @Override public String detail() { return detail; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }

    /** One enchantment through the table's menu: item and lapis in, one offer button, both back out. */
    static final class EnchantTable implements Skill {
        private final BlockPos table;
        private final ItemStack like;
        private EnchantmentMenu menu;
        private int phase;
        private int choice = -1;
        private int levels;
        private int lapis;
        private int waited;
        private ItemStack result;
        private Outcome outcome = Outcome.RUNNING;
        private String detail;

        EnchantTable(BlockPos table, ItemStack like) {
            this.table = table.immutable();
            this.like = like.copy();
            detail = "opening the enchanting table";
        }

        @Override public String detail() { return detail; }
        @Override public String skillName() { return "enchant"; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (outcome != Outcome.RUNNING) return outcome;
            if (menu == null) {
                if (!UseBlock.open(p, table, Blocks.ENCHANTING_TABLE) || !(p.containerMenu instanceof EnchantmentMenu opened))
                    return fail(p, "cannot open the enchanting table");
                menu = opened;
                if (menu.getSlot(0).hasItem() || menu.getSlot(1).hasItem()) return fail(p, "the table's slots are not empty");
                return Outcome.RUNNING;
            }
            if (p.containerMenu != menu || !MenuActions.canUseMenu(p) || !Stations.usable(p, table, Blocks.ENCHANTING_TABLE))
                return fail(p, "lost the enchanting table");
            switch (phase) {
                case 0 -> {
                    int carried = -1;
                    for (int i = 0; i < Inventory.INVENTORY_SIZE; i++)
                        if (ItemStack.matches(p.getInventory().getItem(i), like)) carried = i;
                    var source = carried < 0 ? null : Stations.menuSlot(p, carried);
                    if (source == null || !Stations.carry(p, source, menu.getSlot(0), 1)) return fail(p, "the item would not go on the table");
                    detail = "reading the table's offers";
                    phase = 1;
                }
                case 1 -> {
                    // The server fills the offers as soon as the item lands. Allow a tick in case it does not.
                    levels = p.experienceLevel;
                    lapis = Progression.count(p, Items.LAPIS_LAZULI);
                    choice = EnchantPlan.choose(menu.costs, menu.enchantClue, levels, lapis);
                    if (choice < 0) {
                        if (++waited < 3) return Outcome.RUNNING;
                        return fail(p, EnchantPlan.shortfall(menu.costs, menu.enchantClue, levels, lapis));
                    }
                    int slot = Stations.plain(p, "lapis_lazuli");
                    var source = slot < 0 ? null : Stations.menuSlot(p, slot);
                    if (source == null || source.getItem().getCount() < choice + 1
                            || !Stations.carry(p, source, menu.getSlot(1), choice + 1))
                        return fail(p, "lapis lazuli not accepted");
                    phase = 2;
                }
                case 2 -> {
                    int cost = menu.costs[choice];
                    p.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(menu.containerId, choice));
                    var item = menu.getSlot(0).getItem();
                    // Paid exactly: the offer's levels and lapis, nothing else.
                    if (!item.isEnchanted() || p.experienceLevel != levels - (choice + 1) || menu.getSlot(1).hasItem()
                            || Progression.count(p, Items.LAPIS_LAZULI) != lapis - (choice + 1))
                        return fail(p, "the enchantment did not take");
                    result = item.copy();
                    Olympus.LOG.info("event=enchant stage=done agent={} item={} offer={} cost={} levels={}->{} enchantments={}",
                            p.getScoreboardName(), BuiltInRegistries.ITEM.getKey(item.getItem()).getPath(), choice + 1, cost,
                            levels, p.experienceLevel, describe(item));
                    phase = 3;
                }
                case 3 -> {
                    if (!Stations.quick(p, menu.getSlot(0))) return fail(p, "no room to take the enchanted item back");
                    phase = 4;
                }
                default -> {
                    if (menu.getSlot(1).hasItem() && !Stations.quick(p, menu.getSlot(1))) return fail(p, "no room for the spare lapis");
                    p.closeContainer();
                    detail = "enchanted the " + BuiltInRegistries.ITEM.getKey(result.getItem()).getPath().replace('_', ' ')
                            + " with " + describe(result) + " for " + (choice + 1) + " levels and " + (choice + 1) + " lapis";
                    outcome = Outcome.SUCCESS;
                    return outcome;
                }
            }
            return Outcome.RUNNING;
        }

        static String describe(ItemStack item) {
            return item.getEnchantments().entrySet().stream()
                    .map(entry -> entry.getKey().unwrapKey().map(key -> key.identifier().getPath()).orElse("enchantment")
                            .replace('_', ' ') + " " + entry.getIntValue())
                    .collect(Collectors.joining(", "));
        }

        private Outcome fail(EntityPlayerMPFake p, String reason) {
            detail = reason;
            outcome = Outcome.FAILED;
            return outcome;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            if (outcome == Outcome.RUNNING) fail(p, "cancelled at the enchanting table");
            // Closing the table hands back whatever is still in its two slots, as for a player.
            if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
        }
    }
}
