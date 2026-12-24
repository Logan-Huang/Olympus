package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Quartz and gold on their way into a design: unknown, then discovered, then obtainable, then in stock. Hermes mines and crafts
 * with ordinary clicks, Athena walks round a wall behind which a lit portal stands. The scene reads what the desktop reads, and
 * at every step asks for the offer of an automatic house beside Athena and has a small house with a quartz roof checked against it.
 * {@code :server:smokeSiteLab -PsiteLab=MaterialAccessProbe}
 */
public final class MaterialAccessProbe implements SiteLab {
    private static final Agent MINER = new Agent("Hermes", "Hermes"), SCOUT = new Agent("Athena", "Athena");
    private static final BlockPos MINE = new BlockPos(200, SiteStage.FLOOR, 0), WALL = new BlockPos(200, SiteStage.FLOOR, 240),
            CORNER = WALL.offset(10, 0, 5);
    private final List<String> climb = new ArrayList<>(), faults = new ArrayList<>();
    private final List<BlockPos> quartz = new ArrayList<>(), gold = new ArrayList<>();
    private Map<String, JsonObject> rows = Map.of();
    private List<SchematicMaterials.Recipe> recipes;
    private int age = -1, joining, staged = -1, phase, since;
    private Skill skill;
    private Tasks.Completion end;
    private String last = "";

    @Override public int limit() { return 12_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var crew = List.of(MINER, SCOUT);
        if (++age == 0) {
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (staged < 0) {
            SiteStage.check(++joining < 3_000, "The crew did not join");
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            stage(server);
            staged = since = age;
            return false;
        }
        SiteStage.check(age - since < 4_000, "Stuck in step " + phase + " with " + (skill == null ? "nothing" : skill.detail()) + " after " + climb + ": quartz " + row("quartz_block") + ", gold " + row("gold_block") + ", " + last);
        if (age % 20 != 0) return false;
        rows = read();
        var hermes = SiteStage.player(server, MINER);
        switch (phase) {
            // The desk has judged the new world several times by now.
            case 0 -> {
                if (age < staged + 400) return false;
                SiteStage.check(row("cobblestone") != null, "No judgement yet");
                SiteStage.check(row("quartz_block") == null && row("gold_block") == null, "Known without any evidence");
                reach(server, "unknown");
            }
            case 1 -> {
                work(MINER, hermes, () -> dig(hermes, quartz, "quartz", 1));
                if (is("quartz_block", "discovered", "needs a Nether trip")) {
                    expect(house(server, "cobblestone") != null, "The same house with a stone roof was refused");
                    expect(house(server, "quartz_block") == null, "A house with a quartz roof passed without a portal");
                    reach(server, "quartz discovered");
                }
            }
            case 2 -> {
                work(MINER, hermes, () -> dig(hermes, gold, "raw_gold", 1));
                if (is("gold_block", "obtainable", "9 gold ingots per block")) reach(server, "gold obtainable");
            }
            case 3 -> {
                var athena = SiteStage.player(server, SCOUT);
                work(SCOUT, athena, () -> athena.blockPosition().closerThan(CORNER, 3) ? new Vista(StockProbe.tasks()) : new Walk(CORNER, 1.5));
                if (is("quartz_block", "obtainable", "4 quartz per block")) {
                    expect(house(server, "quartz_block") != null, "No house with a quartz roof although the portal is known");
                    reach(server, "quartz obtainable");
                }
            }
            case 4 -> {
                work(MINER, hermes, () -> dig(hermes, quartz, "quartz", 4));
                if (skill == null && held(hermes, "quartz") >= 4 || row("quartz_block").get("state").getAsString().equals("in_stock")) reach(server, "quartz mined");
            }
            case 5 -> {
                work(MINER, hermes, () -> dig(hermes, gold, "raw_gold", 9));
                if (skill == null && held(hermes, "raw_gold") >= 9) reach(server, "gold mined");
            }
            case 6 -> {
                work(MINER, hermes, () -> supply(hermes, "quartz_block"));
                if (is("quartz_block", "in_stock", "4 quartz per block")) reach(server, "quartz in stock");
            }
            case 7 -> {
                work(MINER, hermes, () -> supply(hermes, "gold_block"));
                if (is("gold_block", "in_stock", "9 gold ingots per block")) reach(server, "gold in stock");
            }
            default -> {
                for (var item : List.of("quartz_block", "gold_block"))
                    expect(row(item).get("stock").getAsInt() == 1 && !row(item).has("limited"), "Wrong stock: " + row(item));
                Olympus.LOG.info("LAB_RESULT scene=access ticks={} climb={} house={} faults={}", age - staged, climb, house(server, "quartz_block"), faults);
                SiteStage.check(faults.isEmpty(), "Wrong answers: " + faults);
                return true;
            }
        }
        return false;
    }

    /** A wrong answer fails the scene at its end, so that one run shows every step. */
    private void expect(boolean valid, String fault) { if (!valid) faults.add(fault); }

    /** What an automatic house beside Athena may use of quartz and gold. The bill of a small stone house with this roof, or null when it is refused. */
    private Map<String, Integer> house(MinecraftServer server, String roof) {
        var players = List.of(SiteStage.player(server, SCOUT), SiteStage.player(server, MINER));
        var survey = AstraHouse.survey(live(), players.getFirst().blockPosition(), players, 0, false);
        if (survey == null) {
            faults.add("No survey around Athena in step " + phase);
            return null;
        }
        for (var line : survey.offer()) if (line.family().equals("quartz") || line.family().equals("gold") || line.family().equals("stone"))
            Olympus.LOG.info("LAB_OFFER {}", line);
        try {
            var plan = AstraDrawing.prepare(Path.of("access-probe"), new Protocol.Drawing(5, 5, List.of("cobblestone 0 0 0 4 0 4",
                    "walls cobblestone 0 1 0 4 2 4", "air 2 1 0 2 2 0", roof + " 0 3 0 4 3 4")), survey, SchematicRecipes.capture(server));
            Olympus.LOG.info("LAB_HOUSE roof={} accepted bill={}", roof, plan.bill);
            return plan.bill;
        } catch (IOException refused) {
            Olympus.LOG.info("LAB_HOUSE roof={} refused: {}", roof, refused.getMessage());
            return null;
        }
    }

    private static LiveSnapshot live() {
        try {
            var live = Tasks.class.getDeclaredField("live");
            live.setAccessible(true);
            return (LiveSnapshot) live.get(StockProbe.tasks());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private void reach(MinecraftServer server, String state) {
        if (skill != null) StockProbe.tasks().cancel(phase == 3 ? SCOUT : MINER, SiteStage.player(server, phase == 3 ? SCOUT : MINER));
        climb.add(state + "@" + (age - staged));
        Olympus.LOG.info("LAB_STEP {} quartz={} gold={}", climb.getLast(), row("quartz_block"), row("gold_block"));
        phase++;
        since = age;
        skill = null;
        end = null;
    }

    private void work(Agent agent, EntityPlayerMPFake p, Supplier<Skill> next) {
        if (end != null) {
            last = end.status() + " " + end.detail();
            end = null;
            skill = null;
        }
        if (skill != null || !p.onGround()) return;
        var step = next.get();
        if (step == null) {
            last = "nothing to do";
            return;
        }
        skill = step;
        StockProbe.tasks().start(agent, p, UUID.randomUUID(), step, done -> { if (skill == step) end = done; });
    }

    private Skill dig(EntityPlayerMPFake p, List<BlockPos> ores, String item, int wanted) {
        if (held(p, item) >= wanted) return null;
        ores.removeIf(at -> p.level().getBlockState(at).isAir());
        SiteStage.check(!ores.isEmpty(), "Out of ore for " + item + ": " + SchematicSupply.held(p));
        var at = ores.getFirst();
        var before = new BlockPos(at.getX(), MINE.getY(), MINE.getZ());
        if (!p.blockPosition().equals(before)) return new Walk(before, 0.3);
        // No shipped skill looks for quartz ore outside the Nether, so the scene holds the button down by itself.
        return item.equals("quartz") ? new QuartzCut(at) : new Excavate(StockProbe.tasks().claims(), at, p.level().getBlockState(at), Vec3.atCenterOf(at));
    }

    /** The two packets of a player who breaks a block, with the time that the pickaxe takes. */
    private static final class QuartzCut implements Skill {
        private final BlockPos at;
        private net.minecraft.core.Direction side;
        private float progress;
        private int after;
        private String trouble = "";

        QuartzCut(BlockPos at) { this.at = at; }
        @Override public String detail() { return "mining quartz ore at " + at.toShortString() + trouble; }
        @Override public void stop(EntityPlayerMPFake p) {}

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var state = p.level().getBlockState(at);
            if (state.isAir()) return ++after > 15 ? Outcome.SUCCESS : Outcome.RUNNING;
            if (side == null) {
                var hit = Sight.aim(p, at, Vec3.atCenterOf(at));
                if (hit == null || !Craft.select(p, Excavate.pick(p, state))) {
                    trouble = hit == null ? ", nothing in the crosshair" : ", no pickaxe in the hand";
                    return Outcome.FAILED;
                }
                side = hit.getDirection();
                click(p, Action.START_DESTROY_BLOCK);
            }
            progress += state.getDestroyProgress(p, p.level(), at);
            if (progress >= 1) click(p, Action.STOP_DESTROY_BLOCK);
            return progress > 3 ? Outcome.FAILED : Outcome.RUNNING;
        }

        private void click(EntityPlayerMPFake p, Action action) {
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, at, side, 0));
        }
    }

    private Skill supply(EntityPlayerMPFake p, String item) {
        return held(p, item) > 0 ? null : SchematicSupply.next(StockProbe.tasks(), MINER, p, item, 1, 0, recipes, null, null);
    }

    private static int held(EntityPlayerMPFake p, String item) { return SchematicSupply.held(p).getOrDefault(item, 0); }

    private void stage(MinecraftServer server) {
        server.tickRateManager().setTickRate(100);
        recipes = SchematicPlan.executable(SchematicRecipes.capture(server));
        var mine = new LinkedHashMap<BlockPos, String>();
        // A wall of ore on open ground. Each column is cut from the cell before it: the block before the eyes, the one below, the one above.
        for (int x : new int[]{0, -1, -2, 1, 2, 3, 4}) for (int y : new int[]{1, 0, 2}) {
            mine.put(new BlockPos(x, y, -1), x > 0 ? "minecraft:gold_ore" : "minecraft:nether_quartz_ore");
            (x > 0 ? gold : quartz).add(MINE.offset(x, y, -1));
        }
        SiteStage.stand(server.overworld(), MINE, mine);
        var hall = new LinkedHashMap<BlockPos, String>();
        for (int x = -8; x <= 8; x++) for (int y = 0; y < 6; y++) hall.put(new BlockPos(x, y, 3), "minecraft:stone");
        for (int x = 4; x <= 7; x++) for (int y = 0; y < 5; y++)
            hall.put(new BlockPos(x, y, 9), x == 4 || x == 7 || y == 0 || y == 4 ? "minecraft:obsidian" : "minecraft:nether_portal[axis=x]");
        SiteStage.stand(server.overworld(), WALL, hall);
        SiteStage.kit(SiteStage.player(server, MINER), Map.of("iron_pickaxe", 1, "crafting_table", 1, "furnace", 1, "coal", 4, "bread", 8));
        SiteStage.kit(SiteStage.player(server, SCOUT), Map.of("bread", 4));
        SiteStage.put(SiteStage.player(server, MINER), MINE);
        SiteStage.put(SiteStage.player(server, SCOUT), WALL);
    }

    private boolean is(String item, String state, String reason) {
        var row = row(item);
        return row != null && row.get("state").getAsString().equals(state) && row.has("reason") && row.get("reason").getAsString().startsWith(reason);
    }

    private JsonObject row(String item) { return rows.get(item); }

    /** From the file that the desktop reads. An unreadable moment keeps the last answer. */
    private Map<String, JsonObject> read() {
        try {
            var fresh = new java.util.HashMap<String, JsonObject>();
            for (var row : JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject().getAsJsonArray("access"))
                fresh.put(row.getAsJsonObject().get("item").getAsString(), row.getAsJsonObject());
            return fresh;
        } catch (IOException | RuntimeException replaced) {
            return rows;
        }
    }
}
