package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A model can prioritize measured groups, never supply actions, world coordinates or commands. */
final class DistrictReview {
    record Home(int east, int up, int south) {}
    record Candidate(int group, String kind, int east, int up, int south, int endEast, int endSouth, int effort) {}
    record Brief(String stage, String wood, int boards, int stone, String focus,
                 List<String> surroundings, List<Home> homes, List<Candidate> candidates) {}
    private record Request(UUID requestId, UUID ownerId, String instruction, Consultation.Observation observation,
                           Brief district) {}
    private final UUID id = UUID.randomUUID();
    private final ControllerLink link;
    private final ControllerLink.Ticket ticket;
    final Agent agent;
    final DistrictLayout layout;
    final UUID owner;
    final String wood;
    private final long started = System.nanoTime();

    DistrictReview(ControllerLink link, Agent agent, EntityPlayerMPFake player, UUID owner,
                   DistrictLayout layout, LiveSnapshot live, List<EntityPlayerMPFake> residents) {
        if (link == null || !link.ready()) throw new IllegalStateException("Connect Astra in AI providers to design town projects.");
        this.link = link;
        this.owner = owner;
        this.agent = agent;
        this.layout = layout;
        int boards = 0, stone = 0;
        boolean iron = false, diamond = false;
        var timber = new java.util.TreeMap<String,Integer>();
        for (var p : residents) for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.is(ItemTags.PLANKS) || stack.is(ItemTags.LOGS)) {
                String key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
                String species = key.replaceFirst("_(log|planks|stem)$","");
                if (CraftPlan.woods().contains(species)) timber.merge(species,stack.getCount(),Integer::sum);
                if (stack.is(ItemTags.PLANKS)) boards += stack.getCount();
            }
            if (stack.is(Items.COBBLESTONE)) stone += stack.getCount();
            iron |= stack.is(Items.IRON_INGOT) || stack.is(Items.IRON_PICKAXE);
            diamond |= stack.is(Items.DIAMOND_PICKAXE) || stack.is(Items.NETHERITE_PICKAXE);
        }
        wood = timber.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("oak");
        var origin = layout.origin;
        var homes = layout.homes.stream().map(h -> new Home(h.doorX()-origin.getX(),h.y()-origin.getY(),
                h.doorZ()-origin.getZ())).toList();
        var candidates = layout.rows.stream().map(row -> new Candidate(row.group(), row.kind(),
                row.start().getX()-origin.getX(), row.start().getY()-origin.getY(), row.start().getZ()-origin.getZ(),
                row.end().getX()-origin.getX(), row.end().getZ()-origin.getZ(),row.plan().steps().size())).toList();
        var brief = new Brief(diamond ? "late" : iron || stone >= 32 ? "middle" : "early", wood, Math.min(4096,boards),
                Math.min(4096,stone), layout.focus,live.surroundings(origin.getX(),origin.getZ()),homes,candidates);
        var view = new Consultation.Observation(link.world(),agent.id(),agent.alias(),player.getHealth(),
                player.getFoodData().getFoodLevel(),Map.of(),List.of(),List.of(),List.of(),List.of("design","wait"),null);
        ticket = link.request(id,agent.id(),"architecture",new Request(id,Consultation.CONSOLE,"Review surveyed district",view,brief));
    }

    private boolean current() { return link.connected(ticket) && System.nanoTime()-started < 45_000_000_000L; }
    boolean ready() { return ticket.reply() != null || !current(); }
    void finish(String status,String detail) { ticket.finish(new Tasks.Completion(id,agent,status,detail)); }
    Protocol.DistrictVote vote() {
        if (current() && ticket.reply() instanceof Protocol.Proposal reply && reply.requestId().equals(id)
                && reply.agentId().equals(agent.id()) && reply.worldId().equals(link.world()) && reply.source().equals("chatgpt")
                && reply.action() instanceof Protocol.DistrictVote vote && accepts(layout,wood,vote)) return vote;
        return null;
    }

    static boolean accepts(DistrictLayout layout, String wood, Protocol.DistrictVote vote) {
        return wood.equals(vote.wood()) && !vote.groups().isEmpty() && vote.groups().size() <= 12
                && vote.groups().stream().distinct().count() == vote.groups().size()
                && (layout.focus.equals("detail") || layout.focus.equals("town") || vote.groups().contains(0))
                && vote.groups().stream().allMatch(id -> layout.rows.stream().anyMatch(row -> row.group()==id));
    }
}
