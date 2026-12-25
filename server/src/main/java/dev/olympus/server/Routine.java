package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The evening. Sleep is a group decision ({@link NightPlan}): agents lie down only when vanilla will
 * actually skip the night under the real {@code playersSleepingPercentage} rule, counting every online
 * player in the Overworld. When the night cannot pass, every free agent takes a useful night job near home
 * instead. Agents on night work, combat, emergencies, meals, expeditions or other jobs are never
 * pulled away, except that surface mining pauses when the owner goes to bed and its sleep is needed.
 * Acts only for agents that choose their own work. Never changes a gamerule.
 */
final class Routine {
    static final int DUSK = NightPlan.DUSK, BEDTIME = NightPlan.BEDTIME;
    private static final int ROUND = 40;
    private static final int REACH = 64;

    /** The vanilla rest counter phantoms read. Zero right after sleeping. */
    static int sinceRest(ServerPlayer player) { return player.getStats().getValue(Stats.CUSTOM, Stats.TIME_SINCE_REST); }

    private record Member(Agent agent, EntityPlayerMPFake player) {}

    private final MinecraftServer server;
    private final Tasks tasks;
    private final Initiative initiative;
    private final Reflexes reflexes;
    private final Map<Agent, UUID> ours = new HashMap<>();
    private final Set<Agent> resting = new HashSet<>();
    private final Map<Agent, BlockPos> beds = new HashMap<>();
    private final Map<BlockPos, Integer> refused = new HashMap<>();
    private final Map<Agent, Integer> resume = new HashMap<>();
    private final Map<Agent, Integer> idleSince = new HashMap<>();
    private final Map<Agent, Integer> shifts = new HashMap<>();
    private final Map<Agent, NightPlan.Reason> reasons = new HashMap<>();
    private final Set<Agent> held = new HashSet<>();
    /** When each resident last stood watch, so that everybody has a turn. */
    private final Map<Agent, Integer> watched = new HashMap<>();
    private int beat;
    private int lastRound = Integer.MIN_VALUE / 2, planSince = -1, sleepable = -1, giveUpUntil, doubts;
    private long night = Long.MIN_VALUE;
    private boolean enabled = true;

    Routine(MinecraftServer server, Tasks tasks, Initiative initiative, Reflexes reflexes) {
        this.server = server;
        this.tasks = tasks;
        this.initiative = initiative;
        this.reflexes = reflexes;
    }

    void forget(Agent agent) {
        ours.remove(agent);
        resting.remove(agent);
        beds.remove(agent);
        resume.remove(agent);
        idleSince.remove(agent);
        reasons.remove(agent);
        held.remove(agent);
        watched.remove(agent);
    }

    /** On a night job of ours. Any real work, chosen or ordered, replaces it at once. */
    boolean onShift(Agent agent) {
        var id = ours.get(agent);
        return id != null && tasks.current(agent, id) && !(tasks.job(agent) instanceof Bedtime);
    }

    /** Agents waiting for bed or for their own start in the morning take no new personal decisions. */
    boolean holding(Agent agent) { return held.contains(agent); }

    /** True when this agent is deliberately staying up tonight, for example on a phantom order. */
    boolean staysUp(Agent agent, EntityPlayerMPFake player, boolean engaged) {
        return reason(agent, player, engaged) != NightPlan.Reason.FREE;
    }

    /** One bounded round of evening decisions. Runs on the server thread with the other decisions. */
    void tick(int tick, List<Agent> crew, java.util.function.Function<Agent, EntityPlayerMPFake> online,
              Predicate<Agent> engaged) {
        if (!enabled || tick - lastRound < ROUND) return;
        lastRound = tick;
        try {
            round(tick, crew, online, engaged);
        } catch (RuntimeException failure) {
            enabled = false;
            held.clear();
            Olympus.LOG.error("event=routine_suspended", failure);
        }
    }

    private void round(int tick, List<Agent> crew, java.util.function.Function<Agent, EntityPlayerMPFake> online,
                       Predicate<Agent> engaged) {
        var level = server.overworld();
        long clock = level.getOverworldClockTime();
        long dayTime = Math.floorMod(clock, 24000L);
        long key = Math.floorDiv(clock - 6000, 24000L);
        if (key != night) {
            night = key;
            shifts.clear();
            refused.clear();
            beds.clear();
            planSince = -1;
            giveUpUntil = 0;
        }
        refused.values().removeIf(until -> until <= tick);
        var members = new ArrayList<Member>();
        for (var agent : crew) {
            var player = online.apply(agent);
            ours.computeIfPresent(agent, (a, id) -> tasks.current(a, id) ? id : null);
            if (player != null && player.isAlive() && player.level() == level) members.add(new Member(agent, player));
        }
        held.clear();
        if (!NightPlan.evening(dayTime)) {
            morning(dayTime, members);
            planSince = sleepable = -1;
            return;
        }
        resting.clear();
        // Count the Overworld as vanilla does. Every awake person or agent is one more player to wait for.
        int players = 0, humansAsleep = 0, agentsAsleep = 0, free = 0;
        var pausable = new ArrayList<Member>();
        var sleepers = new ArrayList<Member>();
        for (var p : level.players()) {
            if (p.isSpectator()) continue;
            players++;
            if (p.isSleeping() && members.stream().noneMatch(m -> m.player() == p)) humansAsleep++;
        }
        assignBeds(members);
        for (var m : members) {
            var reason = reason(m.agent(), m.player(), engaged.test(m.agent()));
            reasons.put(m.agent(), reason);
            if (m.player().isSleeping()) {
                agentsAsleep++;
                continue;
            }
            boolean bed = beds.containsKey(m.agent()) && initiative.independent(m.agent());
            if (reason == NightPlan.Reason.FREE && bed) {
                free++;
                sleepers.add(m);
            } else if (reason == NightPlan.Reason.MINING && bed && tasks.job(m.agent()) instanceof Quarry) {
                pausable.add(m);
            }
        }
        boolean personInBed = humansAsleep > 0;
        int percentage = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.PLAYERS_SLEEPING_PERCENTAGE);
        var census = new NightPlan.Census(players, humansAsleep, agentsAsleep, free, pausable.size());
        int missing = tick < giveUpUntil ? -1 : NightPlan.shortfall(census, percentage, personInBed);
        boolean bedtime = dayTime >= BEDTIME || personInBed;
        if (missing >= 0) {
            doubts = 0;
            if (planSince < 0) {
                planSince = tick;
                Olympus.LOG.info("event=routine plan=sleep players={} needed={} people_in_bed={} free={} pausing={}",
                        players, NightPlan.needed(players, percentage), humansAsleep, free, missing);
            }
            // A plan that has not let the night pass for a long while is abandoned for a time.
            if (BedRule.CAN_SLEEP_WHEN_DARK.canSleep(level) && sleepable < 0) sleepable = tick;
            if (sleepable >= 0 && tick - sleepable > 2400) {
                abandon(tick, members, "the night didn't pass");
                giveUpUntil = tick + 2400;
                return;
            }
            pausable.sort(java.util.Comparator.comparingDouble(m -> m.player().blockPosition().distSqr(beds.get(m.agent()))));
            for (int i = 0; i < missing; i++) sleepers.add(pausable.get(i));
            if (bedtime) for (var m : sleepers) {
                held.add(m.agent());
                toBed(tick, m);
            }
            return;
        }
        // One agent between beds or a moment of doubt is not a reason to wake everyone. Wait a round.
        if (planSince >= 0 && ++doubts < 3) return;
        if (planSince >= 0) abandon(tick, members, players + " players, " + NightPlan.needed(players, percentage) + " needed");
        nightShift(tick, dayTime, members, engaged);
    }

    private NightPlan.Reason reason(Agent agent, EntityPlayerMPFake player, boolean engaged) {
        if (!reflexes.state(agent).isEmpty()) return NightPlan.Reason.REFLEX;
        var job = tasks.job(agent);
        boolean mine = ours.containsKey(agent) && tasks.current(agent, ours.get(agent));
        boolean idle = job == null || mine;
        boolean night = !mine && (job instanceof NightWork || job != null && NightPlan.nightJob(job.skillName()));
        return NightPlan.staysUp(new NightPlan.Activity(false, job instanceof NightWork work && !mine && work.sleepless(), night,
                !mine && (job instanceof Quarry || job instanceof NetherMine),
                idle && (CaveAscent.minePassage(player) || CaveAscent.underBank(player)),
                initiative.onExpedition(agent), engaged, !idle));
    }

    /** Pair each agent with the nearest bed the crew has seen, one agent per bed. */
    private void assignBeds(List<Member> members) {
        var taken = new HashSet<BlockPos>();
        beds.entrySet().removeIf(entry -> refused.containsKey(entry.getValue())
                || members.stream().noneMatch(m -> m.agent().equals(entry.getKey())));
        taken.addAll(beds.values());
        for (var m : members) {
            if (beds.containsKey(m.agent()) || !initiative.independent(m.agent())) continue;
            // Prefer the bed nearest the agent's own home, like anyone heading back to their room.
            var home = home(m.agent(), m.player());
            var anchor = home == null ? m.player().blockPosition() : home;
            tasks.claims().vision.beds(m.player(), REACH).stream()
                    .filter(bed -> !taken.contains(bed) && !refused.containsKey(bed)
                            && Math.abs(bed.getY() - m.player().getBlockY()) <= 10)
                    .min(java.util.Comparator.comparingDouble(anchor::distSqr))
                    .ifPresent(bed -> {
                        beds.put(m.agent(), bed);
                        taken.add(bed);
                    });
        }
    }

    private void toBed(int tick, Member m) {
        var agent = m.agent();
        var job = tasks.job(agent);
        if (job instanceof Bedtime) return;
        if (job instanceof Quarry quarry) {
            resume.put(agent, quarry.remaining());
            Olympus.LOG.info("event=routine agent={} paused=quarry remaining={}", agent.alias(), quarry.remaining());
        }
        if (job != null) tasks.cancel(agent, m.player());
        var bed = beds.get(agent);
        var trip = new Bedtime(tasks.claims(), bed, agent.id().getMostSignificantBits() + tick);
        var id = UUID.randomUUID();
        ours.put(agent, id);
        Olympus.LOG.info("event=routine agent={} phase=bed bed={}", agent.alias(), bed.toShortString());
        tasks.start(agent, m.player(), id, trip, result -> {
            ours.remove(agent, id);
            if (result.status().equals("succeeded")) resting.add(agent);
            else if (!result.status().equals("cancelled")) {
                // Someone else's bed stays off the list for a while. Other trouble earns a short pause.
                boolean taken = result.detail().contains("occupied") || result.detail().contains("taken");
                refused.put(bed, server.getTickCount() + (taken ? 1200 : 200));
                beds.remove(agent, bed);
            }
            Olympus.LOG.info("event=routine agent={} phase=bed status={} detail={}", agent.alias(), result.status(), result.detail());
        });
    }

    /** Everyone who went to bed gets up again. */
    private void abandon(int tick, List<Member> members, String why) {
        planSince = -1;
        sleepable = -1;
        doubts = 0;
        Olympus.LOG.info("event=routine plan=awake reason=\"{}\"", why);
        for (var m : members) {
            if (tasks.job(m.agent()) instanceof Bedtime) tasks.cancel(m.agent(), m.player());
        }
    }

    /** Nobody sleeps tonight, so nobody stands around: give each free agent a job near home. */
    private void nightShift(int tick, long dayTime, List<Member> members, Predicate<Agent> engaged) {
        long posted = members.stream().filter(m -> tasks.job(m.agent()) instanceof WatchRound).count();
        int wanted = NightPlan.watch(members.size());
        // Whoever has waited longest for a turn is asked first.
        if (posted < wanted) members.sort(java.util.Comparator.comparingInt(m -> watched.getOrDefault(m.agent(), Integer.MIN_VALUE)));
        for (var m : members) {
            var agent = m.agent();
            var player = m.player();
            if (!initiative.independent(agent) || tasks.busy(agent) || engaged.test(agent)
                    || !reflexes.state(agent).isEmpty() || !player.onGround()
                    || dayTime < DUSK + Persona.of(agent).bedtime()) {
                if (tasks.busy(agent)) idleSince.remove(agent);
                continue;
            }
            // Give the usual decisions the first chance to find real work.
            int since = idleSince.computeIfAbsent(agent, a -> tick);
            if (tick - since < 80) continue;
            var home = home(agent, player);
            if (home == null || home.distSqr(player.blockPosition()) > 96 * 96) continue;
            Skill job = posted < wanted ? watch(agent, player, tick) : null;
            if (job != null) posted++;
            else job = shift(agent, player, home, tick);
            if (job == null) continue;
            var id = UUID.randomUUID();
            ours.put(agent, id);
            idleSince.remove(agent);
            String kind = job.skillName();
            Olympus.LOG.info("event=routine agent={} phase=night job={}", agent.alias(), kind);
            tasks.start(agent, player, id, job, result -> {
                ours.remove(agent, id);
                // Real work taking over is not a failed shift.
                if (result.status().equals("failed") && !kind.equals("watch")) shifts.merge(agent, kind.equals("quarry") ? 1 : 2, Integer::sum);
            });
        }
    }

    /** A turn on the watch for somebody fit to meet a creeper. Each turn goes on where the last one ended. */
    private Skill watch(Agent agent, EntityPlayerMPFake player, int tick) {
        if (!Combat.sentry(player)) return null;
        var ring = tasks.claims().precinct().ring(player.level(), player.position());
        if (ring.isEmpty()) return null;
        watched.put(agent, tick);
        beat += WatchRound.STOPS;
        return new WatchRound(tasks.claims(), tasks.settlement.completed(), ring, beat);
    }

    /** Role first: guards patrol, miners mine, anyone carrying torches lights the dark. */
    private Skill shift(Agent agent, EntityPlayerMPFake player, BlockPos home, int tick) {
        int failed = shifts.getOrDefault(agent, 0);
        long seed = agent.id().getLeastSignificantBits() ^ tick;
        if (player.getInventory().countItem(Items.TORCH) > 0 && failed < 4) {
            var spot = darkSpot(player, home, seed);
            if (spot != null) return new Place(tasks.claims(), "torch", spot);
        }
        if (Civilization.miner(agent) && !agent.slot().equals("Hephaestus") && (failed & 1) == 0
                && player.getInventory().getNonEquipmentItems().stream().anyMatch(s -> s.is(ItemTags.PICKAXES))) {
            var quarry = tasks.quarry(8);
            if (quarry.supplied(player, 8)) return quarry;
        }
        boolean guard = agent.slot().equals("Ares") || agent.slot().equals("Artemis");
        return new Patrol(home, guard ? 14 : 8, guard ? 4 : 2, seed);
    }

    /** A visible, unlit floor spot near home. Light levels are what the agent sees around it. */
    private static BlockPos darkSpot(EntityPlayerMPFake player, BlockPos home, long seed) {
        var level = player.level();
        var random = new java.util.SplittableRandom(seed);
        for (int i = 0; i < 12; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int reach = 3 + random.nextInt(6);
            var spot = BlockPos.containing(player.getX() + Math.cos(angle) * reach, player.getY(), player.getZ() + Math.sin(angle) * reach);
            if (spot.distSqr(home) > 14 * 14) continue;
            var floor = spot.below();
            if (!level.getBlockState(spot).isAir() || !level.getBlockState(floor).isFaceSturdy(level, floor, net.minecraft.core.Direction.UP)
                    || level.getBrightness(LightLayer.BLOCK, spot) >= 6 || !Protection.permits(player, spot)
                    || !Sight.sees(player, floor)) continue;
            return spot;
        }
        return null;
    }

    private BlockPos home(Agent agent, EntityPlayerMPFake player) {
        var home = initiative.home(agent);
        if (home != null && home.dimension().equals(player.level().dimension().identifier().toString())) return home.position();
        var built = tasks.settlement.completed();
        if (built.isEmpty()) return null;
        var house = built.getFirst();
        return new BlockPos(house.x() + house.width() / 2, house.y(), house.z() + house.depth() / 2);
    }

    /** After a night's sleep each agent starts at its own pace, and a paused order resumes. */
    private void morning(long dayTime, List<Member> members) {
        idleSince.clear();
        for (var m : members) {
            var agent = m.agent();
            var persona = Persona.of(agent);
            if (resting.contains(agent) && dayTime < persona.wake() && dayTime < DUSK) {
                held.add(agent);
                continue;
            }
            resting.remove(agent);
            Integer owed = resume.remove(agent);
            if (owed != null && owed > 0 && !tasks.busy(agent) && reflexes.state(agent).isEmpty()) {
                Olympus.LOG.info("event=routine agent={} resumed=quarry remaining={}", agent.alias(), owed);
                tasks.start(agent, m.player(), UUID.randomUUID(), tasks.quarry(owed).part(), ignored -> {});
            }
        }
    }
}
