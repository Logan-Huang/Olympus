package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.Comparator;
import java.util.Map;

/** One optional visit. A failed stock check must not abort construction, and no
 * material is deducted from the bill until the next physical inventory count. */
final class StockRun implements Skill {
    record Need(int logs, int boards, Map<String, Integer> materials, StorageLedger.Location at) {
        Need(int logs, int boards, Map<String, Integer> materials) {
            this(logs, boards, materials, null);
        }

        Need(int logs, int boards, String rock, int stone) {
            this(logs, boards, stone > 0 ? Map.of(rock, stone) : Map.of());
        }

        HomeChest.Gift match(StorageLedger.Entry entry) {
            return at == null || at.equals(entry.at()) ? match(entry.credited()) : null;
        }

        HomeChest.Gift match(Map<String,Integer> credited) {
            return credited.entrySet().stream()
                    .filter(e -> TransferPlan.crewCargo(e.getKey()))
                    .map(e -> {
                        String id = e.getKey();
                        int need = materials.getOrDefault(id, HouseEnvelope.log(id) ? logs :
                                HouseEnvelope.family(id, "_planks") ? boards : 0);
                        return new HomeChest.Gift(id, Math.min(64, Math.min(need, e.getValue())));
                    })
                    .filter(g -> g.count() > 0)
                    .max(Comparator.comparingInt((HomeChest.Gift g) -> g.count() * (HouseEnvelope.log(g.item()) ? 4 : 1))
                            .thenComparing(HomeChest.Gift::item)).orElse(null);
        }
    }

    private final Skill trip;
    private final BlockPos pos;
    private MineStore routes;
    StockRun(Skill trip, BlockPos pos) {
        this.trip = trip;
        this.pos = pos;
    }

    StockRun rememberApproach(MineStore routes) {
        this.routes = routes;
        return this;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var result = trip.tick(p);
        if (result == Outcome.RUNNING) return result;
        if (result == Outcome.FAILED) {
            if (routes != null && (!p.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(p, pos)))
                routes.missedApproach(p, pos);
            Olympus.LOG.info("event=stock_recount agent={} chest={} reason={}",
                    p.getScoreboardName(), pos.toShortString(), trip.detail());
            if (!Farm.ready(p) || p.containerMenu != p.inventoryMenu) return Outcome.FAILED;
        }
        // The optional search ended. COUNT runs again even if the box was empty.
        return Outcome.SUCCESS;
    }
    @Override public String detail() { return "checking shared materials at " + pos.toShortString() + " · " + trip.detail(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return trip.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { trip.stop(p); }
}
