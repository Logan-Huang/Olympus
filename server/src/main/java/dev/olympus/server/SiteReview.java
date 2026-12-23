package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** One nonblocking vote over measured, locally feasible sites. No arbitrary positions from the model. */
final class SiteReview {
    enum Scope { COMMISSION, SETTLEMENT, TOWN }

    static List<String> styles(String style, int width, int depth, Scope scope) {
        var styles = new ArrayList<>(List.of(style));
        if (scope == Scope.COMMISSION) return List.copyOf(styles);
        if (StudioHouses.accepts(style, width, depth)) {
            for (var other : StudioHouses.STYLES) {
                if (other.equals(style)) continue;
                // Established streets can mirror their bay without changing the family.
                if (scope == Scope.SETTLEMENT || other.equals(style + "west") || style.equals(other + "west"))
                    styles.add(other);
            }
        } else if (scope == Scope.SETTLEMENT && Cottage.supported(style, width, depth)) {
            for (var other : List.of("medieval", "rustic", "nordic", "fantasy", "japanese"))
                if (!styles.contains(other)) styles.add(other);
        }
        return List.copyOf(styles);
    }

    record Plot(int east, int up, int south, List<String> rows, int overlap, int blocks, int effort) {}
    record Brief(int width, int depth, int turns, String wood, List<String> styles, String stage,
                 int earth, int boards, int stone, boolean district, List<Plot> plots, List<String> surroundings, Boolean portal,
                 SiteMaterials resources, String shell) {
        Brief(int width, int depth, int turns, String wood, List<String> styles, String stage,
              int earth, int boards, int stone, boolean district, List<Plot> plots, List<String> surroundings, Boolean portal) {
            this(width, depth, turns, wood, styles, stage, earth, boards, stone, district, plots, surroundings, portal, null, null);
        }
        Brief(int width, int depth, int turns, String wood, List<String> styles, String stage,
              int earth, int boards, int stone, boolean district, List<Plot> plots, List<String> surroundings) {
            this(width, depth, turns, wood, styles, stage, earth, boards, stone, district, plots, surroundings, null);
        }
        boolean accepts(Protocol.Design vote) {
            return vote.plot() != null && vote.plot() >= 0 && vote.plot() < plots.size() && vote.roof() == null
                    && (vote.portal() == null || portal != null)
                    && width == vote.width() && depth == vote.depth() && turns == vote.turns()
                    && wood.equals(vote.wood()) && styles.contains(vote.style());
        }
    }

    static Plot plot(int width, int depth, int inset, int east, int up, int south, GroundPlan.Plan plan) {
        var rows = new ArrayList<String>();
        for (int z = -3; z < depth; z++) {
            int margin = z == -3 ? inset : 0;
            var row = new StringBuilder("?".repeat(margin) + ".".repeat(width - 2 * margin) + "?".repeat(margin));
            for (var t : plan.tiles()) if (t.z() == z && t.x() >= 0 && t.x() < width)
                row.setCharAt(t.x(), switch (t.action()) {
                    case "cut" -> (char) ('0' + t.height());
                    case "fill" -> 'F';
                    case "timber" -> 'T';
                    default -> throw new IllegalArgumentException("Unknown grade");
                });
            rows.add(row.toString());
        }
        return new Plot(east, up, south, List.copyOf(rows),
                plan.overlap(), plan.planned(), plan.choice().cost());
    }

    private record Request(UUID requestId, UUID ownerId, String instruction, Consultation.Observation observation,
                           Brief site, StudioPalette.Choices palette) {}
    private final StudioPalette.Choices palette;
    private final ControllerLink link;
    private final Agent agent;
    private final UUID id = UUID.randomUUID();
    private final ControllerLink.Ticket ticket;
    private final Brief brief;
    private final long started = System.nanoTime();
    final int worker;
    private Boolean portal;

    /** The crew's answer to an offered portal, or null when nobody voted. */
    Boolean portal() { return portal; }

    private SiteReview(ControllerLink link, Agent agent, EntityPlayerMPFake player, int worker, Brief brief,
                       StudioPalette.Choices palette) {
        this.palette = palette;
        this.link = link;
        this.agent = agent;
        this.worker = worker;
        this.brief = brief;
        var view = new Consultation.Observation(link.world(), agent.id(), agent.alias(), player.getHealth(),
                player.getFoodData().getFoodLevel(), Map.of(), List.of(), List.of(), List.of(), List.of("design", "wait"), null);
        ticket = link.request(id, agent.id(), "architecture",
                new Request(id, Consultation.CONSOLE, "Review surveyed house site", view, brief, palette));
    }

    static SiteReview begin(ControllerLink link, Agent agent, EntityPlayerMPFake player, int worker,
                            SiteSurvey survey, String name, Scope scope, LiveSnapshot live, boolean portal) {
        if (AstraHouse.ENABLED || link == null || !link.ready()) return null;
        var d = survey.decision();
        String style = name.split(" ")[0].toLowerCase(Locale.ROOT);
        if (name.equals("Forest lodge")) style = "lodge";
        var plan = survey.plan();
        String door = plan.door().item();
        String wood = door.substring(0, door.length() - 5);
        int turns = List.of("north", "east", "south", "west").indexOf(d.facing());
        if (!HouseStyle.accepts(style, d.width(), d.depth(), wood, turns)) return null;
        var shell = SandHouse.shell(plan);
        var styles = shell == null || scope == Scope.COMMISSION ? styles(style, d.width(), d.depth(), scope) : SandHouse.STYLES;
        int earth = 0, boards = 0, stone = 0;
        boolean iron = false, diamond = false;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.is(Items.DIRT)) earth += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) boards += stack.getCount();
            if (stack.is(Items.COBBLESTONE) || stack.is(Items.COBBLED_DEEPSLATE)) stone += stack.getCount();
            iron |= stack.is(Items.IRON_PICKAXE) || stack.is(Items.IRON_INGOT);
            diamond |= stack.is(Items.DIAMOND_PICKAXE) || stack.is(Items.NETHERITE_PICKAXE);
        }
        var center = survey.origin().offset(plan.width() / 2, 0, plan.depth() / 2);
        var brief = new Brief(d.width(), d.depth(), turns, wood, styles,
                diamond ? "late" : iron || stone >= 32 ? "middle" : "early", earth, boards, stone,
                d.district(), survey.plots(), live.surroundings(center.getX(), center.getZ()), portal ? true : null,
                live.materials(center, List.of(player)), shell);
        try {
            return new SiteReview(link, agent, player, worker, brief,
                    scope != Scope.COMMISSION && StudioHouses.STYLES.contains(style)
                            && plan.blocks().stream().anyMatch(b -> StudioMasonry.finish(b.item()))
                            ? live.palette().choices() : null);
        } catch (IllegalStateException busy) {
            return null;
        }
    }

    boolean ready() {
        return ticket.reply() != null || !link.connected(ticket) || System.nanoTime() - started >= 30_000_000_000L;
    }

    void cancel() { ticket.finish(new Tasks.Completion(id, agent, "cancelled", "Survey interrupted")); }

    String resolve(SiteSurvey survey, String name) {
        if (link.connected(ticket) && System.nanoTime() - started < 30_000_000_000L
                && ticket.reply() instanceof Protocol.Proposal p && p.source().equals("chatgpt")
                && p.requestId().equals(id) && p.agentId().equals(agent.id()) && p.worldId().equals(link.world())
                && p.action() instanceof Protocol.Design vote && brief.accepts(vote)
                && (vote.finish() == null || palette != null && palette.allows(vote.finish()))) {
            var style = vote.style();
            boolean change = !style.equals(brief.styles().getFirst());
            if (survey.choose(vote.plot(), change || vote.finish() != null ? style : null, brief.wood(), vote.finish())) {
                portal = vote.portal();
                ticket.finish(new Tasks.Completion(id, agent, "succeeded", "Selected surveyed plot " + vote.plot()
                        + (Boolean.TRUE.equals(portal) ? " with a Nether portal beside the house" : "")));
                Olympus.LOG.info("event=site_review source=chatgpt plot={} options={} style={} stage={}",
                        vote.plot(), brief.plots().size(), style, brief.stage());
                if (brief.shell() != null) return SandHouse.name(style, brief.shell());
                return change ? Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house" : name;
            }
        }
        ticket.finish(new Tasks.Completion(id, agent, "failed", "No approved site vote"));
        Olympus.LOG.info("event=site_review source=survey options={}", brief.plots().size());
        return name;
    }
}
