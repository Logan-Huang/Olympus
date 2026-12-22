package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.HomeChest.Gift;
import dev.olympus.server.HomeChest.Visit;
import dev.olympus.server.StorageLedger.Entry;
import dev.olympus.server.StorageLedger.Space;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** One ledger-backed aisle. A cooldown applies to a resident's whole visit:
 * it must never cause the next delivery to spill into a different container. */
final class RoomStock {
    record Shelf(HomeChest box, Entry entry, Space space) {
        int count(String id) { return entry.items().getOrDefault(id, 0); }
        int capacity(String id) { return space == null ? -1 : space.capacity(id); }
    }
    record Move(Shelf from, Shelf to, Gift gift) {}
    private static final List<String> STONE = List.of("cobblestone", "cobbled_deepslate", "dirt");
    private final List<HomeChest> boxes;
    private final Map<Agent,Integer> nextOffer = new HashMap<>(), retry = new HashMap<>();

    RoomStock(List<HomeChest> boxes) { this.boxes = boxes; }

    private List<Shelf> shelves(EntityPlayerMPFake p, StorageLedger ledger) {
        var shelves = new ArrayList<Shelf>();
        for (var box : boxes) {
            var entry = ledger.remembered(p, box.piece.at());
            if (entry != null) shelves.add(new Shelf(box, entry, ledger.space(entry)));
        }
        return shelves;
    }

    /** Barrels still take deliveries, but only a witnessed shortage of chest
     * slots after compaction can commission another chest. */
    static boolean full(List<Shelf> shelves) {
        boolean witnessed = false;
        for (var shelf : shelves) {
            if (!shelf.entry().crew() || !shelf.entry().kind().equals("chest")) continue;
            if (shelf.space() == null || shelf.space().empty() != 0 || shelf.space().needsSort()) return false;
            witnessed = true;
        }
        return witnessed;
    }

    boolean full(EntityPlayerMPFake p, StorageLedger ledger) { return full(shelves(p, ledger)); }

    static boolean loaded(List<Stack> pack) {
        int free = 0, stone = 0;
        for (var stack : pack) {
            if (stack.equals(Stack.EMPTY)) free++;
            if (STONE.contains(stack.id()) || TransferPlan.QUARRY.contains(stack.id())) stone += stack.count();
        }
        return pack.size() == 36 && free <= 2 || stone >= 192;
    }

    static boolean doorHand(String id) {
        return id.equals("stick") || id.equals("coal") || STONE.contains(id);
    }

    static boolean keepMineKit(List<Stack> bag) {
        int boards = 0;
        for (var stack : bag) {
            if (HouseEnvelope.log(stack.id())) boards += stack.count() * 4;
            else if (HouseEnvelope.family(stack.id(), "_planks")) boards += stack.count();
        }
        return boards <= 48;
    }

    private static int reserve(String id, boolean keepTimber) {
        if (TransferPlan.QUARRY.contains(id)) return 0;
        if (!TransferPlan.ITEMS.contains(id)) return -1;
        if (STONE.contains(id)) return 24;
        if (keepTimber) return -1;
        return HouseEnvelope.family(id,"_planks") ? 16 : CraftPlan.logFamily(id) != null ? 12 : -1;
    }

    static boolean canSpare(Gift gift, List<Stack> pack, boolean keepTimber) {
        int keep = reserve(gift.item(), keepTimber);
        return keep >= 0 && StorageLedger.totals(pack).getOrDefault(gift.item(), 0) >= gift.count() + keep;
    }

    /** Whole surplus stacks in a single visit, retaining emergency supplies. */
    static List<Gift> cargo(List<Stack> pack, boolean keepTimber) {
        var totals = StorageLedger.totals(pack);
        var gifts = new ArrayList<Gift>();
        for (var id : STONE) {
            int spare = totals.getOrDefault(id, 0) - reserve(id, false);
            if (spare >= 64) gifts.add(new Gift(id,64));
        }
        for (var id : TransferPlan.QUARRY) {
            int spare = totals.getOrDefault(id, 0);
            if (spare > 0) gifts.add(new Gift(id, Math.min(64, spare)));
        }
        if (!keepTimber) for (var id : new TreeSet<>(totals.keySet())) {
            int keep = reserve(id, false);
            if (keep > 0 && !STONE.contains(id) && totals.get(id) >= keep + 64) gifts.add(new Gift(id,64));
        }
        return gifts;
    }

    /** Largest matching pile first. Stable ties favor the first planned chest.
     * Unknown capacity requires an actual inspection, never a guessed overflow. */
    static Shelf destination(List<Shelf> shelves, String id) {
        return shelves.stream().filter(b -> b.capacity(id) != 0)
                .min(Comparator.comparingInt((Shelf b) -> b.count(id)).reversed()).orElse(null);
    }

    /** Only spend the crew's share. Do not reverse an overflow from a full primary
     * into a smaller secondary box; that would make the next trip undo this one. */
    static Move consolidate(List<Shelf> shelves) {
        var ids = new TreeSet<String>();
        for (var row : shelves) ids.addAll(row.entry().credited().keySet());
        for (String id : ids) {
            if (reserve(id,false) < 0) continue;
            var ranked = shelves.stream().filter(b -> b.count(id) > 0)
                    .sorted(Comparator.comparingInt((Shelf b) -> b.count(id)).reversed()).toList();
            var to = destination(ranked, id);
            if (to == null || to.space() == null) continue;
            for (int i = ranked.size()-1; i > ranked.indexOf(to); i--) {
                var from = ranked.get(i);
                if (from.space() == null) continue;
                int n = Math.min(64, Math.min(to.capacity(id), from.entry().credited().getOrDefault(id,0)));
                if (n > 0) return new Move(from, to, new Gift(id,n));
            }
        }
        return null;
    }

    Run start(Agent agent, EntityPlayerMPFake p, Tasks tasks, int now, boolean heavy) {
        if (boxes.isEmpty() || now < retry.getOrDefault(agent,0)) return null;
        var run = new Run(agent,tasks,heavy);
        return run.choose(p,now) ? run : null;
    }

    /** One visitor has the room lock throughout. Recompute destination and
     * capacity from receipts after every transfer, including partial stacks. */
    final class Run {
        private final Agent agent;
        private final Tasks tasks;
        private final boolean heavy;
        private int legs;
        private boolean delivered;
        private boolean sorting;
        private Visit carry;
        private Visit visit;

        Run(Agent agent, Tasks tasks, boolean heavy) {
            this.agent = agent;
            this.tasks = tasks;
            this.heavy = heavy;
        }
        Visit visit() { return visit; }
        String label() { return sorting ? "Organize " : visit.checking() ? "Check " : "Stock "; }

        private boolean choose(EntityPlayerMPFake p, int now) {
            if (++legs > 40) return false;
            var shelves = shelves(p, tasks.storage());
            if (shelves.isEmpty()) return false;
            if (!sorting && FieldTools.spare(p) >= 0) {
                for (var shelf : shelves) {
                    if (shelf.space() != null && shelf.space().empty() == 0) continue;
                    visit = shelf.box().stow(agent, tasks);
                    return true;
                }
            }
            // A portable table, fuel, handles and a mine chest can cost more
            // than the room's usual 16-board reserve. Do not donate the kit
            // during the same trip in which the miner collected it.
            var bag = MenuActions.inventory(p);
            boolean keep = tasks.claims().keepTimber(agent) || Civilization.miner(agent) && keepMineKit(bag);
            var offers = heavy && !sorting ? cargo(bag, keep) : List.<Gift>of();
            if (!sorting && offers.isEmpty() && !delivered && (heavy || tasks.settlement.pending() == 0)
                    && now >= nextOffer.getOrDefault(agent, 0)) {
                var single = HomeChest.spare(bag, keep);
                if (single != null) offers = List.of(single);
            }
            for (var offer : offers) {
                var target = destination(shelves, offer.item());
                if (target == null) continue;
                if (target.space() == null) visit = target.box().inspect(tasks,now);
                else {
                    int n = Math.min(offer.count(),target.capacity(offer.item()));
                    visit = target.box().deposit(agent,new Gift(offer.item(),n),tasks,false);
                }
                return true;
            }
            // A pickup permutation only touches the open box. Even a full
            // pack can compact its delivery before another chest is ordered.
            for (var shelf : shelves) {
                if (shelf.space() == null || !shelf.space().needsSort()) continue;
                sorting = true;
                visit = shelf.box().sort(tasks, agent);
                return true;
            }
            if (delivered || p.getInventory().getFreeSlot() < 0) return false;
            for (var shelf : shelves) {
                if (shelf.space() != null || !shelf.box().auditDue(now)) continue;
                visit = shelf.box().inspect(tasks,now);
                return true;
            }
            if (legs > 6) return false;
            var move = consolidate(shelves);
            if (move == null) return false;
            sorting = true;
            visit = move.from().box().withdraw(tasks, move.gift(), agent);
            carry = move.to().box().deposit(agent, move.gift(), tasks, true);
            return true;
        }

        boolean advance(EntityPlayerMPFake p) {
            if (!visit.confirmed()) return false;
            if (carry != null) {
                visit = carry;
                carry = null;
                return true;
            }
            int now = p.level().getServer().getTickCount();
            if (visit.depositing() && !sorting) {
                delivered = true;
                nextOffer.put(agent, now + (heavy ? 120 : 2400));
            }
            return choose(p,now);
        }

        void finish(int now, boolean success) {
            if (!success) retry.put(agent, now + 100);
        }
    }
}
