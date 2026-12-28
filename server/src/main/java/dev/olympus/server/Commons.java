package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The first shared store of the crew. It stands inside the starter base when there is a place for a chest in there.
 * Beside a base that is too small it stands in the yard until a house can take it. Only the original, paid chest there
 * can receive donations. */
final class Commons {
    private static final List<String> STEPS = List.of("Return to the shelter", "Make a chest",
            "Set up shared storage", "Deliver four boards");
    private final Set<Agent> donations = new HashSet<>();
    private final java.util.Map<Agent, Integer> trips = new java.util.HashMap<>();
    private BlockPos site;
    private WeakReference<ChestBlockEntity> chest;
    private boolean retired;
    private int attempts;
    private int journeys;

    boolean provisioned() { return !retired && !donations.isEmpty(); }

    Civilization.Decision next(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        if (retired || settlement.completed().isEmpty() || donations.contains(agent)) return null;
        var home = settlement.completed().stream().filter(e -> e.name().equals("Starter base")).findFirst().orElse(null);
        if (home == null) return null;
        var yard = new BlockPos(home.x() + 1, home.y(), home.z() - 2);
        boolean steward = agent.slot().equals("Hermes");
        if (tasks.furnishings.holdsChest(p, home) || tasks.homes.takes(p, "oak_planks")) return indoors(agent, p, tasks, home, yard, steward);
        if (chest == null && (attempts >= 6 || (!steward && (journeys < 2 || yard.distSqr(p.blockPosition()) > 20 * 20))))
            return null;
        if (yard.distSqr(p.blockPosition()) > 96 * 96) return null;
        // A jammed lid, missing route or busy menu must not monopolize an agent's work day.
        if (trips.merge(agent, 1, Integer::sum) > 8) return null;
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(yard)) > 2.5 * 2.5) {
            if (chest == null) journeys++;
            return goal(0, new Walk(yard, 1.1));
        }
        var last = chest == null ? null : chest.get();
        if (last == null || last.isRemoved()) {
            for (int side : new int[]{-2, 2}) {
                var pos = yard.offset(side, 0, 0);
                if (tasks.storage().remembered(p, pos) == null) continue;
                if (!p.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(p, pos))
                    return goal(0, new Walk(yard, 0.4));
                if (!tasks.storage().owns(p, pos)
                        || !(p.level().getBlockEntity(pos) instanceof ChestBlockEntity restored)) continue;
                site = pos;
                chest = new WeakReference<>(restored);
                break;
            }
        }
        if (chest == null) {
            if (p.getInventory().countItem(Items.CHEST) == 0) {
                attempts++;
                return goal(1, tasks.craft("chest", 1));
            }
            for (int side : new int[]{-2, 2}) {
                var target = yard.offset(side, 0, 0);
                if (tasks.claims().building(target) || tasks.claims().inYard(target)
                        || Place.support(p, target, true) == null) continue;
                attempts++;
                return goal(2, new Install(tasks, target));
            }
            attempts++;
            return goal(0, new Walk(yard, 0.4));
        }
        if (!p.isWithinBlockInteractionRange(site, 0) || !Sight.sees(p, site))
            return goal(0, new Walk(yard, 0.4));
        if (!same(p)) {
            retired = true;
            return null;
        }
        var boards = MenuActions.inventory(p).stream().filter(s -> s.id().endsWith("_planks")
                && Transfer.items().contains(s.id()) && s.count() >= 4).findFirst();
        if (boards.isEmpty()) return null;
        return goal(3, new Deposit(agent, new AtBlock(tasks.claims(), site,
                new Transfer(boards.get().id(), 4, true, site, tasks.storage()).shared()), false));
    }

    private Civilization.Decision indoors(Agent agent, EntityPlayerMPFake p, Tasks tasks, ProjectJournal.Entry home,
                                          BlockPos yard, boolean steward) {
        boolean stocked = tasks.homes.takes(p, "oak_planks") || tasks.storage().entries().stream()
                .anyMatch(e -> e.crew() && home.covers(e.at().x(), e.at().y(), e.at().z()));
        if (!stocked && (attempts >= 6 || !steward && (journeys < 2 || yard.distSqr(p.blockPosition()) > 20 * 20))) return null;
        if (yard.distSqr(p.blockPosition()) > 96 * 96 || trips.merge(agent, 1, Integer::sum) > 8) return null;
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(yard)) > 2.5 * 2.5) {
            if (!stocked) journeys++;
            return goal(0, new Walk(yard, 1.1));
        }
        if (!stocked) {
            attempts++;
            if (p.getInventory().countItem(Items.CHEST) == 0) return goal(1, tasks.craft("chest", 1));
            var fitting = tasks.furnishings.chest(agent, p, tasks, home);
            return fitting == null ? null : goal(2, fitting);
        }
        var boards = MenuActions.inventory(p).stream().filter(s -> s.id().endsWith("_planks")
                && Transfer.items().contains(s.id()) && s.count() >= 4).findFirst();
        if (boards.isEmpty()) return null;
        // Nobody has opened a new chest yet, so ask the way somebody does who will look into it first.
        var delivery = tasks.furnishings.donate(agent, p, tasks, new HomeChest.Gift(boards.get().id(), 4), new HashSet<>());
        return delivery == null ? null : goal(3, new Deposit(agent, delivery, true));
    }

    private Civilization.Decision goal(int stage, Skill work) {
        return new Civilization.Decision(new Civilization.Goal("Stock the shared chest", STEPS, stage,
                donations.size() * 4 + " boards delivered by the crew", ""), work);
    }

    /** Whether a chest there is one of the two before the starter base. */
    static boolean holds(ProjectJournal.Entry home, BlockPos pos) {
        return home.name().equals("Starter base") && pos.getY() == home.y() && pos.getZ() == home.z() - 2 && Math.abs(pos.getX() - home.x() - 1) == 2;
    }

    static Skill withdraw(ProjectJournal.Entry home, EntityPlayerMPFake p, Tasks tasks,
                          Set<BlockPos> tried, StockRun.Need need) {
        var yard = new BlockPos(home.x() + 1, home.y(), home.z() - 2);
        if (yard.distSqr(p.blockPosition()) > 48 * 48 || tasks.claims().inYard(yard)) return null;
        for (int side : new int[]{-2, 2}) {
            var pos = yard.offset(side, 0, 0);
            if (tried.contains(pos) || tasks.claims().inYard(pos)) continue;
            var last = tasks.storage().remembered(p, pos);
            if (last == null || !last.kind().equals("chest")) continue;
            var gift = need.match(last);
            if (gift == null) continue;
            tried.add(pos);
            var trip = new JobSteps() {
                int stage;
                @Override String name() { return "collecting starter supplies"; }
                @Override Skill next(EntityPlayerMPFake player) {
                    return switch (stage++) {
                        case 0 -> new Walk(yard, 0.4);
                        case 1 -> new AtBlock(tasks.claims(), pos,
                                Transfer.take(gift.item(), gift.count(), pos, tasks.storage()));
                        default -> null;
                    };
                }
            };
            return new StockRun(trip, pos);
        }
        return null;
    }

    private boolean same(EntityPlayerMPFake p) {
        if (!Protection.permits(p, site) || !Sight.sees(p, site)) return false;
        var block = p.level().getBlockState(site);
        var original = chest.get();
        return original != null && !original.isRemoved() && block.is(Blocks.CHEST)
                && block.getValue(ChestBlock.TYPE) == ChestType.SINGLE && p.level().getBlockEntity(site) == original;
    }

    private final class Install implements Skill {
        private final Place placement;
        private final BlockPos location;
        Install(Tasks tasks, BlockPos pos) {
            location = pos;
            placement = tasks.place("chest", pos);
        }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (retired || chest != null) return Outcome.FAILED;
            var result = placement.tick(p);
            if (result != Outcome.SUCCESS) return result;
            retired = true;
            if (!Sight.sees(p, location) || !(p.level().getBlockEntity(location) instanceof ChestBlockEntity placed))
                return Outcome.FAILED;
            site = location;
            chest = new WeakReference<>(placed);
            retired = !same(p);
            return retired ? Outcome.FAILED : Outcome.SUCCESS;
        }
        @Override public String detail() { return placement.detail(); }
        @Override public void stop(EntityPlayerMPFake p) { placement.stop(p); }
    }

    private final class Deposit implements Skill {
        private final Agent agent;
        private final Skill transfer;
        private final boolean indoors;
        Deposit(Agent agent, Skill transfer, boolean indoors) {
            this.agent = agent;
            this.transfer = transfer;
            this.indoors = indoors;
        }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!indoors && !same(p)) return Outcome.FAILED;
            var result = transfer.tick(p);
            if (result == Outcome.SUCCESS) {
                donations.add(agent);
                Olympus.LOG.info("event=contribution agent={} boards=4", agent.alias());
            }
            return result;
        }
        @Override public String detail() { return "shared stock " + transfer.detail(); }
        @Override public void stop(EntityPlayerMPFake p) { transfer.stop(p); }
    }
}
