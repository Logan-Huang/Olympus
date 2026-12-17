package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A project's deliberations are bounded by its lifetime. Only measured progress can generate a report. */
final class CrewReports {
    private record Source(int worker, BlockPos location, int tick) {}
    private final Map<Integer, Source> harvests = new HashMap<>();
    private final MinecraftServer server;
    private final LiveSnapshot live;
    private final List<Agent> crew;
    private final UUID owner;
    private int nextChat;
    private int messages;

    CrewReports(MinecraftServer server, LiveSnapshot live, List<Agent> crew, UUID owner) {
        this.server = server;
        this.live = live;
        this.crew = List.copyOf(crew);
        this.owner = owner;
    }

    void site(int index, BlockPos site) {
        report(index, "I found level ground at " + site.toShortString() + ". Let's bring the supplies here.");
    }

    void harvested(int index, BlockPos position) {
        harvests.put(index, new Source(index, position.immutable(), server.getTickCount()));
        report(index, "I collected wood near " + position.toShortString() + ". I'll make the planks now.");
    }

    BlockPos suggestion(int index, BlockPos position) {
        return harvests.values().stream().filter(source -> source.worker() != index
                        && source.tick() + 3600 >= server.getTickCount()
                        && !source.location().closerThan(position, 5) && source.location().closerThan(position, 128))
                .min(Comparator.comparingDouble(source -> position.distSqr(source.location()))).map(source -> {
                    report(index, "I'll look for wood near " + crew.get(source.worker()).alias() + "'s last harvest.");
                    return source.location();
                }).orElse(null);
    }

    void cover(int responsible, int stalled) {
        report(responsible, crew.get(stalled).alias() + ", I'll gather the extra boards and cover your wall.");
    }

    void ready(int index, boolean light) {
        report(index, "We have the materials for the shelter" + (light ? " and a torch." : ". We'll need lighting later."));
    }

    private void report(int index, String message) {
        int tick = server.getTickCount();
        if (tick < nextChat || messages >= 5) return;
        nextChat = tick + 160;
        messages++;
        var agent = crew.get(index);
        live.event(agent, message, "crew");
        var text = Component.literal("[" + agent.profileName() + "] " + message);
        Olympus.LOG.info("event=crew_report agent={} text={}", agent.alias(), message);
        // Server system messages never re-enter the signed chat handler.
        for (var human : server.getPlayerList().getPlayers()) {
            if (owner != null && owner.equals(human.getUUID())) human.sendSystemMessage(text);
            else if (owner == null && Olympus.authorized(human)) {
                var player = server.getPlayerList().getPlayer(agent.id());
                if (player != null && player.level() == human.level() && player.distanceToSqr(human) <= 32 * 32) {
                    human.sendSystemMessage(text);
                }
            }
        }
    }
}
