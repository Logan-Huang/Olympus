package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Outfit residents from ordinary equipment, the village ledger and limited iron trips. */
final class ArmorSupply {
    private final EnchantSupply enchanting = new EnchantSupply();
    private final Map<Agent,Integer> nextVisit = new HashMap<>(), nextTrip = new HashMap<>();
    private final Set<Agent> prospectors = new HashSet<>();

    private static int credit(EntityPlayerMPFake p, Tasks tasks, String id) {
        int credit = 0;
        var avoid = id.equals("diamond") ? tasks.mineStore.missed(p) : Set.<BlockPos>of();
        for (var e : tasks.storage().entries()) {
            if (!e.crew() || !e.at().dimension().equals(p.level().dimension().identifier().toString())
                    || !tasks.storage().fresh(e)) continue;
            var pos = new BlockPos(e.at().x(), e.at().y(), e.at().z());
            if (!avoid.contains(pos) && p.blockPosition().distSqr(pos) <= 60 * 60)
                credit += e.credited().getOrDefault(id, 0);
        }
        return credit;
    }

    private static Skill collect(Agent a, EntityPlayerMPFake p, Tasks tasks, StockRun.Need want) {
        if (!want.materials().containsKey("diamond"))
            return tasks.furnishings.withdraw(a, p, tasks, new HashSet<>(), want);
        // Don't charge past approach failures against a new trip's three
        // attempts. A complete recipe at one chest beats several short walks.
        var avoid = tasks.mineStore.missed(p);
        var dimension = p.level().dimension().identifier().toString();
        int count = want.materials().get("diamond");
        record Source(StorageLedger.Location at, double score) {}
        var sources = new java.util.ArrayList<Source>();
        for (var entry : tasks.storage().entries()) {
            var at = entry.at();
            int available = entry.credited().getOrDefault("diamond", 0);
            if (available == 0 || !at.dimension().equals(dimension) || !tasks.storage().fresh(entry)) continue;
            var pos = new BlockPos(at.x(), at.y(), at.z());
            double distance = pos.distSqr(p.blockPosition());
            if (distance > 60 * 60 || avoid.contains(pos) || tasks.claims().inYard(pos)) continue;
            sources.add(new Source(at, distance + (available >= count ? 0 : 60 * 60)));
        }
        sources.sort(java.util.Comparator.comparingDouble(Source::score));
        for (int i = 0; i < Math.min(sources.size(), 3); i++) {
            var request = new StockRun.Need(0, 0, want.materials(), sources.get(i).at());
            var visit = tasks.furnishings.withdraw(a, p, tasks, new HashSet<>(), request);
            if (visit instanceof StockRun trip) return trip.rememberApproach(tasks.mineStore);
            if (visit != null) return visit;
        }
        return null;
    }

    private static Skill withdraw(Agent agent, EntityPlayerMPFake p, Tasks tasks, Set<ArmorPlan.Part> slots,
                                  String id, int stock, boolean shield) {
        if (slots.isEmpty() && !shield) return null;
        var want = ArmorPlan.need(slots, id, stock, credit(p, tasks, id), shield);
        if (want == null) return null;
        return collect(agent, p, tasks, want);
    }

    /** A surface worker may have loose ore but lack both a pick and a
     * furnace. Use only witnessed shared rock, never collect a second kit. */
    private static Skill furnace(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        int stone = 0;
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(Items.FURNACE)) return null;
            if (stack.is(Items.COBBLESTONE) || stack.is(Items.COBBLED_DEEPSLATE) || stack.is(Items.BLACKSTONE))
                stone += stack.getCount();
        }
        var want = ArmorPlan.furnace(stone, credit(p, tasks, "cobblestone"), credit(p, tasks, "cobbled_deepslate"));
        if (want == null || Workshop.visible(p, net.minecraft.world.level.block.Blocks.FURNACE) != null) return null;
        return tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), want);
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail,
                               int bearing, int retries, boolean defense) {
        return plan(agent, p, tasks, trail, bearing, retries, defense, false);
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail,
                               int bearing, int retries, boolean defense, boolean gearShift) {
        if (trail.active() || !p.onGround() || !Farm.ready(p)
                || tasks.settlement.completed().isEmpty() && tasks.storage().entries().stream().noneMatch(StorageLedger.Entry::crew)
                || tasks.claims().inYard(p.blockPosition())) return null;
        int now = p.level().getServer().getTickCount();
        var inv = p.getInventory();
        int raw = inv.countItem(Items.RAW_IRON), ingots = inv.countItem(Items.IRON_INGOT);
        int gems = inv.countItem(Items.DIAMOND);
        var iron = FieldKit.missing(p, false);
        var diamond = FieldKit.missing(p, true);
        boolean miner = Civilization.miner(agent) || gearShift;
        int reserve = miner && !FieldKit.advancedPick(p) ? 3 : 0;
        boolean shield = defense && reserve == 0 && FieldKit.readyForShield(p);
        // Equipment and an affordable new piece take priority over gardening,
        // timber searches and unloading. Leave full packs free to visit storage.
        if (Equipment.ready(p) || Equipment.upgrade(p) != null || shield && raw + ingots > 0
                || ArmorPlan.cost(iron, raw + ingots - reserve) > 0
                || FieldKit.gemOrder(p, defense, trail.owed()) != null) {
            var kit = FieldKit.plan(agent, p, tasks, Civilization.heading(agent, bearing), trail, defense, retries, gearShift);
            if (kit != null) return kit;
        }
        if (retries >= 2) return null;
        // A deposit frees a slot. A loaded returner can pay it even when
        // there's no space for a menu withdrawal or a new piece of kit.
        if (inv.getFreeSlot() < 0) {
            if (now < nextVisit.getOrDefault(agent, 0) || !diamond.isEmpty() && trail.owed() == 0) return null;
            int spare = trail.owed() > 0 ? ArmorShare.forPick(p) : ArmorShare.surplus(p);
            if (spare <= 0) return null;
            nextVisit.put(agent, now + 100);
            var visit = tasks.furnishings.donate(agent, p, tasks, new HomeChest.Gift("diamond", Math.min(64, spare)));
            return visit == null ? null : step("Share armor supplies", visit);
        }
        if (now >= nextVisit.getOrDefault(agent, 0)) {
            nextVisit.put(agent, now + 100);
            if (diamond.size() < 4) {
                var job = enchanting.plan(agent, p, tasks, diamond.isEmpty());
                if (job != null) return enchant(job.title(), job.action());
            }
            Skill visit = shield && ingots == 0 ? withdraw(agent, p, tasks, iron, "iron_ingot", ingots, true) : null;
            // A miner in full armor whose pick is spent has its own rule below.
            if (visit == null && (!diamond.isEmpty() || !miner || FieldKit.diamondPick(p))) {
                int want = GemPlan.topUp(FieldKit.gemKit(p), defense, gems, CrewGems.spare(p, credit(p, tasks, "diamond")));
                if (want > 0) visit = collect(agent, p, tasks, new StockRun.Need(0, 0, "diamond", want));
            }
            if (visit == null && !miner && shield && raw > 0 && ingots == 0)
                visit = furnace(agent, p, tasks);
            if (visit == null && reserve == 0 && !shield)
                visit = withdraw(agent, p, tasks, iron, "iron_ingot", ingots + raw, false);
            if (visit == null && reserve == 0)
                visit = withdraw(agent, p, tasks, iron, "raw_iron", ingots + raw, shield);
            if (visit != null) return step("Collect armor supplies", visit);
            if (diamond.isEmpty()) {
                if (miner && !FieldKit.advancedPick(p) && ingots + raw < 3 && gems < 3) {
                    var order = ArmorPlan.replacement(gems, credit(p, tasks, "diamond"));
                    if (order != null) {
                        visit = collect(agent, p, tasks, order);
                        if (visit != null) return step("Replace a spent mining pick", visit);
                    }
                }
                visit = enchanting.share(agent, p, tasks);
                if (visit != null) return enchant("Share enchanting supplies", visit);
            }
            // Pool small finds and surplus after the miner has a working iron pick.
            if (miner && reserve == 0) {
                HomeChest.Gift gift = null;
                int spare = gems > 0 ? gems - FieldKit.pickFund(p) : 0;
                if (spare > 0 && FieldKit.diamondPick(p) && FieldKit.gemOrder(p, defense, trail.owed()) == null)
                    gift = new HomeChest.Gift("diamond", Math.min(spare, 64));
                else if (raw > 0 && ArmorPlan.cost(iron, raw + ingots) == 0) gift = new HomeChest.Gift("raw_iron", Math.min(raw, 64));
                else if (ingots > 0 && iron.isEmpty()) gift = new HomeChest.Gift("iron_ingot", Math.min(ingots, 64));
                if (gift != null) {
                    visit = tasks.furnishings.donate(agent, p, tasks, gift);
                    if (visit != null) return step("Share armor supplies", visit);
                }
            }
        }
        if (iron.isEmpty() || !defense || reserve > 0 || prospectors.size() >= 2
                || miner && FieldKit.advancedPick(p)
                || now < nextTrip.getOrDefault(agent, 0) || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 12
                || !FieldTools.redundant(p, "stone_pickaxe") || inv.getNonEquipmentItems().stream()
                .filter(s -> s.isEmpty()).limit(4).count() < 4) return null;
        int target = ArmorPlan.cost(iron, 8);
        if (ingots >= target) return null;
        // Don't turn every builder into a tunneller. Join an observed cave or
        // smelt ore already carried. Dedicated miners may prospect independently.
        if (raw + ingots < target && !miner && tasks.landmarks.nearestCave(p) == null) return null;
        prospectors.add(agent);
        var order = new Procure(tasks, agent, "iron_ingot", target, trail, null);
        return step("Obtain iron for armor", new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake actor) { return order.tick(actor); }
            @Override public String detail() { return "outfitting the crew · " + order.detail(); }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake actor) { return order.yieldForRetreat(actor); }
            @Override public void stop(EntityPlayerMPFake actor) {
                prospectors.remove(agent);
                nextTrip.put(agent, actor.level().getServer().getTickCount() + 1200);
                order.stop(actor);
            }
        });
    }

    private static Civilization.Decision step(String name, Skill action) {
        return new Civilization.Decision(new Civilization.Goal(name,
                List.of("Check shared supplies", "Smelt iron", "Craft and equip protection"), 0, action.detail(), ""), action);
    }

    private static Civilization.Decision enchant(String name, Skill action) {
        return new Civilization.Decision(new Civilization.Goal(name,
                List.of("Prepare the table and lapis", "Spend experience", "Put armor back on"), 0, action.detail(), ""), action);
    }
}
