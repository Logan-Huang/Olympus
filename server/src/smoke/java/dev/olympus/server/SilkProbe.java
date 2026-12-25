package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Enchanters beside a table, then what the tool is for. {@code -PlabCase=15:32,5:20,0:32} is one resident per entry, up to ten: how many
 * bookshelves stand around the table and how many levels the resident has earned. Whoever gets a tool with Silk Touch is asked for mycelium,
 * a mushroom cap and a stem through the same call that a building site uses, and so is everybody else, who must bring none.
 */
public final class SilkProbe implements SiteLab {
    private static final Map<String, Integer> WANTED = Map.of("mycelium", 12, "brown_mushroom_block", 4, "mushroom_stem", 2);
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);

    private static final class Seat {
        final Agent agent;
        final int shelves, levels;
        final BlockPos table;
        final List<String> ends = new ArrayList<>(), errands = new ArrayList<>(List.of("mycelium", "brown_mushroom_block", "mushroom_stem"));
        boolean busy, tried;

        Seat(int index, int first, String text) {
            agent = new Agent(Roster.SLOTS.get(first + index), Roster.SLOTS.get(first + index));
            shelves = Integer.parseInt(text.split(":")[0]);
            levels = Integer.parseInt(text.split(":")[1]);
            table = new BlockPos(200 + 96 * index, SiteStage.FLOOR, 400);
        }
    }

    private final List<Seat> seats = new ArrayList<>();
    private final List<Agent> crew;
    private Tasks tasks;
    private List<SchematicMaterials.Recipe> recipes;
    private int age = -100;

    public SilkProbe() { this(System.getProperty("olympus.test.labCase", "15:32,15:32,15:32,10:32,5:20,0:32"), 0); }

    SilkProbe(String cases, int first) {
        for (var text : cases.split(",")) seats.add(new Seat(seats.size(), first, text));
        crew = seats.stream().map(s -> s.agent).toList();
    }

    @Override public int limit() { return BUDGET + 600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        age++;
        if (age == -99) for (var agent : crew) command.accept("spawn " + agent.alias());
        if (age == -51 && !SiteStage.here(server, crew)) age--;
        if (age == -50) for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
        if (age == -30) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            for (var seat : seats) {
                stage(server.overworld(), seat);
                var p = SiteStage.player(server, seat.agent);
                SiteStage.kit(p, Map.of("lapis_lazuli", 32, "iron_ingot", 1, "oak_planks", 40, "crafting_table", 1, "bread", 16));
                p.giveExperienceLevels(seat.levels);
                SiteStage.put(p, seat.table.south(1));
            }
        }
        if (age < 60) return false;
        boolean open = false;
        for (var seat : seats) {
            var p = SiteStage.player(server, seat.agent);
            if (!seat.busy && age % 20 == 0) {
                Skill skill = null;
                if (!seat.tried) {
                    seat.tried = true;
                    if (SilkEnchant.ready(p)) skill = new SilkEnchant(tasks);
                    else seat.ends.add("not ready");
                } else if (!seat.errands.isEmpty()) {
                    String item = seat.errands.removeFirst();
                    skill = SchematicSupply.next(tasks, seat.agent, p, item, WANTED.get(item), 0, recipes, seat.table.offset(-8, 0, -40), seat.table.offset(-6, 4, -38));
                    if (skill == null) seat.ends.add(item + " refused");
                }
                if (skill != null) {
                    seat.busy = true;
                    tasks.start(seat.agent, p, UUID.randomUUID(), skill, result -> {
                        seat.busy = false;
                        seat.ends.add(age + ":" + result.status() + ":" + result.detail());
                    });
                }
            }
            open |= seat.busy || !seat.tried || !seat.errands.isEmpty();
        }
        if (open && age < BUDGET) return false;
        for (var seat : seats) {
            var p = SiteStage.player(server, seat.agent);
            Olympus.LOG.info("LAB_RESULT agent={} shelves={} levels={} silk={} left={} lapis={} mycelium={} cap={} stem={} dirt={} ends={}", seat.agent.alias(),
                    seat.shelves, seat.levels, SilkTouch.slot(p) >= 0, p.experienceLevel, count(p, "lapis_lazuli"), count(p, "mycelium"),
                    count(p, "brown_mushroom_block"), count(p, "mushroom_stem"), count(p, "dirt"), seat.ends);
        }
        return true;
    }

    private static int count(EntityPlayerMPFake p, String item) { return SchematicSupply.held(p).getOrDefault(item, 0); }

    /** A room without walls: the table, its shelves two blocks away, and a patch of a mushroom island in sight. */
    private static void stage(ServerLevel level, Seat seat) {
        level.getChunk(seat.table.getX() >> 4, seat.table.getZ() >> 4);
        level.setBlock(seat.table, Blocks.ENCHANTING_TABLE.defaultBlockState(), 2);
        int left = seat.shelves;
        // The near side stays open for the enchanter.
        for (int y = 0; y <= 1; y++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 1; z++)
            if (Math.max(Math.abs(x), Math.abs(z)) == 2 && left-- > 0) level.setBlock(seat.table.offset(x, y, z), Blocks.BOOKSHELF.defaultBlockState(), 2);
        SiteStage.check(left <= 0, "No room for so many shelves");
        for (int x = -4; x <= 4; x++) for (int z = 10; z <= 16; z++) level.setBlock(seat.table.offset(x, -1, z), Blocks.MYCELIUM.defaultBlockState(), 2);
        BlockState stem = Blocks.MUSHROOM_STEM.defaultBlockState(), cap = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState();
        for (int y = 0; y <= 2; y++) level.setBlock(seat.table.offset(0, y, 13), stem, 2);
        for (int x = -2; x <= 2; x++) for (int z = 11; z <= 15; z++) level.setBlock(seat.table.offset(x, 3, z), cap, 2);
    }
}
