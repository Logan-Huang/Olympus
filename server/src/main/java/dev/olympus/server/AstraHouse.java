package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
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
    /**
     * What Astra learns about one site, and the check of what comes back. The controller reads the fields. The judgement
     * behind them stays here, so an accepted design is one that the same crew can really supply.
     */
    static final class Survey {
        private final SiteMaterials resources;
        private final List<String> surroundings, materials, gatherable;
        private final Map<String,Integer> stock;
        private final int homes;
        private final boolean portal;
        private final List<MaterialAccess.Line> offer;
        private final transient MaterialAccess access;

        /** A fixed list without a crew behind it. */
        Survey(SiteMaterials resources, List<String> surroundings, List<String> materials,
               List<String> gatherable, Map<String,Integer> stock, int homes, boolean portal) {
            this.resources = resources;
            this.surroundings = surroundings;
            this.materials = List.copyOf(materials);
            this.gatherable = List.copyOf(gatherable);
            this.stock = Map.copyOf(stock);
            this.homes = homes;
            this.portal = portal;
            offer = null;
            access = null;
        }

        /** @param ground the surface blocks seen around the site, one for each column */
        Survey(Collection<String> ground, List<String> surroundings, MaterialAccess access, int homes, boolean portal) {
            this(ground, surroundings, access, null, homes, portal);
        }

        /** @param wood the one of which the crew can bring enough, null for whatever grows here */
        Survey(Collection<String> ground, List<String> surroundings, MaterialAccess access, String wood, int homes, boolean portal) {
            resources = SiteMaterials.count(ground).with(wood);
            this.surroundings = surroundings;
            this.access = access;
            this.homes = homes;
            this.portal = portal;
            offer = access.offer(false, MaterialGates.near(ground));
            materials = offer.stream().flatMap(line -> line.blocks().stream()).toList();
            gatherable = materials.stream().filter(block -> access.open(BlockFamilies.row(block).item())).toList();
            var held = new TreeMap<String,Integer>();
            for (var block : materials) {
                String item = BlockFamilies.row(block).item();
                int count = access.get(item).stock();
                if (count > 0) held.put(item, Math.min(4096, count));
            }
            stock = Collections.unmodifiableMap(held);
        }

        List<String> materials() { return materials; }
        SiteMaterials resources() { return resources; }
        List<MaterialAccess.Line> offer() { return offer; }
        int homes() { return homes; }
        boolean portal() { return portal; }

        /** The offer has something to put up whole walls with, not only a few pieces from a pack. */
        boolean builds() { return offer.stream().anyMatch(line -> line.limit() == null) || !stock.isEmpty(); }

        /** @param bill items, as the finished plan counts them */
        boolean covers(Map<String,Integer> bill) {
            if (access == null) return bill.entrySet().stream().allMatch(e -> materials.contains(e.getKey())
                    && (gatherable.contains(e.getKey()) || stock.getOrDefault(e.getKey(), 0) >= e.getValue()));
            var most = new HashMap<String,Integer>();
            for (var line : offer) for (var block : line.blocks())
                most.merge(BlockFamilies.row(block).item(), line.limit() == null ? Integer.MAX_VALUE : line.limit(), Math::max);
            return bill.entrySet().stream().allMatch(e -> most.getOrDefault(e.getKey(), 0) >= e.getValue()) && access.covers(bill);
        }
    }
    private record Request(UUID requestId, UUID ownerId, String instruction, Consultation.Observation observation,
                           Survey house, String problem) {}
    private final ControllerLink link;
    private final Agent agent;
    private final UUID id = UUID.randomUUID();
    private final ControllerLink.Ticket ticket;
    private final long start = System.nanoTime();
    final BlockPos center;
    /** Where the owner asked for it, and the middle of the plot once the size of the house is known. Null for the crew's own. */
    HousePlace place;
    BlockPos site;
    /** The search for it, while it goes on. */
    StudioSite.Look search;
    final Survey survey;
    final boolean expansion, ordered;
    final List<Agent> crew;
    private boolean closed;
    private int requests = 1;

    AstraHouse(ControllerLink link, List<Agent> crew, List<EntityPlayerMPFake> players, LiveSnapshot live,
               BlockPos center, int homes, boolean expansion, boolean ordered, boolean portal, String problem) {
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
                new Request(id, Consultation.CONSOLE, "Draw a survival house", view, survey, problem));
    }

    /** Null until the scouts have mapped the ground and something to build with is known. */
    static Survey survey(LiveSnapshot live, BlockPos center, List<EntityPlayerMPFake> players, int homes, boolean portal) {
        var ground = live.ground(center, players);
        var map = live.surroundings(center.getX(), center.getZ());
        var access = live.access(center, players);
        if (map == null || access == null || ground.isEmpty()) return null;
        var survey = new Survey(ground, map, access, live.wood(center), homes, portal);
        return survey.builds() ? survey : null;
    }

    // Five seconds beyond the shared controller budget for the entire design.
    static final long DRAWING_TIMEOUT_NS = java.util.concurrent.TimeUnit.SECONDS.toNanos(15 * 60 + 5);
    static final long STUDIO_TIMEOUT_NS = DRAWING_TIMEOUT_NS;

    Protocol.Drawing poll() {
        if (link.connected(ticket) && System.nanoTime() - start < DRAWING_TIMEOUT_NS) {
            var reply = ticket.reply();
            if (reply == null) return null;
            if (reply instanceof Protocol.Proposal vote && vote.source().equals("chatgpt")
                    && vote.requestId().equals(id) && vote.agentId().equals(agent.id()) && vote.worldId().equals(link.world())
                    && vote.action() instanceof Protocol.Drawing drawing) return drawing;
            if (reply instanceof Protocol.Proposal answer && answer.requestId().equals(id)
                    && answer.action() instanceof Protocol.Refused refused) {
                requests = Math.max(1, refused.tries());
                throw new IllegalStateException("Astra has no house drawing yet. " + refused.detail());
            }
        }
        throw new IllegalStateException("Astra did not return a valid house drawing");
    }

    /** Ticks until the crew asks again: 20 seconds for each request it has cost the owner's plan, doubled up to 16 times. */
    static int pause(int requests, int failures) { return 400 * requests << Math.min(4, failures); }
    int pause(int failures) { return pause(requests, failures); }

    void finish(String status, String reason) {
        if (!closed) ticket.finish(new Tasks.Completion(id, agent, status, reason));
        closed = true;
    }
}
