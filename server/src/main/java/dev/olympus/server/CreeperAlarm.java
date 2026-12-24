package dev.olympus.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the crew calls out to each other about creepers near its buildings, and who goes to meet each of them. A sighting is
 * something one resident has in plain view, passed on with the place where it was seen. Nobody learns where a creeper went
 * after that. The best equipped free resident takes it, one for each creeper, and the others know that they need not.
 */
final class CreeperAlarm {
    /** A creeper this near to a building is met. In a thunderstorm, or when it is charged already, twice as far out. */
    static final double CARE = 24;
    /** How far a resident goes for one that somebody else has seen. */
    static final double REACH = 40;
    /** A sighting is worth walking to for eight seconds. */
    static final int FRESH = 160;
    private static final int LIMIT = 32, RAYS = 4, ROUND = 10;
    /** This near to a wall one more resident goes who has nothing else to do. */
    private static final double URGENT = 10;

    record Sight(int id, Vec3 at, long tick, boolean charged, String by) {}
    /** One resident who could go. {@code fit} is 0 for nobody to send, see {@link #fit}. */
    record Hand(UUID who, String name, Vec3 at, double fit, boolean bow, boolean busy, long until) {}
    /** A creeper to be met: where it is and how near the closest building. */
    record Threat(int id, Vec3 at, double wall, boolean charged) {}

    private final Map<Integer, Sight> sights = new LinkedHashMap<>();
    private final Map<UUID, Hand> hands = new HashMap<>();
    private final Map<UUID, Integer> duty = new HashMap<>();
    private final Map<UUID, Long> resting = new HashMap<>();
    private long assigned = Long.MIN_VALUE;

    /** A look round, twice a second for each resident. */
    void look(Player p, double range) {
        var level = p.level();
        if (!home(level)) return;
        long now = level.getGameTime();
        var seen = new ArrayList<Creeper>();
        level.getEntities(EntityTypes.CREEPER, p.getBoundingBox().inflate(range, 12, range), c -> c.isAlive() && wild(c)
                && !c.isInvisibleTo(p) && c.distanceToSqr(p) <= range * range, seen, 12);
        seen.sort(Comparator.comparingDouble(p::distanceToSqr));
        var here = new java.util.HashSet<Integer>();
        int rays = 0;
        for (var c : seen) {
            if (++rays > RAYS) break;
            if (!p.hasLineOfSight(c)) continue;
            here.add(c.getId());
            if (sights.size() < LIMIT || sights.containsKey(c.getId()))
                sights.put(c.getId(), new Sight(c.getId(), c.position(), now, c.isPowered(), p.getScoreboardName()));
        }
        // Whoever stands where one was called out and sees none there takes the call back.
        sights.values().removeIf(s -> now - s.tick() > FRESH || now < s.tick()
                || !here.contains(s.id()) && now - s.tick() > 20 && s.at().distanceToSqr(p.position()) < 8 * 8);
    }

    /** Somebody's named, led or kept creeper is none of the crew's business. */
    static boolean wild(Creeper c) {
        return c.getClass() == Creeper.class && !c.hasCustomName() && !c.isLeashed() && !c.isPersistenceRequired() && !c.isPassenger() && !c.isVehicle();
    }

    /** All of this is about the Overworld, where the houses stand. Somebody in the Nether neither calls nor goes. */
    static boolean home(net.minecraft.world.level.Level level) { return level.dimension() == net.minecraft.world.level.Level.OVERWORLD; }

    /** Null takes the offer back. */
    void report(UUID who, Hand hand) {
        if (hand == null) forget(who);
        else hands.put(who, hand);
    }

    void forget(UUID who) {
        hands.remove(who);
        duty.remove(who);
    }

    /** The creeper this resident goes to meet, or null. */
    Sight duty(ServerLevel level, UUID who, Precinct precinct) {
        if (!home(level)) return null;
        assign(level, precinct);
        var id = duty.get(who);
        return id == null ? null : sights.get(id);
    }

    /** True when somebody else goes to meet this one. */
    boolean taken(int id, UUID who) {
        for (var e : duty.entrySet()) if (e.getValue() == id && !e.getKey().equals(who)) return true;
        return false;
    }

    boolean on(int id, UUID who) { return duty.getOrDefault(who, -1) == id; }

    /** No way there. Somebody else may have better luck, this one stays out of it for a while. */
    void decline(UUID who, long until) {
        hands.remove(who);
        duty.remove(who);
        resting.put(who, until);
    }

    private void assign(ServerLevel level, Precinct precinct) {
        long now = level.getGameTime();
        if (assigned != Long.MIN_VALUE && now >= assigned && now - assigned < ROUND) return;
        assigned = now;
        resting.values().removeIf(until -> until <= now);
        hands.values().removeIf(h -> h.until() < now || resting.containsKey(h.who()));
        var threats = new ArrayList<Threat>();
        for (var s : sights.values()) {
            if (now - s.tick() > FRESH) continue;
            double wall = precinct.distance(level, s.at());
            if (wall <= CARE * (s.charged() || level.isThundering() ? 2 : 1)) threats.add(new Threat(s.id(), s.at(), wall, s.charged()));
        }
        var next = assign(threats, List.copyOf(hands.values()), duty);
        for (var e : next.entrySet()) if (!e.getValue().equals(duty.get(e.getKey()))) {
            var s = sights.get(e.getValue());
            Olympus.LOG.info("event=creeper_duty agent={} creeper={} at={} seenBy={} threats={}", hands.get(e.getKey()).name(), e.getValue(),
                    net.minecraft.core.BlockPos.containing(s.at()).toShortString(), s.by(), threats.size());
        }
        duty.clear();
        duty.putAll(next);
    }

    // ---- Who goes. Plain arithmetic ----

    /** The nearest to a building first. Each gets the best placed resident who has none yet, and one close to the walls a second one at leisure. */
    static Map<UUID, Integer> assign(List<Threat> threats, List<Hand> hands, Map<UUID, Integer> before) {
        var sent = new HashMap<UUID, Integer>();
        send(threats, hands, before, sent);
        send(threats.stream().filter(t -> t.wall() <= URGENT && sent.containsValue(t.id())).toList(), hands.stream().filter(h -> !h.busy()).toList(), before, sent);
        return sent;
    }

    private static void send(List<Threat> threats, List<Hand> hands, Map<UUID, Integer> before, Map<UUID, Integer> sent) {
        threats.stream().sorted(Comparator.comparingDouble(Threat::wall).thenComparingInt(Threat::id)).forEach(threat -> {
            Hand best = null;
            double least = Double.MAX_VALUE;
            for (var hand : hands) {
                if (sent.containsKey(hand.who())) continue;
                double cost = cost(threat, hand, before.getOrDefault(hand.who(), -1) == threat.id());
                if (cost < least || cost == least && best != null && hand.who().compareTo(best.who()) < 0) {
                    least = cost;
                    best = hand;
                }
            }
            if (best != null) sent.put(best.who(), threat.id());
        });
    }

    /** Lower goes first. Infinite for somebody who should not go at all. */
    static double cost(Threat threat, Hand hand, boolean going) {
        double way = hand.at().distanceTo(threat.at());
        if (hand.fit() <= 0 || way > REACH || Math.abs(hand.at().y - threat.at().y) > 10 || threat.charged() && !hand.bow()) return Double.MAX_VALUE;
        return way + (hand.busy() ? 10 : 0) - 8 * hand.fit() - (going ? 12 : 0);
    }

    /**
     * How well equipped somebody is to meet a creeper: 0 for not at all, 1 for a weapon and good health, more with a sword
     * that kills in few blows, with arrows, armor and a shield.
     */
    static double fit(double damage, boolean bow, boolean shield, int armor, double health, int food) {
        if (health <= 12 || food < 8 || damage < 4 && !bow) return 0;
        return 1 + (damage >= 6 ? 0.4 : 0) + (bow ? 0.8 : 0) + (shield ? 0.2 : 0) + Math.min(armor, 20) / 40.0;
    }
}
