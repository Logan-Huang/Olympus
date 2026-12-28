package dev.olympus.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The owner's case of {@link OrdinaryHouseProbe} cut in two at the order, so that builds are compared from the same ten minutes instead of
 * each from ten of its own. {@code houseBoot=order} stops where the order would come. {@code houseBoot=ordered} starts in a copy of that
 * folder and orders as soon as everybody is back.
 * <p>What comes back is what a server saves anyway: the world with its chests and furnaces, each one's place, pack, food and health, the own
 * trail out of the mine, the seen surface, the store ledger, furnaces, pits, fields and homes. This class gives nothing back. Its file says
 * only how it was, and the second boot fails where anything differs.
 * <p><b>What starts otherwise than in one piece:</b> every job begins afresh, so whoever is above ground is free sooner. The crew has forgotten the
 * ground it walked on (the second way home), where it saw trees and stone, the shared stairs down, claims, and which stones hold water back.
 * The server counts its ticks from zero, the scene goes on at the order. Builds that start here can be compared with each other, not with a
 * case in one piece, and only while both save the same files. The same start does not mean the same build: see docs/TESTING.md for the scatter.
 */
final class OrderCut {
    private static final Path FILE = Path.of("order-cut.json");
    /** Chunks around everybody and around the owner in which boxes are written down. */
    private static final int AROUND = 8;

    /** @param trail treads of the own way home from here, as the server saves them */
    private record Person(double x, double y, double z, float health, int food, List<String> pack, int trail) {}

    private record State(long seed, int tick, int x, int y, int z, int mapped, Map<String, Person> crew, Map<String, List<String>> boxes) {}

    private final Logger log;
    private final State state;
    private final Set<String> back = new HashSet<>();
    private final List<String> wrong = new ArrayList<>();

    /** Written once the crew itself has been closed, for that ends its jobs and puts its hands back into the packs. */
    static void save(Logger log, List<String> crew, BlockPos owner, int tick) {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var level = server.overworld();
            var people = new TreeMap<String, Person>();
            var boxes = new TreeMap<String, List<String>>();
            for (var slot : crew) {
                var p = server.getPlayerList().getPlayer(new Agent(slot, slot).id());
                if (p == null) continue;
                p.closeContainer();
                people.put(slot, person(p));
                boxes(level, p.blockPosition(), boxes);
            }
            boxes(level, owner, boxes);
            try {
                Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create()
                        .toJson(new State(level.getSeed(), tick, owner.getX(), owner.getY(), owner.getZ(), mapped(), people, boxes)));
            } catch (IOException error) {
                throw new AssertionError(error);
            }
            log.info("ORDER_CUT saved tick={} people={} trails={} boxes={} mapped={}", tick, people.size(), trails(people), boxes.size(), mapped());
        });
    }

    /** The world stands still until everybody is back, so that the last to join finds it as the first did. */
    OrderCut(MinecraftServer server, Logger log) {
        this.log = log;
        try {
            state = new Gson().fromJson(Files.readString(FILE), State.class);
        } catch (IOException error) {
            throw new AssertionError("No saved order in this folder", error);
        }
        server.tickRateManager().setFrozen(true);
    }

    int tick() { return state.tick(); }
    BlockPos owner() { return new BlockPos(state.x(), state.y(), state.z()); }

    /**
     * Looks at each one in the first tick in which it is there, before a reflex moves it, and keeps it from beginning a job until all are.
     * @return whether all are back. Throws with every difference when it is not as it was
     */
    boolean ready(MinecraftServer server, List<String> crew, Initiative initiative) {
        for (var slot : crew) {
            var agent = new Agent(slot, slot);
            var p = server.getPlayerList().getPlayer(agent.id());
            if (p == null) continue;
            initiative.nextDecision(agent, server.getTickCount());
            if (back.add(slot)) compare(slot, state.crew().get(slot), person(p));
        }
        if (back.size() < crew.size()) return false;
        var level = server.overworld();
        if (level.getSeed() != state.seed()) wrong.add("seed " + level.getSeed() + " for " + state.seed());
        if (state.crew().size() != crew.size()) wrong.add("crew " + crew.size() + " for " + state.crew().size());
        if (mapped() != state.mapped()) wrong.add("seen surface " + mapped() + " for " + state.mapped());
        state.boxes().forEach((at, was) -> {
            var xyz = at.split(",");
            var pos = new BlockPos(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
            var now = level.getChunkAt(pos).getBlockEntity(pos) instanceof Container box ? items(box) : null;
            if (!was.equals(now)) wrong.add("box at " + at + " " + now + " for " + was);
        });
        if (!wrong.isEmpty()) throw new AssertionError("Not as it was at the order: " + String.join(" | ", wrong));
        server.tickRateManager().setFrozen(false);
        log.info("ORDER_CUT same tick={} people={} trails={} boxes={} mapped={} joined={}", state.tick(), back.size(), trails(state.crew()),
                state.boxes().size(), state.mapped(), server.getTickCount());
        return true;
    }

    private void compare(String slot, Person was, Person now) {
        if (was == null) {
            wrong.add(slot + " was not there");
            return;
        }
        if (Math.abs(was.x() - now.x()) > 1 || Math.abs(was.y() - now.y()) > 1 || Math.abs(was.z() - now.z()) > 1)
            wrong.add("%s at %.1f, %.1f, %.1f for %.1f, %.1f, %.1f".formatted(slot, now.x(), now.y(), now.z(), was.x(), was.y(), was.z()));
        if (!was.pack().equals(now.pack())) wrong.add(slot + " pack " + now.pack() + " for " + was.pack());
        if (was.food() != now.food() || Math.abs(was.health() - now.health()) > 1)
            wrong.add(slot + " food " + now.food() + " health " + now.health() + " for " + was.food() + " and " + was.health());
        if (was.trail() != now.trail()) wrong.add(slot + " trail " + now.trail() + " for " + was.trail());
    }

    private static Person person(ServerPlayer p) {
        Map<UUID, FieldNotes> notes = OrdinaryHouseProbe.field(OrdinaryHouseProbe.field(manager(), "initiative"), "fieldNotes");
        var own = notes.get(p.getUUID());
        var here = p.blockPosition();
        return new Person(p.getX(), p.getY(), p.getZ(), p.getHealth(), p.getFoodData().getFoodLevel(), items(p.getInventory()),
                own == null ? 0 : own.pathFrom(new FieldNotes.Point(here.getX(), here.getY(), here.getZ())).size());
    }

    /** What lies in which slot, with the wear of the tools. */
    private static List<String> items(Container box) {
        var items = new ArrayList<String>();
        for (int i = 0; i < box.getContainerSize(); i++) {
            var stack = box.getItem(i);
            if (!stack.isEmpty()) items.add(i + ":" + FieldTools.id(stack) + "*" + stack.getCount() + (stack.isDamaged() ? "/" + stack.getDamageValue() : ""));
        }
        return items;
    }

    /** Loaded chunks only. A chest of the world that nobody has opened stays closed, for looking into it would fill it. */
    private static void boxes(ServerLevel level, BlockPos middle, Map<String, List<String>> boxes) {
        for (int x = -AROUND; x <= AROUND; x++) for (int z = -AROUND; z <= AROUND; z++) {
            var chunk = level.getChunkSource().getChunkNow((middle.getX() >> 4) + x, (middle.getZ() >> 4) + z);
            if (chunk == null) continue;
            chunk.getBlockEntities().forEach((at, entity) -> {
                if (!(entity instanceof Container box) || entity instanceof RandomizableContainer loot && loot.getLootTable() != null) return;
                boxes.computeIfAbsent(at.getX() + "," + at.getY() + "," + at.getZ(), key -> items(box));
            });
        }
    }

    private static long trails(Map<String, Person> people) { return people.values().stream().filter(person -> person.trail() > 1).count(); }

    private static int mapped() {
        Map<Long, ?> tiles = OrdinaryHouseProbe.field(OrdinaryHouseProbe.field(OrdinaryHouseProbe.field(manager(), "live"), "surface"), "tiles");
        return tiles.size();
    }

    private static AgentManager manager() { return OrdinaryHouseProbe.field(null, "manager"); }
}
