package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** Server-thread, finite exchanges. Output is never parsed, dispatched, or exposed to a model. */
final class PeerCouncil {
    private record Pair(Agent donor, Agent recipient) {}
    private record Station(String item, BlockPos chest, WeakReference<BlockEntity> identity, int expires) {
        boolean valid(EntityPlayerMPFake actor, int tick) {
            if (tick >= expires || !Protection.permits(actor, chest) || !Sight.sees(actor, chest)) return false;
            var original = identity.get();
            return original != null && !original.isRemoved() && actor.level().getBlockEntity(chest) == original;
        }
    }

    private final Map<Pair, Station> shared = new HashMap<>();
    private final PeerPolicy policy = new PeerPolicy();
    private final MinecraftServer server;
    private final LiveSnapshot live;
    private final Initiative initiative;
    private final Tasks tasks;
    private final ControllerLink controller;
    private final ChatStyle style;
    private int cursor;

    PeerCouncil(MinecraftServer server, LiveSnapshot live, Initiative initiative, Tasks tasks, ControllerLink controller,
                ChatStyle style) {
        this.style = style;
        this.server = server;
        this.live = live;
        this.initiative = initiative;
        this.tasks = tasks;
        this.controller = controller;
    }

    void forget(Agent agent) {
        policy.forget(agent);
        shared.keySet().removeIf(pair -> agent.equals(pair.donor()) || agent.equals(pair.recipient()));
    }

    void observed(String skill, Tasks.Completion result) {
        policy.observe(result.agent(), skill, result.status(), server.getTickCount());
    }

    private boolean civic(Agent agent) { return initiative.mode(agent).equals("civilization"); }

    /** One prior owner-directed handoff at this exact chest, same direction, same plain item.
     * A replaced or unloaded chest is a different station. Never inspect inventory through a block entity. */
    Consumer<Tasks.Completion> ownerShare(Agent donor, EntityPlayerMPFake actor, Agent recipient,
                                          String item, BlockPos chest) {
        var pair = new Pair(donor, recipient);
        shared.remove(pair);
        if (!civic(donor) || !civic(recipient) || !(item.endsWith("_log") || item.endsWith("_planks"))
                || !Protection.permits(actor, chest) || !Sight.sees(actor, chest)) return ignored -> {};
        var station = new Station(item, chest.immutable(), new WeakReference<>(actor.level().getBlockEntity(chest)),
                server.getTickCount() + 1200);
        return new Consumer<>() {
            private int successes;
            public void accept(Tasks.Completion result) {
                if (result.status().equals("succeeded") && ++successes == 2 && civic(donor) && civic(recipient)
                        && station.valid(actor, server.getTickCount())) shared.put(pair, station);
            }
        };
    }

    /** At most one pair per round, one utterance each. Never takes over busy or owner-directed work. */
    void round(List<Agent> eligible, Function<Agent, EntityPlayerMPFake> online, ProjectJournal.Entry settlement) {
        int tick = server.getTickCount();
        int size = eligible.size();
        if (!policy.ready(tick) || size < 2) return;
        int index = Math.floorMod(cursor++, size * (size - 1));
        int i = index / (size - 1);
        int j = index % (size - 1);
        Agent a = eligible.get(i), b = eligible.get(j >= i ? j + 1 : j);
        var first = online.apply(a);
        var second = online.apply(b);
        if (!safe(a, first) || !safe(b, second) || first.level() != second.level()
                || first.distanceToSqr(second) > 12 * 12 || !first.hasLineOfSight(second)
                || !second.hasLineOfSight(first)) return;
        var need = PeerPolicy.Supplies.from(MenuActions.inventory(first), initiative.priority(a));
        var stock = PeerPolicy.Supplies.from(MenuActions.inventory(second), initiative.priority(b));
        var pair = new Pair(b, a);
        var station = shared.get(pair);
        if (station != null && civic(a) && civic(b) && policy.allow(a, b, PeerPolicy.Topic.TRADE, tick)) {
            if (!station.valid(first, tick) || !station.valid(second, tick)) shared.remove(pair);
            else {
                int available = MenuActions.inventory(second).stream().filter(s -> s.id().equals(station.item()))
                        .mapToInt(CraftPlan.Stack::count).sum();
                int amount = stock.offer(need, station.item(), available);
                if (amount > 0) {
                    shared.remove(pair);
                    String item = amount + " " + station.item().replace('_', ' ');
                    say(a, first, b, "Can you spare " + item + " for my supplies?");
                    say(b, second, a, "I can spare that. Let's use our shared chest.");
                    policy.complete(a, b, PeerPolicy.Topic.TRADE, tick);
                    handoff(pair, second, first, station, amount);
                    return;
                }
            }
        }
        boolean built = settlement != null && settlement.state().equals("built")
                && settlement.workers().containsAll(List.of(a.alias(), b.alias()));
        int dayTime = Math.floorMod(first.level().getOverworldClockTime(), 24000);
        boolean dusk = first.level() == server.overworld() && dayTime >= 11500 && dayTime < 13000
                && first.level().canSeeSky(first.blockPosition());
        var dialogue = policy.discuss(a, need, b, stock, tick, built, dusk, !(civic(a) && civic(b)));
        if (dialogue == null) return;
        // Open-ended evening and shelter chats are phrased in each speaker's voice. Supply talk keeps its facts.
        boolean free = dialogue.topic() == PeerPolicy.Topic.NIGHT || dialogue.topic() == PeerPolicy.Topic.SHELTER;
        boolean night = dialogue.topic() == PeerPolicy.Topic.NIGHT;
        say(a, first, b, free ? style.line(a, night ? ChatStyle.Topic.NIGHT_ASK : ChatStyle.Topic.SHELTER_ASK) : dialogue.question());
        say(b, second, a, free ? style.line(b, night ? ChatStyle.Topic.NIGHT_REPLY : ChatStyle.Topic.SHELTER_REPLY) : dialogue.reply());
        policy.complete(a, b, dialogue.topic(), tick);
    }

    private boolean safe(Agent agent, EntityPlayerMPFake player) {
        return initiative.independent(agent) && !tasks.busy(agent) && player.onGround() && player.getHealth() > 12
                && player.getFoodData().getFoodLevel() >= 8 && !player.isOnFire() && !player.isInLiquid()
                && !player.isPassenger() && player.containerMenu == player.inventoryMenu
                && MenuActions.canUseMenu(player) && Survival.allowed(agent, player)
                && !Protection.blocked(player.level(), player.blockPosition());
    }

    private void handoff(Pair pair, EntityPlayerMPFake donor, EntityPlayerMPFake recipient, Station station, int count) {
        var work = tasks.share(station.item(), count, station.chest());
        var completed = new Consumer<Tasks.Completion>() {
            private int successes;
            public void accept(Tasks.Completion result) {
                if (!result.status().equals("succeeded") || ++successes != 2) return;
                String detail = pair.donor().alias() + " shared " + count + " " + station.item().replace('_', ' ')
                        + " with " + pair.recipient().alias();
                live.event(pair.donor(), detail, "cooperation");
                Olympus.LOG.info("event=peer_handoff donor={} recipient={} count={} item={}",
                        pair.donor().alias(), pair.recipient().alias(), count, station.item());
                remember(pair.donor(), donor, pair.recipient(), detail);
                remember(pair.recipient(), recipient, pair.donor(), detail);
            }
        };
        tasks.start(pair.donor(), donor, UUID.randomUUID(), validated(work.donor(), station), completed);
        tasks.start(pair.recipient(), recipient, UUID.randomUUID(), validated(work.recipient(), station), completed);
    }

    private Skill validated(Skill underlying, Station station) {
        return new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake player) {
                return station.valid(player, server.getTickCount()) ? underlying.tick(player) : Outcome.FAILED;
            }
            @Override public String skillName() { return underlying.skillName(); }
            @Override public String detail() { return underlying.detail(); }
            @Override public void stop(EntityPlayerMPFake player) { underlying.stop(player); }
        };
    }

    private void remember(Agent agent, EntityPlayerMPFake player, Agent ally, String detail) {
        if (controller != null) controller.experience(agent, UUID.randomUUID(), "cooperation", "succeeded",
                detail, player.level().dimension().identifier().toString(), player.blockPosition(), List.of(ally.id()));
    }

    private void say(Agent agent, EntityPlayerMPFake speaker, Agent listener, String message) {
        var text = listener.alias() + ", " + message;
        live.event(agent, text, "peer");
        Olympus.LOG.info("event=peer agent={} text={}", agent.alias(), text);
        for (var human : server.getPlayerList().getPlayers()) {
            if ((Olympus.authorized(human) || Olympus.canChat(human)) && human.level() == speaker.level() && speaker.distanceToSqr(human) <= 24 * 24
                    && human.hasLineOfSight(speaker)) {
                human.sendSystemMessage(Component.literal("[" + agent.profileName() + "] " + text));
            }
        }
    }
}
