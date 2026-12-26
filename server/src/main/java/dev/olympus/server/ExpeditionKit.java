package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** One per worker, consulted only after a wide timber expedition has a load and room for it. */
final class ExpeditionKit {
    record Decision(boolean defer, Skill preparation) {}
    static final Decision DEPART = new Decision(false, null);
    static final Decision YIELD = new Decision(true, null);

    private int retry;
    private boolean passNext;

    Decision before(Tasks tasks, EntityPlayerMPFake p, int now, Map<String, Integer> pack,
                    Map<String, Integer> due, List<SchematicMaterials.Recipe> recipes, BooleanSupplier alternative) {
        return choose(now, Combat.readyForArrows(p), alternative, () ->
                !Prospect.packHeavy(p) && Protection.permits(p, p.blockPosition()) && payable(pack, due, recipes)
                        ? Armory.axe(tasks, p) : null);
    }

    /** Give another scout one dispatch turn, or try the pack once. Never wait for a
     * specific worker, a missing ingredient or a failed bench to become available. */
    Decision choose(int now, boolean equipped, BooleanSupplier alternative, Supplier<Skill> prepare) {
        if (equipped || passNext || now < retry) {
            passNext = false;
            return DEPART;
        }
        boolean defer = alternative.getAsBoolean();
        var axe = defer ? null : prepare.get();
        if (!defer && axe == null) return DEPART;
        passNext = true;
        retry = now + CrewStock.CLOSED;
        return defer ? YIELD : new Decision(false, axe);
    }

    /** The caller checks assignment, volunteer status, idle hands, dispatch time and distance. */
    static boolean ready(EntityPlayerMPFake peer, String log, Map<String, Integer> due) {
        if (!peer.onGround() || !Farm.ready(peer) || peer.getHealth() <= 12 || peer.getFoodData().getFoodLevel() < 12
                || Prospect.packHeavy(peer) || !Combat.readyForArrows(peer)) return false;
        var held = SchematicSupply.held(peer);
        return !held.containsKey(log) && !SiteDispatch.keepsSlabStock(due, held) && !CaveAscent.underBank(peer);
    }

    /** Armory uses ordinary interchangeable ingredients. Check every stack it could
     * choose, even if a different stack could pay the whole recipe on its own. */
    static boolean payable(Map<String, Integer> pack, Map<String, Integer> due, List<SchematicMaterials.Recipe> recipes) {
        int logs = 0, boards = 0;
        for (var e : pack.entrySet()) {
            if (CraftPlan.logFamily(e.getKey()) != null) logs += e.getValue();
            if (e.getKey().endsWith("_planks") && !e.getKey().startsWith("reserved:")) boards += e.getValue();
        }
        int tables = pack.getOrDefault("crafting_table", 0);
        int stone = pack.getOrDefault("cobblestone", 0) + pack.getOrDefault("cobbled_deepslate", 0);
        var axe = FirstAxe.order(logs, boards, pack.getOrDefault("stick", 0), stone, tables);
        if (axe == null) return false;
        var woodBill = reserveTorches(pack, due, axe);
        int planks = (tables == 0 ? 4 : 0) + (axe.sticks() ? 2 : 0) + (stone < 3 ? 3 : 0);
        for (var id : pack.keySet()) {
            String family = CraftPlan.logFamily(id);
            int spend = switch (id) {
                case "stick" -> 2;
                case "crafting_table" -> 1;
                case "cobblestone", "cobbled_deepslate", "blackstone" -> stone >= 3 ? 3 : 0;
                default -> family != null ? axe.plankBatches() : id.endsWith("_planks") ? planks : 0;
            };
            if (spend == 0) continue;
            // Bamboo would only produce two boards for each four in the quote.
            boolean wood = family != null || id.endsWith("_planks");
            if ("bamboo".equals(family) || CrewStock.uses(id, wood || id.equals("stick") ? woodBill : due, recipes)) return false;
            if (wood && SiteKiln.spare(pack, id) < Math.min(spend, pack.get(id))) return false;
        }
        return true;
    }

    /** Each missing lantern also takes a torch. The axe cannot spend its iron. Discount
     * only their wood demand when leftover handles and spare fuel cover every batch. */
    private static Map<String, Integer> reserveTorches(Map<String, Integer> pack, Map<String, Integer> due,
                                                       CombatPlan.Arms axe) {
        int torches = due.getOrDefault("torch", 0);
        if (torches <= 0) return due;
        int lanterns = Math.max(0, due.getOrDefault("lantern", 0) - pack.getOrDefault("lantern", 0));
        int batches = Math.ceilDiv(Math.max(0, torches + lanterns - pack.getOrDefault("torch", 0)), 4);
        int sticks = pack.getOrDefault("stick", 0) + (axe.sticks() ? 4 : 0) - 2;
        if (sticks - due.getOrDefault("stick", 0) < batches) return due;
        // Both fuels work in a torch. Reserve the pack's kiln loads once across the two.
        var fuel = pack;
        if (pack.containsKey("charcoal")) {
            fuel = new HashMap<>(pack);
            fuel.merge("coal", fuel.remove("charcoal"), Integer::sum);
        }
        int owed = due.getOrDefault("coal", 0) + due.getOrDefault("charcoal", 0);
        if (SiteKiln.spare(fuel, "coal") - owed < batches) return due;
        var other = new HashMap<>(due);
        other.remove("torch");
        other.remove("lantern");
        return other;
    }
}
