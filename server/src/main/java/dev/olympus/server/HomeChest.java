package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.List;

/** One accessible pantry or chest on the planned room aisle. */
final class HomeChest {
    record Gift(String item, int count) {}

    final Interior.Piece piece;
    private int nextAudit;

    HomeChest(Interior.Piece piece) { this.piece = piece; }

    boolean auditDue(int now) { return now >= nextAudit; }

    // Leave a reserve for tools, shelter and escape steps. Never donate named items,
    // seeds, food, ores, equipment or a stack that is smaller than one full contribution.
    static Gift spare(List<CraftPlan.Stack> inventory) {
        return spare(inventory, false);
    }

    static Gift spare(List<CraftPlan.Stack> inventory, boolean keepTimber) {
        // Leave several slots for a crafting output, milled planks, a new log
        // species and pickups. A token donation won't empty a full stack.
        long free = inventory.stream().filter(CraftPlan.Stack.EMPTY::equals).count();
        if (inventory.size() == 36 && free < 5) {
            for (String rock : List.of("cobblestone", "cobbled_deepslate", "dirt")) {
                if (TransferPlan.ITEMS.contains(rock) && inventory.stream().filter(s -> s.id().equals(rock))
                        .mapToInt(CraftPlan.Stack::count).sum() >= (free == 0 ? 88 : 128)) return new Gift(rock, 64);
            }
            if (free == 0) return null;
        }
        Gift best = null;
        int largest = 0;
        for (var stack : inventory) {
            String id = stack.id();
            if (id.contains(":") || !TransferPlan.ITEMS.contains(id)) continue;
            int reserve = switch (id) {
                case "cobblestone", "cobbled_deepslate", "dirt" -> 24;
                default -> keepTimber ? -1 : HouseEnvelope.family(id, "_planks") ? 16 : CraftPlan.logFamily(id) != null ? 12 : -1;
            };
            int surplus = stack.count() - reserve;
            if (reserve >= 0 && surplus >= 4 && surplus > largest) {
                best = new Gift(id, Math.min(8, surplus));
                largest = surplus;
            }
        }
        return best;
    }

    /** A full pack and no usable chest. Offer one plain, intact stack to a housemate. */
    static int stoneForCrew(java.util.List<CraftPlan.Stack> bag) {
        int total = 0;
        int index = -1;
        for (int i = 0; i < bag.size(); i++) {
            var stack = bag.get(i);
            if (stack.count() == 0) return -1;
            if (!stack.id().equals("cobblestone")) continue;
            if (stack.count() == 64) index = i;
            total += stack.count();
        }
        return total >= 88 ? index : -1;
    }

    Visit deposit(Agent agent, Gift gift, Tasks tasks, boolean carrying) {
        return new Visit(tasks, gift, true, agent, carrying);
    }

    Visit stow(Agent agent, Tasks tasks) {
        return new Visit(tasks, null, true, agent, false);
    }

    Visit inspect(Tasks tasks, int now) {
        nextAudit = now + 1200;
        return new Visit(tasks, null, false, null, false);
    }

    Visit sort(Tasks tasks, Agent agent) {
        return new Visit(tasks, null, false, agent, false);
    }

    Visit withdraw(Tasks tasks, Gift gift, Agent agent) {
        return new Visit(tasks, gift, false, agent, false);
    }

    /** A failed menu still leaves room for the walker to return outside and close the door. */
    final class Visit implements Skill {
        private final Tasks tasks;
        private final Agent agent;
        private final Gift gift;
        private final boolean deposit;
        private final boolean carrying;
        private final Skill interaction;
        private boolean confirmed;
        private boolean started;

        Visit(Tasks tasks, Gift gift, boolean deposit, Agent agent, boolean carrying) {
            this.tasks = tasks;
            this.agent = agent;
            this.gift = gift;
            this.deposit = deposit;
            this.carrying = carrying;
            Skill action;
            if (gift != null) action = deposit ? new Transfer(gift.item(), gift.count(), true, piece.at(), tasks.storage()).shared()
                    : Transfer.take(gift.item(), gift.count(), piece.at(), tasks.storage());
            else if (deposit) action = new StockCheck(tasks.storage(), piece.at()).stowTools();
            else if (agent != null) action = SortItems.household(piece.at(), tasks.storage());
            else action = new StockCheck(tasks.storage(), piece.at());
            this.interaction = new AtBlock(tasks.claims(), piece.at(), action);
        }

        boolean confirmed() { return confirmed; }
        boolean depositing() { return deposit; }
        boolean checking() { return gift == null; }
        Interior.Piece piece() { return piece; }
        String purpose() { return gift == null ? (deposit ? "Store spare tools at " : agent != null ? "Sort " : "Check ") + piece.at().toShortString()
                : gift.count() + " " + gift.item().replace('_', ' '); }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!started && deposit && gift != null && !carrying
                    && !RoomStock.canSpare(gift, MenuActions.inventory(p), tasks.claims().keepTimber(agent)))
                return Outcome.SUCCESS;
            started = true;
            var result = interaction.tick(p);
            if (result == Outcome.RUNNING) return result;
            confirmed = result == Outcome.SUCCESS;
            if (confirmed && gift != null) {
                Olympus.LOG.info("event={} agent={} item={} count={} chest={}",
                        deposit ? "home_deposit" : "home_withdraw", agent.alias(), gift.item(), gift.count(),
                        piece.at().toShortString());
            }
            // Completion of the visit is checked again after securing the door.
            return Outcome.SUCCESS;
        }

        @Override public String detail() { return "home stock " + interaction.detail(); }
        @Override public void stop(EntityPlayerMPFake p) { if (started) interaction.stop(p); }
    }
}
