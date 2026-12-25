package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A pending decision owns a normal cancellable skill slot. Only the server can start its proposed action. */
final class Consultation implements Skill {
    static final UUID CONSOLE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final List<String> ACTIONS = List.of("wait", "follow", "collect_logs", "craft", "place", "speak");

    record Teammate(String alias, String task) {}
    record Observation(UUID worldId, UUID agentId, String alias, float health, int food,
                               Map<String, Integer> inventory, List<String> visiblePlayers, List<String> recipes,
                               List<Protocol.Placement> placements, List<String> allowedActions,
                               List<Teammate> team) {
        Observation withTeam(List<Teammate> members) {
            return new Observation(worldId, agentId, alias, health, food, inventory, visiblePlayers, recipes, placements,
                    allowedActions, List.copyOf(members));
        }
    }
    private record Situation(UUID requestId, String trigger, Observation observation) {}
    record Request(UUID requestId, UUID ownerId, String ownerName, String instruction, Observation observation) {}

    private final Tasks tasks;
    private final ControllerLink link;
    private final ControllerLink.Ticket ticket;
    private final Observation observation;
    private final UUID owner;
    private final boolean automatic;
    private final boolean assist;
    private final long deadline = System.nanoTime() + 45_000_000_000L;
    private Skill action;
    private String detail = "waiting for controller";

    Consultation(Tasks tasks, ControllerLink link, UUID id, Agent agent, EntityPlayerMPFake player,
                 ServerPlayer sender, String instruction, boolean assist) {
        if (link == null || !link.ready()) throw new IllegalStateException("Start the local Olympus controller first");
        if (instruction.isBlank() || instruction.length() > 512 || !Protocol.plain(instruction)
                || instruction.stripLeading().startsWith("/")) throw new IllegalArgumentException("Invalid instruction");
        this.tasks = tasks;
        this.link = link;
        this.owner = sender == null ? CONSOLE : sender.getUUID();
        this.assist = assist;
        this.automatic = false;
        this.observation = observe(link.world(), agent, player, ACTIONS);
        var request = new Request(id, owner, sender == null ? null : sender.getGameProfile().name(),
                instruction.strip(), observation);
        this.ticket = link.request(id, agent.id(), "request", request);
    }

    Consultation(Tasks tasks, ControllerLink link, UUID id, Agent agent, EntityPlayerMPFake player, String trigger) {
        if (!link.canReason(agent)) throw new IllegalStateException("Independent reasoning disabled");
        this.tasks = tasks;
        this.link = link;
        this.owner = CONSOLE;
        this.automatic = true;
        this.assist = false;
        var view = observe(link.world(), agent, player, List.of("wait", "collect_logs", "craft"));
        this.observation = new Observation(view.worldId(), view.agentId(), view.alias(), view.health(), view.food(),
                view.inventory(), List.of(), List.of("planks", "sticks", "crafting_table"), List.of(), view.allowedActions(), null);
        this.ticket = link.request(id, agent.id(), "situation", new Situation(id, trigger, observation));
    }

    static Observation observe(UUID world, Agent agent, EntityPlayerMPFake player, List<String> allowed) {
        var inventory = new LinkedHashMap<String, Integer>();
        var building = new LinkedHashSet<String>();
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (!key.getNamespace().equals("minecraft") || !key.getPath().matches("[a-z][a-z0-9_]{0,63}")) continue;
            inventory.merge(key.getPath(), stack.getCount(), Integer::sum);
            if (Place.permittedItem(stack)) building.add(key.getPath());
        }
        var players = player.level().players().stream().filter(other -> Follow.visible(player, other))
                .map(other -> other.getGameProfile().name())
                .filter(name -> name.matches("[A-Za-z0-9_]{1,16}|AI[.][A-Za-z0-9_]{1,13}")).limit(64).toList();
        var placements = new ArrayList<Protocol.Placement>();
        if (allowed.contains("place") && !building.isEmpty()) {
            // Only expose nearby cells with a directly witnessed supporting surface.
            for (var dir : Direction.Plane.HORIZONTAL) {
                var pos = player.blockPosition().relative(dir, 2);
                if (!Protection.permits(player, pos) || !Protection.permits(player, pos.below())) continue;
                var hit = Sight.ray(player, Vec3.atBottomCenterOf(pos).add(0, -0.001, 0));
                if (!Sight.hits(hit, pos.below()) || hit.getDirection() != Direction.UP) continue;
                for (var item : building) {
                    if (placements.size() < 64) placements.add(new Protocol.Placement(item, pos.getX(), pos.getY(), pos.getZ()));
                }
            }
        }
        return new Observation(world, agent.id(), agent.alias(), player.getHealth(), player.getFoodData().getFoodLevel(),
                Map.copyOf(inventory), players, Craft.recipes(), List.copyOf(placements), allowed, null);
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (action != null) return action.tick(player);
        if (!link.connected(ticket)) return fail("controller disconnected");
        if (System.nanoTime() - deadline >= 0) return fail("controller timeout");
        var answer = ticket.reply();
        if (answer == null) return Outcome.RUNNING;
        if (answer instanceof Protocol.Rejection error) return fail("controller " + error.reason());
        if (!(answer instanceof Protocol.Proposal proposal)) return fail("unexpected reply");
        if (!owner.equals(CONSOLE) && !Olympus.authorized(player.level().getServer().getPlayerList().getPlayer(owner))) {
            return fail("owner unavailable");
        }
        if (!Protocol.allowed(proposal.action(), automatic, false)) return fail("action outside permitted scope");
        Olympus.LOG.info("event=decision id={} agent={} source={} action={}", proposal.requestId(), observation.alias(),
                proposal.source(), proposal.action().getClass().getSimpleName());
        try {
            switch (proposal.action()) {
                case Protocol.Design ignored -> { return fail("preview requires an architecture request"); }
                case Protocol.Drawing ignored -> { return fail("drawing requires an architecture request"); }
                case MasterPlan ignored -> { return fail("a master plan requires an architecture request"); }
                case Protocol.Refused refused -> { return fail(refused.detail()); }
                case Protocol.DistrictVote ignored -> { return fail("district requires a surveyed area"); }
                case Protocol.Technical ignored -> { return fail("technical builds require an architecture request"); }
                case Protocol.Wait ignored -> {
                    if (proposal.source().equals("fallback")) return fail("no supported action available");
                    detail = "waiting";
                    return Outcome.SUCCESS;
                }
                case Protocol.Speech speech -> {
                    var text = Component.literal("[" + player.getGameProfile().name() + "] " + speech.text());
                    if (owner.equals(CONSOLE)) Olympus.LOG.info("{}", text.getString());
                    else player.level().getServer().getPlayerList().getPlayer(owner).sendSystemMessage(text);
                    detail = "replied privately";
                    return Outcome.SUCCESS;
                }
                case Protocol.Logs logs -> action = automatic ? tasks.nearbyWood(logs.count()) : tasks.gather(logs.count(), null);
                case Protocol.FollowPlayer target -> {
                    if (!observation.visiblePlayers().contains(target.player())) return fail("unknown player");
                    action = tasks.follow(player, target.player());
                }
                case Protocol.CraftItem item -> {
                    if (!observation.recipes().contains(item.recipe())) return fail("unknown recipe");
                    action = assist ? tasks.assistedCraft(player, item.recipe(), item.times())
                            : tasks.craft(item.recipe(), item.times());
                }
                case Protocol.Placement place -> {
                    if (!observation.placements().contains(place)) return fail("unobserved placement");
                    action = tasks.place(place.item(), new net.minecraft.core.BlockPos(place.x(), place.y(), place.z()));
                }
            }
            return Outcome.RUNNING;
        } catch (IllegalStateException | IllegalArgumentException rejected) {
            return fail("action no longer available");
        }
    }

    private Outcome fail(String message) {
        detail = message;
        return Outcome.FAILED;
    }

    @Override public String skillName() { return action == null ? "consultation" : action.skillName(); }

    void finished(Tasks.Completion completion) { ticket.finish(completion); }
    @Override public String detail() { return action == null ? detail : action.detail(); }
    @Override public void stop(EntityPlayerMPFake player) { if (action != null) action.stop(player); }
}
