package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EquipmentSlot;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** All roster slots join with empty inventories, normal generation, enemies and the live autonomy defaults. */
final class ColonyProbe {
    private final boolean homeward = Boolean.getBoolean("olympus.test.colonyReturn");
    private final boolean deep = homeward || Boolean.getBoolean("olympus.test.colonyDeep");
    private int ticks;
    int limit() { return deep ? 36000 : 19000; }
    private final Set<String> timber = new HashSet<>();
    private final Set<String> miners = new HashSet<>();
    private final Set<String> ironPicks = new HashSet<>();
    private final Set<String> armor = new HashSet<>();
    private final Set<String> gems = new HashSet<>();
    private int raw;
    private int diamonds;
    private final Set<String> underground = new HashSet<>();
    private boolean returned;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList().getPlayers();
        if (players.size() < ServerScenario.CREW_SIZE && ticks == 0) return false;
        check(players.size() == ServerScenario.CREW_SIZE, "Lost a colony member");
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(deep ? 100 : 65);
            for (var p : players) {
                check(p.getInventory().isEmpty(), "Expected no starting items");
            }
        }
        for (var p : players) {
            var inv = p.getInventory();
            var name = p.getGameProfile().name();
            if (inv.getNonEquipmentItems().stream().anyMatch(stack -> stack.is(ItemTags.LOGS))) timber.add(name);
            if (inv.countItem(Items.STONE_PICKAXE) > 0) miners.add(name);
            if (inv.countItem(Items.IRON_PICKAXE) > 0) ironPicks.add(name);
            for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                var piece = p.getItemBySlot(slot);
                if (!piece.isEmpty() && armor.add(name + "/" + slot + "/" + piece.getItem()))
                    LoggerFactory.getLogger("olympus-test").info("COLONY equipped={} piece={} tick={}", name, piece, ticks);
            }
            raw = Math.max(raw, inv.countItem(Items.RAW_IRON));
            diamonds = Math.max(diamonds, inv.countItem(Items.DIAMOND));
            if (inv.countItem(Items.DIAMOND) > 0) {
                if (gems.add(name)) LoggerFactory.getLogger("olympus-test").info("COLONY pickup={} Y={} tick={}",
                        name, p.getBlockY(), ticks);
                if (p.getBlockY() < 45) underground.add(name);
                if (!returned && underground.contains(name) && p.getBlockY() >= 63 && p.onGround()) {
                    returned = true;
                    LoggerFactory.getLogger("olympus-test").info("COLONY returned={} Y={} tick={}", name, p.getBlockY(), ticks);
                }
            }
        }
        if (ticks % 500 != 0) return false;
        var file = Path.of("olympus-live.json");
        if (!Files.exists(file)) return false;
        var frame = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var agents = frame.getAsJsonArray("agents");
        check(agents.size() == ServerScenario.CREW_SIZE, "Incomplete snapshot");
        for (var entry : agents) {
            var agent = entry.getAsJsonObject();
            check(agent.get("online").getAsBoolean(), "Lost a resident");
            check(agent.get("mode").getAsString().equals("civilization"), "Lost civic mode");
            check(agent.get("combat").getAsBoolean(), "Lost default defense");
        }
        var project = frame.getAsJsonObject("project");
        var built = !frame.getAsJsonArray("buildings").isEmpty();
        LoggerFactory.getLogger("olympus-test").info("COLONY ticks={} loggers={} stonePicks={} ironPicks={} maxRawIron={} diamonds={} project={} built={}",
                ticks, timber.size(), miners.size(), ironPicks.size(), raw, diamonds, project == null ? "none" : project.get("status"), built);
        if (ticks % 1500 == 0) command.accept("list");
        if (!built && project != null && project.get("status").getAsString().startsWith("halted"))
            throw new AssertionError("Crew stopped: " + project.get("status").getAsString());
        if (ticks < 6000 || homeward && !returned || deep && diamonds == 0 || !built || miners.isEmpty() || timber.size() < 3) return false;
        return true;
    }
}
