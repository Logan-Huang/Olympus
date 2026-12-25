package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.EndgamePlan.Step;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Late-game work for a settled crew, without being asked. One well-equipped member at a time takes the next step of
 * {@link EndgamePlan}; everyone else keeps the settlement running. The stronghold and the End wait for a player.
 */
final class Endgame {
    /** A failed trip rests that step for a game day, then two, up to four. */
    private static final int DAY = 24000, STAY = 1200;

    private final Map<Step, Integer> rest = new EnumMap<>(Step.class);
    private final Map<Step, Integer> misses = new EnumMap<>(Step.class);
    private final Map<Agent, Integer> alone = new HashMap<>();
    private Agent away;
    private Step step;
    private PortalCourt court;
    private int courtRest;
    private PortalBook book;
    private Skill job;

    /** The next step for this worker, or null when it is not fit, not free to go or someone else is out. */
    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement, boolean combat) {
        if (p.level().dimension() != Level.OVERWORLD || away != null && tasks.job(away) == job) return null;
        // A yard in use means a house is going up. Its builders and their site come first.
        if (tasks.claims().meetingPoint() != null) return null;
        int now = p.level().getServer().getTickCount();
        long clock = p.level().getOverworldClockTime();
        var fit = fitness(p, combat);
        book = tasks.portals;
        // One portal at a time, whether a player asked for it directly or it came with a house.
        boolean building = tasks.portalBuilder() != null;
        var asked = book.court(p.getX(), p.getZ(), 96);
        if (asked != null && !building && now >= courtRest && EndgamePlan.ready(fit, clock) == null)
            return begin(agent, null, asked, new NetherJourney(tasks, agent, false, asked), "Build the portal beside the house");
        if (settlement.completed().isEmpty() || settlement.pending() > 0) return null;
        var home = settlement.completed().getFirst();
        if (Math.hypot(p.getX() - home.x(), p.getZ() - home.z()) > 96) return null;
        var next = EndgamePlan.next(EndJourney.pack(p, tasks));
        if (next == Step.PORTAL && (building || asked != null)) return null;
        if (now < rest.getOrDefault(next, 0) || EndgamePlan.hold(next, fit, clock) != null) return null;
        // The crew's own portal belongs beside its home, not wherever the obsidian was found.
        return begin(agent, next, null, next == Step.PORTAL ? new NetherJourney(tasks, agent, false, PortalCourt.of(
                new Settlement.Building(home))) : EndJourney.make(next, tasks, agent, p), EndgamePlan.title(next));
    }

    private Civilization.Decision begin(Agent agent, Step next, PortalCourt beside, Skill work, String title) {
        away = agent;
        step = next;
        court = beside;
        job = work;
        Olympus.LOG.info("event=endgame agent={} step={} court={}", agent.alias(), next, beside);
        return new Civilization.Decision(new Civilization.Goal(title,
                List.of("Gather what the trip needs", "Do the job", "Come home"), 0, "Setting out from the settlement", ""), job);
    }

    private static EndgamePlan.Fitness fitness(EntityPlayerMPFake p, boolean combat) {
        var pack = p.getInventory();
        int free = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (pack.getItem(i).isEmpty()) free++;
        // Fourteen points is a full set of iron, with one weaker piece allowed for gold.
        return new EndgamePlan.Fitness(p.getHealth(), p.getFoodData().getFoodLevel(), Provisions.count(p),
                p.getArmorValue() >= 14 ? 4 : 0, NetherFight.weapon(p) >= 0, pack.countItem(Items.SHIELD) > 0,
                FieldKit.diamondPick(p), free, combat);
    }

    void outcome(Tasks.Completion result, int now) {
        if (!result.agent().equals(away) || job == null) return;
        boolean failed = result.status().equals("failed");
        if (court != null) {
            if (failed && !book.missed(court)) Olympus.LOG.info("event=portal_given_up x={} z={} detail={}",
                    court.x(), court.z(), result.detail());
            courtRest = now + (failed ? DAY / 2 : STAY);
        } else {
            // An order that takes the worker away is not a failed trip.
            int missed = failed ? misses.merge(step, 1, Integer::sum) : 0;
            if (result.status().equals("succeeded")) misses.remove(step);
            rest.put(step, now + (failed ? DAY * Math.min(4, missed) : STAY));
        }
        away = null;
        step = null;
        court = null;
        job = null;
    }

    /**
     * What an idle worker does in the Nether: keep a nearby player company, else go home after a minute. Gathering
     * and scouting there would only walk it further from its portal.
     */
    Civilization.Decision nether(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        int now = p.level().getServer().getTickCount();
        boolean company = p.level().players().stream().anyMatch(other -> !(other instanceof EntityPlayerMPFake)
                && other.isAlive() && !other.isSpectator() && other.distanceToSqr(p) <= 48 * 48);
        int since = alone.computeIfAbsent(agent, a -> now);
        if (company) alone.put(agent, now);
        if (company || now - since < STAY) return null;
        alone.put(agent, now);
        return new Civilization.Decision(new Civilization.Goal("Come home from the Nether",
                List.of("Find the portal", "Walk through it"), 0, "Nobody else is here", ""), new NetherReturn(tasks));
    }

    /**
     * What an idle worker does in the End once the dragon is dead: dig some End stone and go home, after a minute without a
     * player in that whole dimension. Out on the far islands it waits, because the way out stands on the main one.
     */
    Civilization.Decision end(Agent agent, EntityPlayerMPFake p) {
        int now = p.level().getServer().getTickCount();
        boolean company = p.level().players().stream().anyMatch(other -> !(other instanceof EntityPlayerMPFake) && !other.isSpectator());
        int since = alone.computeIfAbsent(agent, a -> now);
        if (company || !EndStone.quiet(p) || Math.hypot(p.getX(), p.getZ()) > 128) {
            alone.put(agent, now);
            return null;
        }
        if (now - since < STAY) return null;
        alone.put(agent, now);
        return new Civilization.Decision(new Civilization.Goal("Come home from the End",
                List.of("Dig End stone", "Find the exit portal", "Step in"), 0, "Nobody else is here", ""), EndStone.home(p));
    }

    void home(Agent agent) { alone.remove(agent); }

    /** Three quick looks toward the horizon a second or so apart, in passing. Notes portals and surface lava. */
    static void glance(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        int tick = p.level().getServer().getTickCount(), turn = tick / Roster.SLOTS.size();
        if (tick % Roster.SLOTS.size() != Roster.SLOTS.indexOf(agent.slot()) || !p.isAlive() || !p.onGround()
                || p.isInLiquid() || p.level().dimension() == Level.END) return;
        for (int i = 0; i < 3; i++)
            Vista.look(p, tasks.portals, tasks.claims(), (turn * 3 + i) * 137.5F % 360, new float[]{0, 1.5F, 3, 6, 12}[(turn + i) % 5], null);
    }
}
