package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** One signed invitation shares a fixed meeting point, never ongoing player position. */
final class Rally {
    private final ServerPlayer requester;
    final BlockPos point;
    final Set<Agent> waiting = new LinkedHashSet<>();
    final LinkedHashMap<Agent, UUID> traveling = new LinkedHashMap<>();
    private final Set<Agent> arrived = new LinkedHashSet<>();
    private final int start;
    private int missed;
    private int lastArrival;

    Rally(ServerPlayer requester, int tick) {
        this.requester = requester;
        point = requester.blockPosition().immutable();
        start = tick;
    }

    boolean valid(ServerPlayer current, int tick) {
        return current == requester && current.isAlive() && !current.isSpectator()
                && current.level() == current.level().getServer().overworld()
                && Olympus.canRequest(current) && tick - start < 20 * 100;
    }

    void finish(Agent agent) {
        if (traveling.remove(agent) != null && !arrived.contains(agent)) missed++;
    }

    void closeInvites() {
        missed += waiting.size();
        waiting.clear();
    }

    boolean complete(int tick) {
        if (tick - start >= 600) {
            closeInvites();
        }
        return waiting.isEmpty() && (traveling.isEmpty()
                || arrived.containsAll(traveling.keySet()) && tick - lastArrival >= 20 * 15);
    }

    String status() {
        String names = traveling.keySet().stream().filter(a -> !arrived.contains(a))
                .map(Agent::alias).collect(java.util.stream.Collectors.joining(", "));
        return "Meeting at " + point.toShortString() + ". "
                + (names.isEmpty() ? "" : "On the way — " + names + ". ")
                + (arrived.isEmpty() ? "" : arrived.size() + " reached the spot. ")
                + (waiting.isEmpty() ? "" : waiting.size() + " busy or out of reach. I'll check again for up to 30s. ")
                + (missed == 0 ? "" : missed + " couldn't make it.");
    }

    Skill join(Agent agent, UUID id) {
        waiting.remove(agent);
        traveling.put(agent, id);
        return new Skill() {
            final Walk walk = new Walk(point, 4);
            boolean here;
            @Override public String skillName() { return "regroup"; }
            @Override public boolean loitering() { return here; }
            @Override public String detail() { return here ? "waiting at " + point.toShortString() : "regrouping, " + walk.detail(); }
            @Override public Outcome tick(EntityPlayerMPFake player) {
                if (here) {
                    if (player.position().distanceToSqr(Vec3.atBottomCenterOf(point)) > 36) return Outcome.FAILED;
                    return complete(player.level().getServer().getTickCount()) ? Outcome.SUCCESS : Outcome.RUNNING;
                }
                var outcome = walk.tick(player);
                if (outcome != Outcome.SUCCESS) return outcome;
                walk.stop(player);
                here = true;
                arrived.add(agent);
                lastArrival = player.level().getServer().getTickCount();
                return Outcome.RUNNING;
            }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake player) { return walk.yieldForRetreat(player); }
            @Override public void stop(EntityPlayerMPFake player) { walk.stop(player); }
        };
    }
}
