package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static dev.olympus.server.Progression.count;

/** One nearby errand per visit. A sighting only guides travel. The real table
 * menu and the worker's own inventory pay for every enchantment. */
final class EnchantSupply {
    record Order(String title, Skill action) {}
    private Stations.Spot shared;
    private boolean installing;
    private int silkRetry;
    private final Map<Agent, Integer> retry = new HashMap<>();

    Order plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, boolean suit) {
        int now = p.level().getServer().getTickCount();
        var silk = silk(agent, p, tasks, now);
        if (silk != null) return silk;
        if (p.level() != p.level().getServer().overworld() || now < retry.getOrDefault(agent, 0)
                || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 12 || p.experienceLevel < 3
                || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(3).count() < 3
                || EnchantJob.choose(p, true) == null) return null;
        var table = Stations.visible(p, Blocks.ENCHANTING_TABLE);
        if (table != null && Stations.usable(p, table, Blocks.ENCHANTING_TABLE))
            shared = new Stations.Spot(p.level().dimension().identifier().toString(), table, p.blockPosition().immutable());
        if (table != null && count(p, Items.LAPIS_LAZULI) > 0) {
            retry.put(agent, now + 600);
            return new Order("Enchant worn diamond armor", new EnchantJob(tasks, true));
        }
        // Finish the suit and the miner's pick before sending anyone for ingredients.
        if (!suit || Civilization.miner(agent) && !FieldKit.diamondPick(p)) return null;
        if (table != null || shared != null) {
            if (table == null && (shared.stance().distSqr(p.blockPosition()) > 32 * 32
                    || Math.abs(shared.stance().getY() - p.getBlockY()) > 6)) return null;
            if (count(p, Items.LAPIS_LAZULI) == 0) {
                if (count(p, Items.LAPIS_BLOCK) > 0)
                    return new Order("Unpack lapis", tasks.craft("unpack_lapis", 1));
                var visit = supplies(agent, p, tasks, Map.of("lapis_lazuli", 3, "lapis_block", 1));
                if (visit != null) return visit;
                return lapis(p, tasks);
            }
            retry.put(agent, now + 600);
            return new Order("Visit the shared enchanting table", new Visit(tasks, shared));
        }
        if (installing || tasks.claims().building(p.blockPosition())) return null;
        // A field opportunity only after the suit, mining reserve and two table gems.
        // At home use the same communal supplies as before.
        if (count(p, Items.ENCHANTING_TABLE) == 0 && count(p, Items.DIAMOND) >= 2
                && count(p, Items.OBSIDIAN) + credit(p, tasks, "obsidian") < 4
                && credit(p, tasks, "enchanting_table") == 0) {
            var casting = ObsidianCast.plan(p, tasks);
            if (casting != null) return casting;
        }
        if (!nearHome(p, tasks)) return null;
        if (count(p, Items.ENCHANTING_TABLE) == 0) {
            var ready = supplies(agent, p, tasks, Map.of("enchanting_table", 1));
            if (ready != null) return ready;
            if (count(p, Items.DIAMOND) < 2 || count(p, Items.CRAFTING_TABLE) == 0
                    && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) return null;
            // An exposed top face doesn't tell us what is under it or who built it.
            // Only use carried obsidian or credits from witnessed communal deposits.
            int missing = 4 - count(p, Items.OBSIDIAN);
            if (missing > 0) return credit(p, tasks, "obsidian") >= missing
                    ? supplies(agent, p, tasks, Map.of("obsidian", missing)) : null;
            if (count(p, Items.BOOK) == 0) {
                var book = supplies(agent, p, tasks, Map.of("book", 1));
                if (book != null) return book;
                if (count(p, Items.LEATHER) == 0) {
                    var leather = supplies(agent, p, tasks, Map.of("leather", 1));
                    if (leather != null) return leather;
                    var hunt = Hunt.forRoom(p, tasks.claims(), tasks.settlement, false);
                    if (hunt == null) return null;
                    retry.put(agent, now + 600);
                    return new Order("Gather leather for a book", hunt);
                }
                int paper = 3 - count(p, Items.PAPER), cane = 3 - count(p, Items.SUGAR_CANE);
                if (paper > 0 && cane > 0) {
                    var sheets = supplies(agent, p, tasks, Map.of("paper", paper, "sugar_cane", cane));
                    if (sheets != null) return sheets;
                    var reeds = BookCane.find(p, tasks);
                    return reeds == null ? null : new Order("Harvest cane for paper", reeds);
                }
            }
        }
        // The table itself could hide an exposed ore face. Take an available
        // local drop before installation, without starting a new mining trip.
        if (count(p, Items.LAPIS_LAZULI) == 0 && count(p, Items.LAPIS_BLOCK) == 0) {
            var local = lapis(p, tasks);
            if (local != null) return local;
        }
        installing = true;
        var setup = EnchantingSetup.shared(tasks);
        return new Order("Set up shared enchanting", new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                var result = setup.tick(actor);
                if (result == Outcome.SUCCESS) shared = Stations.remembered(actor, Blocks.ENCHANTING_TABLE);
                return result;
            }
            @Override public String detail() { return setup.detail(); }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake actor) { return setup.yieldForRetreat(actor); }
            @Override public void stop(EntityPlayerMPFake actor) {
                installing = false;
                setup.stop(actor);
            }
        });
    }

    /**
     * One tool with Silk Touch for the whole crew, once somebody has levels to spare beside a table that somebody has seen.
     * A table without enough bookshelves says so at the first look, which costs nothing, and is left alone for a day.
     */
    private Order silk(Agent agent, EntityPlayerMPFake p, Tasks tasks, int now) {
        var table = Stations.visible(p, Blocks.ENCHANTING_TABLE);
        if (table == null || now < silkRetry || !SilkEnchant.ready(p) || p.getHealth() < 14 || p.level() != p.level().getServer().overworld()
                || p.level().getServer().getPlayerList().getPlayers().stream().anyMatch(q -> q instanceof EntityPlayerMPFake mate && SilkTouch.slot(mate) >= 0)) return null;
        silkRetry = now + 24_000;
        return new Order("Get a tool with Silk Touch", new SilkEnchant(tasks));
    }

    private static Order lapis(EntityPlayerMPFake p, Tasks tasks) {
        var ledge = tasks.claims().vision.locate(p, "lapis_ore", tasks.claims());
        if (ledge == null || tasks.claims().nearSettlement(ledge)) return null;
        var cut = ExposedOre.at(p, tasks.claims(), ledge);
        return cut == null ? null : new Order("Collect visible lapis", cut);
    }

    /** Pool small finds without sending a miner out to assemble an incomplete set. */
    Skill share(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        if (installing || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 12) return null;
        int rock = count(p, Items.OBSIDIAN), blue = count(p, Items.LAPIS_LAZULI);
        HomeChest.Gift gift = null;
        if (shared == null && rock > 0 && rock < 4) {
            int stored = credit(p, tasks, "obsidian");
            if (stored < 4 && (stored + rock < 4 || count(p, Items.DIAMOND) < 2))
                gift = new HomeChest.Gift("obsidian", Math.min(4 - stored, rock));
        } else if (shared != null && blue > 12 && credit(p, tasks, "lapis_lazuli") < 12) {
            gift = new HomeChest.Gift("lapis_lazuli", Math.min(12, blue - 12));
        }
        return gift == null ? null : tasks.furnishings.donate(agent, p, tasks, gift);
    }

    private static boolean nearHome(EntityPlayerMPFake p, Tasks tasks) {
        for (var room : tasks.settlement.completed())
            if (new BlockPos(room.x(), room.y(), room.z()).distSqr(p.blockPosition()) <= 32 * 32) return true;
        // A tunnel cache alone is no reason to install a village station underground.
        var sky = Sight.ray(p, p.getEyePosition().add(0, 8, 0));
        return sky != null && sky.getType() == net.minecraft.world.phys.HitResult.Type.MISS && credit(p, tasks, null) > 0;
    }

    private static int credit(EntityPlayerMPFake p, Tasks tasks, String item) {
        int available = 0;
        for (var entry : tasks.storage().entries()) {
            var at = entry.at();
            if (!entry.crew() || !tasks.storage().fresh(entry)
                    || !at.dimension().equals(p.level().dimension().identifier().toString())
                    || Math.abs(at.y() - p.getBlockY()) > 6
                    || new BlockPos(at.x(), at.y(), at.z()).distSqr(p.blockPosition()) > 32 * 32) continue;
            if (item == null) return 1;
            available += entry.credited().getOrDefault(item, 0);
        }
        return available;
    }

    private Order supplies(Agent a, EntityPlayerMPFake p, Tasks tasks, Map<String,Integer> need) {
        var visit = tasks.furnishings.withdraw(a, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, need));
        return visit == null ? null : new Order("Collect enchanting supplies", visit);
    }

    private final class Visit extends JobSteps {
        private final Tasks tasks;
        private final Stations.Spot spot;
        private int step;
        Visit(Tasks tasks, Stations.Spot spot) { this.tasks = tasks; this.spot = spot; }
        @Override String name() { return "visiting the enchanting table"; }
        @Override Skill next(EntityPlayerMPFake p) {
            if (step++ == 0) return new Walk(spot.stance(), 0.8);
            if (step > 2) return null;
            if (!Stations.usable(p, spot.pos(), Blocks.ENCHANTING_TABLE)) {
                if (shared == spot) shared = null;
                return fail("the table is no longer accessible");
            }
            return new EnchantJob(tasks, true);
        }
    }
}
