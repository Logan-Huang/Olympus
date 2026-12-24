package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** One architecture-only consultation. The server owns the site and never accepts world coordinates. */
final class AstraHouse {
    private static final String MODE = System.getenv("OLYMPUS_ASTRA_HOUSES");
    // Historical offline smoke scenarios exercise the original survival builders directly.
    // A regular server without the controller grant must wait, including a plain Gradle launch.
    static final boolean ENABLED = MODE != null || System.getProperty("olympus.test.phase") == null;
    static boolean waitingForGrant() { return ENABLED && !"1".equals(MODE); }
    static boolean authored(String name) { return name.matches("Astra-[0-9a-f-]{36}\\.schem"); }
    record Survey(SiteMaterials resources, List<String> surroundings, List<String> materials,
                  List<String> gatherable, Map<String,Integer> stock, int homes, boolean portal) {
        boolean covers(Map<String,Integer> bill) {
            return bill.entrySet().stream().allMatch(e -> materials.contains(e.getKey())
                    && (gatherable.contains(e.getKey()) || stock.getOrDefault(e.getKey(), 0) >= e.getValue()));
        }
    }
    private record Request(UUID requestId, UUID ownerId, String instruction, Consultation.Observation observation,
                           Survey house) {}
    private final ControllerLink link;
    private final Agent agent;
    private final UUID id = UUID.randomUUID();
    private final ControllerLink.Ticket ticket;
    private final long start = System.nanoTime();
    final BlockPos center;
    final Survey survey;
    final boolean expansion, ordered;
    final List<Agent> crew;
    private boolean closed;

    static List<String> materials(SiteMaterials r, Map<String,Integer> stock) {
        var options = new LinkedHashSet<String>();
        if (r.sand() > 0) options.add("sandstone");
        if (r.redSand() > 0) options.add("red_sandstone");
        if (r.rock() > 0) options.add("cobblestone");
        if (r.timber() != null) {
            options.add(r.timber() + "_log");
            options.add(r.timber() + "_planks");
            options.add(r.timber() + "_slab");
            options.add(r.timber() + "_fence");
            options.addAll(List.of("crafting_table", "chest"));
        }
        if (r.sand() + r.redSand() > 0 && r.rock() > 0) options.addAll(List.of("glass", "glass_pane"));
        if (r.rock() > 0) options.add("furnace");
        options.addAll(stock.keySet());
        return options.stream().filter(s -> AstraDrawing.MATERIAL.matcher(s).matches()).limit(32).toList();
    }

    AstraHouse(ControllerLink link, List<Agent> crew, List<EntityPlayerMPFake> players, LiveSnapshot live,
               BlockPos center, int homes, boolean expansion, boolean ordered, boolean portal) {
        this.center = center;
        this.expansion = expansion;
        this.ordered = ordered;
        this.link = link;
        this.crew = List.copyOf(crew);
        this.agent = crew.getFirst();
        if (link == null || !link.ready()) throw new IllegalStateException("Waiting for the Astra controller");
        survey = survey(live, center, players, homes, portal);
        if (survey == null) throw new IllegalStateException("Waiting for scouts to map local building materials");
        var p = players.getFirst();
        var view = new Consultation.Observation(link.world(), agent.id(), agent.alias(), p.getHealth(),
                p.getFoodData().getFoodLevel(), Map.of(), List.of(), List.of(), List.of(), List.of("design", "wait"), null);
        ticket = link.request(id, agent.id(), "architecture",
                new Request(id, Consultation.CONSOLE, "Draw a survival house", view, survey));
    }

    static Survey survey(LiveSnapshot live, BlockPos center, List<EntityPlayerMPFake> players, int homes, boolean portal) {
        var resources = live.materials(center, players);
        var stock = new TreeMap<String,Integer>();
        for (var player : players) for (var item : MenuActions.inventory(player))
            if (AstraDrawing.MATERIAL.matcher(item.id()).matches())
                stock.merge(item.id(), item.count(), (a,b) -> Math.min(4096, a + b));
        var materials = materials(resources, stock);
        var map = live.surroundings(center.getX(), center.getZ());
        if (map == null || materials.isEmpty() || resources.columns() == 0) return null;
        return new Survey(resources, map, materials, materials(resources, Map.of()), Map.copyOf(stock), homes, portal);
    }

    // The controller bounds the entire drawing job, including queue time, at 110 seconds.
    static final long DRAWING_TIMEOUT_NS = 115_000_000_000L;

    Protocol.Drawing poll() {
        if (link.connected(ticket) && System.nanoTime() - start < DRAWING_TIMEOUT_NS) {
            var reply = ticket.reply();
            if (reply == null) return null;
            if (reply instanceof Protocol.Proposal vote && vote.source().equals("chatgpt")
                    && vote.requestId().equals(id) && vote.agentId().equals(agent.id()) && vote.worldId().equals(link.world())
                    && vote.action() instanceof Protocol.Drawing drawing) return drawing;
        }
        throw new IllegalStateException("Astra did not return a valid house drawing");
    }

    void finish(String status, String reason) {
        if (!closed) ticket.finish(new Tasks.Completion(id, agent, status, reason));
        closed = true;
    }
}
