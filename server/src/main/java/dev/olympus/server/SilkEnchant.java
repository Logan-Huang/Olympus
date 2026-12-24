package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;

/**
 * A tool with Silk Touch from an ordinary enchanting table. The worker puts an iron shovel in and reads the three offers the
 * menu shows. When none of them names Silk Touch it enchants a wooden shovel at the cheapest offer, which is what makes the
 * table deal again, as any player does. Bounded by {@link SilkPlan#LOOKS}, by levels and by lapis.
 */
final class SilkEnchant extends JobSteps {
    private static final String TOOL = "iron_shovel", JUNK = "wooden_shovel";
    private final Tasks tasks;
    private Table menu;
    private int stage;
    private String progress = "getting ready to enchant a shovel";

    SilkEnchant(Tasks tasks) { this.tasks = tasks; }

    /** Worth setting out for with this pack. The table has the last word. */
    static boolean ready(EntityPlayerMPFake p) {
        var held = SchematicSupply.held(p);
        int planks = held.entrySet().stream().filter(e -> e.getKey().endsWith("_planks")).mapToInt(java.util.Map.Entry::getValue).sum();
        return SilkTouch.slot(p) < 0 && p.experienceLevel >= SilkPlan.START && Progression.count(p, Items.LAPIS_LAZULI) >= 5
                && (held.containsKey(TOOL) || held.getOrDefault("iron_ingot", 0) >= 1) && planks >= 6 && p.getInventory().getFreeSlot() >= 0;
    }

    private static int free(EntityPlayerMPFake p) {
        int free = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
        return free;
    }

    @Override String name() { return progress; }
    @Override public String skillName() { return "enchant"; }
    @Override public int step() { return stage; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (SilkTouch.slot(p) >= 0) return null;
        if (menu != null) return fail(menu.detail());
        if (++stage > 6) return fail("could not get the shovels ready");
        var held = SchematicSupply.held(p);
        int spare = held.getOrDefault(JUNK, 0);
        if (spare < 4) {
            int planks = held.entrySet().stream().filter(e -> e.getKey().endsWith("_planks")).mapToInt(java.util.Map.Entry::getValue).sum();
            int sticks = held.getOrDefault("stick", 0), more = Math.min(SilkPlan.LOOKS, (planks * 2 + sticks - 2) / 4) - spare;
            // Shovels do not stack. Some room stays for the tool, the sticks and the bench.
            more = Math.min(more, free(p) - 4);
            if (more > 0 && sticks < 2 * more + 2) return tasks.craft("sticks", Math.ceilDiv(2 * more + 2 - sticks, 4));
            if (more > 0) return Workshop.craft(tasks, p, p.getDirection(), JUNK, more);
        }
        if (!held.containsKey(TOOL)) return held.getOrDefault("iron_ingot", 0) > 0 ? Workshop.craft(tasks, p, p.getDirection(), TOOL, 1) : fail("need an iron ingot for a shovel");
        var table = Stations.visible(p, Blocks.ENCHANTING_TABLE);
        if (table == null) return fail("no enchanting table in sight");
        progress = "looking for Silk Touch at the enchanting table";
        menu = new Table(table);
        return new AtBlock(tasks.claims(), table, menu);
    }

    /** One visit to the menu. */
    private static final class Table implements Skill {
        private enum Phase { OPEN, PUT, READ, PAY, TAKE, SWAP, SPEND, CLEAR, DONE }
        private final BlockPos table;
        private EnchantmentMenu menu;
        private Phase phase = Phase.OPEN;
        private int looks, waited, choice, levels;
        /** What was on offer at every look, for the log. */
        private final java.util.List<String> seen = new java.util.ArrayList<>();
        private String detail = "opening the enchanting table";

        Table(BlockPos table) { this.table = table.immutable(); }

        @Override public String detail() { return detail; }
        @Override public String skillName() { return "enchant"; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (phase == Phase.OPEN) {
                if (!UseBlock.open(p, table, Blocks.ENCHANTING_TABLE) || !(p.containerMenu instanceof EnchantmentMenu opened)) return fail("cannot open the enchanting table");
                menu = opened;
                if (menu.getSlot(0).hasItem() || menu.getSlot(1).hasItem()) return fail("the table's slots are not empty");
                phase = Phase.PUT;
                return Outcome.RUNNING;
            }
            if (p.containerMenu != menu || !MenuActions.canUseMenu(p) || !Stations.usable(p, table, Blocks.ENCHANTING_TABLE)) return fail("lost the enchanting table");
            int lapis = Progression.count(p, Items.LAPIS_LAZULI);
            switch (phase) {
                case PUT -> {
                    if (!put(p, TOOL, 0, 1)) return fail("the shovel would not go on the table");
                    waited = 0;
                    phase = Phase.READ;
                }
                case READ -> {
                    if (menu.costs[2] == 0 && ++waited < 4) return Outcome.RUNNING;
                    var named = named(p);
                    seen.add(offers(p));
                    var move = SilkPlan.next(menu.costs, named, p.experienceLevel, lapis, looks, SchematicSupply.held(p).getOrDefault(JUNK, 0));
                    detail = switch (move) {
                        case TAKE -> "Silk Touch is on offer";
                        case AGAIN -> "no Silk Touch among the offers";
                        case WEAK -> "the enchanting table needs more bookshelves around it for Silk Touch";
                        case STOP -> "no Silk Touch after " + (looks + 1) + " looks at the offers";
                    };
                    choice = move == SilkPlan.Move.TAKE ? SilkPlan.offer(menu.costs, named, p.experienceLevel, lapis) : 0;
                    phase = switch (move) { case TAKE -> Phase.PAY; case AGAIN -> Phase.SWAP; default -> Phase.CLEAR; };
                }
                case PAY -> {
                    if (!put(p, "lapis_lazuli", 1, choice + 1)) return fail("lapis lazuli not accepted");
                    if (!press(p)) return fail("the enchantment did not take");
                    phase = Phase.TAKE;
                }
                case TAKE -> {
                    if (!Stations.quick(p, menu.getSlot(0))) return fail("no room to take the shovel back");
                    p.closeContainer();
                    phase = Phase.DONE;
                    boolean silk = SilkTouch.slot(p) >= 0;
                    detail = silk ? "a shovel with Silk Touch after " + (looks + 1) + " looks" : "the table gave something else";
                    Olympus.LOG.info("event=silk_touch agent={} got={} looks={} levels={} lapis={} offers={}", p.getScoreboardName(), silk, looks + 1, p.experienceLevel, lapis, seen);
                    return silk ? Outcome.SUCCESS : Outcome.FAILED;
                }
                case SWAP -> {
                    if (!Stations.quick(p, menu.getSlot(0)) || !put(p, JUNK, 0, 1)) return fail("the wooden shovel would not go on the table");
                    choice = 0;
                    waited = 0;
                    phase = Phase.SPEND;
                }
                case SPEND -> {
                    if (menu.costs[0] == 0 && ++waited < 4) return Outcome.RUNNING;
                    if (menu.costs[0] <= 0 || menu.costs[0] > p.experienceLevel) return fail("nothing affordable for the wooden shovel");
                    if (!put(p, "lapis_lazuli", 1, 1) || !press(p) || !Stations.quick(p, menu.getSlot(0))) return fail("the table did not take the wooden shovel");
                    looks++;
                    phase = Phase.PUT;
                }
                case CLEAR -> {
                    for (int slot = 0; slot < 2; slot++) if (menu.getSlot(slot).hasItem() && !Stations.quick(p, menu.getSlot(slot))) return fail("no room for what is on the table");
                    p.closeContainer();
                    phase = Phase.DONE;
                    Olympus.LOG.info("event=silk_touch agent={} got=false looks={} levels={} lapis={} detail=\"{}\" offers={}", p.getScoreboardName(), looks + 1, p.experienceLevel, lapis, detail, seen);
                    return Outcome.FAILED;
                }
                default -> { return Outcome.FAILED; }
            }
            return Outcome.RUNNING;
        }

        /** The enchantment that the menu names for each offer, as the tooltip shows it to a player. */
        private boolean[] named(EntityPlayerMPFake p) {
            var ids = p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).asHolderIdMap();
            var named = new boolean[menu.costs.length];
            for (int i = 0; i < named.length; i++) {
                var clue = menu.enchantClue[i] < 0 ? null : ids.byId(menu.enchantClue[i]);
                named[i] = clue != null && clue.is(Enchantments.SILK_TOUCH);
            }
            return named;
        }

        private String offers(EntityPlayerMPFake p) {
            var ids = p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).asHolderIdMap();
            var text = new StringBuilder();
            for (int i = 0; i < menu.costs.length; i++) {
                var clue = menu.enchantClue[i] < 0 ? null : ids.byId(menu.enchantClue[i]);
                text.append(i == 0 ? "" : " ").append(menu.costs[i]).append(':')
                        .append(clue == null ? "-" : clue.unwrapKey().map(key -> key.identifier().getPath()).orElse("?"));
            }
            return text.toString();
        }

        private boolean put(EntityPlayerMPFake p, String id, int slot, int count) {
            int from = Stations.plain(p, id);
            Slot source = from < 0 ? null : Stations.menuSlot(p, from);
            return source != null && Stations.carry(p, source, menu.getSlot(slot), count);
        }

        /** Exactly the price of the offer, and nothing else. */
        private boolean press(EntityPlayerMPFake p) {
            levels = p.experienceLevel;
            p.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(menu.containerId, choice));
            return menu.getSlot(0).getItem().isEnchanted() && p.experienceLevel == levels - (choice + 1) && !menu.getSlot(1).hasItem();
        }

        private Outcome fail(String reason) {
            detail = reason;
            return Outcome.FAILED;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            // Closing the table hands back whatever is still in its two slots, as for a player.
            if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
        }
    }
}
