package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Small sites on which a click is hard to find, three workers each, who hold exactly what is missing. {@code -PlabCase} is a
 * list of them, and {@code all} plays the whole table on one server, after the single clicks of {@link AimProbe}. One name
 * alone gets {@code -PlabCopies} sites, because a crew never works the same way twice. Everything after the start is the
 * shipped builder. Dirt for the scaffold comes out of the ground, or {@code -PlabDirt=n} puts some into each pack.
 * <ul>
 * <li>{@code tail}: the resumed cottage at 130 of 142. The two end strips of the ridge are missing.
 * <li>{@code beam}: a beam over two posts, a row of stairs hanging on it, and a double chest drawn as its two halves. All
 * of them only go in from a certain side.
 * <li>{@code glass}: the lodge without its panes, some of them behind an opening one block deep.
 * <li>{@code ground}: the furnished lodge without its three doors and two double chests. The crew comes from the north, and
 * the door in the east wall only goes in from the yard behind it.
 * <li>{@code empty}: the same with an empty room. The crafting table and the furnaces are missing as well.
 * <li>{@code roof}: the finished lodge without one plank in the middle of the third roof course, and one builder with planks
 * who is already up there. {@code yard}: the same with the builder on the ground. {@code pair}: both of them. {@code carry}:
 * both, and only the one on the roof has planks. A 3 behind the name leaves three planks in a row open. There is snow on
 * the roof and in the yard.
 * <li>{@code column}: a room with a closed ceiling two planks thick and an open doorway. After a restart four blocks of the
 * crew's own dirt stand in it, and the top one fills the last open cell of the ceiling. From no place does it show while
 * the one under it stands. The plank and the door wait for that. The crew stands before the doorway, where it sees the column.
 * <li>{@code away}: the same with the crew nine blocks off, too far for a column in passing, and with nothing else to do.
 * <li>{@code shut}: a small house with every block laid and its door shut. After a restart one block of the crew's own dirt
 * stands in the room, and both builders are outside. It counts once the dirt is gone, the door is shut and nobody is inside.
 * <li>{@code drift}: the same small house with snow on two cells of the floor in place of the dirt. No receipt names it.
 * <li>{@code meet}: the same small house with nothing left to do and both builders in the room. The second one gets its order
 * at the moment the first has its feet in the doorway, so it looks for a way out while that door stands open.
 * <li>{@code bank}: a house of nine by thirteen places with two open doorways and three blocks of earth before both of them.
 * Two corners of the roof are missing, which nobody can lay from inside, and all three builders are inside.
 * <li>{@code lid}: the same small house with its door shut and nine open tiles in the middle of its roof. One builder is inside
 * with empty hands, the other comes from the yard with the planks. It counts once the roof is on and nobody is inside.
 * <li>{@code pen}: the same without the door and with three blocks of earth before the doorway, so the room is shut.
 * <li>{@code guest}: the same with a visitor of no crew in the room, right under the middle tile, and one builder. The visitor
 * stands still for 600 ticks and is then taken away. LAB_GUEST says how many of the nine tiles are in by then: eight can be.
 * <li>{@code post}: the cottage without the last log of a corner post and the two blocks of the roof above and behind it, the
 * end of an ordinary order. The outer block of the roof gets a temporary face under it, and that face stands before the only
 * open side of the log. It is of stone, two of five have a pickaxe for it and two have nothing. The log comes once the face stands.
 * <li>{@code face}: the same cottage a little later. The outer block of the roof is in and its stone face stands before the
 * open side of the log from the start, so that it does not matter who asks first.
 * <li>{@code moat}: the small house without one plank of its wall. The crew remembers a step of earth of its own
 * fourteen blocks away, and water lies round it. It counts once the plank is in, and nobody has to get at the step.
 * <li>{@code vent}: the lodge without its three doors. The builder with the doors stands in the open gable, seven blocks up on
 * both sides, with eighteen of twenty health from the last way down and not hungry enough to eat. The other has nothing.
 * <li>{@code lip}: the lodge without its three doors as well, and the builder with the doors stands on the lower half of a stair of the south eave, seven and
 * a half blocks over the yard, sound and fed. {@code lipover}: the same, pushed on until the middle of the body is past the edge, as at the end of a run of
 * {@code eave}. Nothing leads down on foot. LAB_DOWN says when this one is in the yard.
 * <li>{@code hall}: the same with the lodge and the support for its plank at 7,5,2, the case that kept two laps open.
 * <li>{@code kiln}: the last furnace of the crew stands behind a finished house, which is the only way through a long wall. Its
 * two doors stand open. As soon as the first builder is in the room the setup shuts both, like a last door that goes in behind
 * somebody. Two mates with pickaxes stand beside the furnace. {@code chase}: the mates have none, so the one in the house has
 * to come out and take it. It counts once the furnace is gone and nobody is inside, with the doors shut if they were.
 * <li>{@code edge}: the small house is done, and one block of the crew's own dirt is left in the yard. One of five idles on its edge, with the feet over the cell
 * beside it, like somebody who has just packed the furnace under them. The others stand round it.
 * <li>{@code loft}: the small house without its two doors. Both are in the pack of somebody on a pillar of obsidian twelve blocks
 * up, four blocks from the wall, with nothing to climb down with. A mate on the ground has ten boards, and another one has nothing.
 * <li>{@code purlin}: the lodge without two logs under the roof and three planks of the course over them, the end of an ordinary
 * order. The planks wait for the logs. Two builders are left in the yard, with eight and five logs and no earth, and round the
 * house lies bare rock that nobody has a pickaxe for.
 * <li>{@code ridge}: the same yard and the lodge with five planks open in the middle of the roof, four blocks from its edge and
 * further. The two builders have twelve planks each and no earth.
 * <li>{@code pick}: the lodge with a cobblestone in the middle of its floor. The builder beside it has no pickaxe, the one at the far
 * wall has. Each has a board for the place.
 * <li>{@code pond}: the lodge without the lowest logs of its west wall. One builder has 25 logs and starts on the edge of a stone in a
 * pond beside the house. It gets back onto the stone or falls in, and no way on foot leads off. The other one, in the yard, has none.
 * <li>{@code crest1}, {@code crest2}, {@code crest3}: the lodge without two to four planks at the edge of its flat ridge, eleven blocks up, each at another
 * place along it, with snow on the roof. Four builders with planks and ten blocks of earth each, which is the climb and nothing for a face.
 * {@code crestleft1} to {@code crestleft3}: the lodge with every block laid, and two such faces left. The four builders have three
 * blocks of earth each. LAB_CREST says when the last block was in and when the house was signed off.
 * <li>{@code perch9}, {@code perch10}, {@code perch11}: one plank is open at the edge of a roof, and no hand reaches a face for it before a temporary
 * block stands beside it. The one builder has the planks and as many blocks of earth as the name says. Ten are just the climb, and nothing is left up there.
 * <li>{@code signoff}: the small house without one plank of its wall, and five builders. The one with the plank is right there. The second
 * comes from ninety blocks away, the third stands on the roof with seven of twenty health, and the last two could go for a furnace of
 * the site on a hill, with eight stones in it that nobody needs. It counts how long the house stays open after the plank is in, and
 * whether anybody is still up on it 400 ticks after that. At four lodges of the 25th the last one on its way home cost 200 to 2,900 ticks.
 * <li>{@code signkiln}: the same with four furnaces of the site. The one on the hill holds two stones that are done and four raw ones without wood, as at a
 * lodge of the 25th that stood open for 1,700 ticks. The others burn, forty-five blocks away and more, and only two of the crew have a pickaxe, so not all can be
 * gone when the house is signed off. Whoever has no work on the house any more lives on as residents do. It ends when no furnace is left. All of them have to be in the packs then, with no fewer stones than they held.
 * <li>{@code lamp}: a hall eight high without its door and without the one block that hangs under its roof, as the last logs of a lodge. The builder in the
 * hall has that block and needs a pillar for it, the one in the yard has the door. LAB_CREST says when the door was in and when the house was signed off.
 * <li>{@code west}: the last five blocks of the west gable, as at two lodges of the 25th, where they took 400 and 830 ticks. One stands in the open vent beside them
 * with two of the bricks and no earth. Another has bricks and no earth, a third earth and no bricks, a fourth both, and a fifth the planks for the top.
 * <li>{@code last}: the lodge without its east door and one plank under the edge of the west gable. A builder at the west wall has the plank and earth for
 * the pillar, one at the corner of the east wall has the door, and two have nothing. LAB_DOOR says how long after the plank the door hung. In 20 lodges that
 * took 104 ticks on average, and 41 in the best of them. {@code lastfire}: two of the crew have a door, all but the first a pickaxe, and six cold furnaces of
 * the site stand behind the house.
 * <li>{@code gable}: the lodge as it hung at 1,236 of 1,240. A builder with 76 planks stands off the middle in the last gap of the east gable, under the
 * finished ridge, with ten blocks down on its one open side. The three cells still open are where it stands. Three mates in the yard have the blocks for them.
 * <li>{@code load}: the planks of {@code crest1} are open, and the one builder up there, at the west end of the roof, has planks and no earth for the face
 * they need. The only way on foot off the roof is a bank of earth at its east end. A mate with nothing stands at the foot of that bank. LAB_DOWN says
 * when the builder is off the roof.
 * <li>{@code sill}: the lodge without its east door, the two panes over that and one plank of the roof, as at r7-n40a. A builder with twelve logs and one plank
 * stands in the opening of the window, four blocks over the floor and five over the yard. The pane beside it is in already. One mate has the panes and the door, one
 * has earth. LAB_DOWN says when the opening is free, and LAB_CREST when the house was signed off. That lodge waited 8,000 ticks for this and never was.
 * <li>{@code sash}: the same, only that the one in the opening has nothing for the house any more and stands a hand's breadth off the middle, as after a fall. It is only in the way.
 * And a hill rises to the height of the window three blocks from the wall, as it did there: a place to step to that nobody gets to.
 * <li>{@code stairs}: the lodge without the ten stairs of its south eave, seven blocks over the yard. The builder on the roof has all ten and eight blocks of earth,
 * a second one up there has boards and none of the stairs, and a third stands in the yard behind the house with earth. A stair turns with whoever lays it, so it
 * counts where that one stands. {@code stairs3}: only the three that were open at the end of r7-n47a, where they took 860 ticks, and the builder has three.
 * <li>{@code eave}, {@code eave3}: the same with a crew that has built the rest and seen it. In {@code stairs} it comes back after a restart and knows no footing in
 * the yard behind the house, so nobody there gets as far as the first stair.
 * <li>{@code posts}: a floor of nine by nine with a post three high in each corner, and the last log of every one is open. One builder on the floor has the four logs and
 * four blocks of earth. The top of the second log is a hand above its eyes. {@code postsbare}: it has no earth.
 * <li>{@code giver}: a floor 28 long with four boards open near one end and four logs open near the other. One builder has all eight and stands in the middle, a little
 * nearer to the boards. The other one stands beside the logs with nothing but earth and asks for some.
 * <li>{@code holder}: the same floor with sixteen boards open at one end and a single log five blocks from them. One builder stands beside the boards and has all of
 * it. The other one is at the far end, fifteen blocks from the log, with nothing but earth.
 * <li>{@code joiner}: the same floor with forty-eight boards open at one end, and two doors, a chest and four stairs at the other. One builder lays the boards and has
 * thirty-six more than those take: twenty for the pieces and the rest for benches. Three mates have a little earth, and one of them a crafting table. LAB_MADE says when the seven pieces from the bench stand. In a house
 * of the 26th twenty-five people claimed the last three doors one after the other and let go of them, with fifty boards beside them, and the doors came 900 ticks later. In {@code joinlog}
 * the first one has all of that as logs.
 * <li>{@code hand}: the lodge without the eight slabs at the two ends of its flat ridge, four on each side. Two builders are up there, twenty blocks apart. One has all
 * eight, the other has only earth and stands beside four of the cells. The way between them leads over the roof.
 * <li>{@code ridgein}: the same a little earlier. The three planks of the ridge round that gap are open as well, and two of the mates are up on the roof.
 * <li>{@code row}: the west end of the south eaves as it was in a full store of the 26th when its first board could go in. Eight boards lie there one behind the other, and
 * five logs of the wall with seven boards over them beside it. The stair before the first board is open too, and the one with the stairs is at it. Ten people stand and carry what they did then: one has 48 boards and is up on the far end of the roof,
 * others are nearer with two to eight. In that house the eight boards took 820 ticks and went through four hands. LAB_ROW says when each of them was laid.
 * </ul>
 */
public final class ClickProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CREW = Roster.SLOTS;
    private static final int GROUND = -51, HANDS = 3;
    private static final String CASE = System.getProperty("olympus.test.labCase", "tail");
    private static final boolean ALL = CASE.equals("all");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);
    private static final List<String> SITES = ALL ? List.of("empty", "empty", "ground", "ground", "beam", "glass", "tail", "tail")
            : CASE.contains(",") ? List.of(CASE.split(",")) : java.util.Collections.nCopies(Integer.getInteger("olympus.test.labCopies", 3), CASE);

    /** One situation: a drawing, the cells that are still open, and what each worker holds. */
    private record Scene(SchematicProbe.Spec spec, SchematicPlan plan, java.util.Set<BlockPos> gaps, Map<String, Integer> kit) {}

    /** The open roof plank, and where a builder stands who is up there already: eight blocks away, on the flat top. */
    private static final BlockPos PLANK = new BlockPos(12, 10, 3), ON_ROOF = new BlockPos(20, 12, 6);

    private static boolean roof(String name) { return name.matches("(roof|yard|pair|carry)3?"); }
    private static boolean dirt(String name) { return name.equals("column") || name.equals("away"); }
    private static boolean closed(String name) { return name.matches("shut|drift|meet|hall|lamp|frame|edge"); }
    private static boolean roofless(String name) { return name.matches("lid|pen|guest"); }
    private static boolean loft(String name) { return name.equals("loft"); }
    private static boolean purlin(String name) { return name.equals("purlin") || name.equals("ridge"); }
    private static boolean kiln(String name) { return name.equals("kiln") || name.equals("chase"); }
    private static boolean crest(String name) { return name.matches("crest(left)?[123]"); }
    /** Blocks of earth in the pack beside the wall, or 0 for another case. */
    private static int perch(String name) { return name.startsWith("perch") ? Integer.parseInt(name.substring(5)) : 0; }
    /** Where planks at the edge of the flat ridge are open. The first two sets were still open at the end of played lodges. */
    private static List<BlockPos> crestAt(String name) {
        return (switch (name.charAt(name.length() - 1)) {
            case '1' -> List.of(4, 15);
            case '2' -> List.of(17, 18, 19, 20);
            default -> List.of(9, 10, 11);
        }).stream().map(x -> new BlockPos(x, 11, 4)).toList();
    }
    private static boolean gable(String name) { return name.equals("gable") || name.equals("ridgein"); }
    private static boolean last(String name) { return name.equals("last") || name.equals("lastfire"); }
    private static boolean load(String name) { return name.equals("load"); }
    private static boolean lip(String name) { return name.equals("lip") || name.equals("lipover"); }
    /** A stair of the south eave, and how far from its north side the middle of the body is. The lower half begins at .5, and a body is .6 wide. */
    private static final BlockPos LIP = new BlockPos(11, 7, 13);
    private static final double ON_LIP = .84, OVER_LIP = 1.19;
    private static boolean stairs(String name) { return name.matches("(stairs|eave)3?"); }
    /** The crew has built this house and seen all of it. */
    private static boolean toured(String name) { return sill(name) || name.startsWith("eave") || last(name); }
    private static boolean posts(String name) { return name.startsWith("posts"); }
    private static boolean giver(String name) { return name.equals("giver") || name.equals("holder"); }
    private static boolean joiner(String name) { return name.equals("joiner") || name.equals("joinlog"); }
    private static boolean sill(String name) { return name.equals("sill") || name.equals("sash"); }
    /** Where the pane and the door belong and where the last plank goes, and what each of the three has. */
    private static final BlockPos SILL = new BlockPos(23, 5, 6);
    private static final java.util.Set<BlockPos> LAST = java.util.Set.of(SILL, SILL.above(), new BlockPos(23, 1, 6), new BlockPos(23, 2, 6), new BlockPos(22, 9, 11));
    private static final List<Map<String, Integer>> IDLE = List.of(Map.of("spruce_log", 12), Map.of("glass", 2, "spruce_door", 1, "spruce_planks", 1), Map.of("dirt", 32));
    private static final List<Map<String, Integer>> THREE = List.of(Map.of("spruce_log", 12, "spruce_planks", 1), Map.of("glass", 2, "spruce_door", 1), Map.of("dirt", 32));
    private static int hands(String name) { return name.equals("row") ? ROWERS.size() : load(name) || giver(name) ? 2 : name.equals("west") || name.equals("edge") ? 5 : name.equals("lamp") || name.equals("porch") || sill(name) || stairs(name) ? 3 : perch(name) > 0 || posts(name) ? 1 : crest(name) || gable(name) || last(name) || joiner(name) ? 4 : post(name) || sign(name) ? 5 : name.equals("vent") || name.equals("hand") || name.equals("moat") || name.equals("pick") || name.equals("pond") || purlin(name) ? 2 : closed(name) || roofless(name) ? 2 : kiln(name) || loft(name) ? 3 : !roof(name) ? HANDS : name.startsWith("pair") || name.startsWith("carry") ? 2 : 1; }

    private static boolean sign(String name) { return name.equals("signoff") || name.equals("signkiln"); }
    private static boolean post(String name) { return name.equals("post") || name.equals("face"); }

    /** The last log of a corner post, the block above it, and the one that hangs over the yard behind that. */
    private static final java.util.Set<BlockPos> POST = java.util.Set.of(new BlockPos(5, 3, 5), new BlockPos(5, 4, 5), new BlockPos(5, 4, 6));

    /** Two logs under the third roof course, and three of its planks. */
    private static final java.util.Set<BlockPos> PURLIN = java.util.Set.of(PLANK.below(), PLANK.below().east(), PLANK, PLANK.east(), PLANK.east(2));

    /** Five planks of the flat top in the middle of the lodge. */
    private static final java.util.Set<BlockPos> RIDGE = java.util.Set.of(new BlockPos(17, 11, 5), new BlockPos(16, 11, 6), new BlockPos(17, 11, 6),
            new BlockPos(18, 11, 6), new BlockPos(17, 11, 7));

    /** The last gap in the east gable of the lodge, what is open there at the end, and the ridge that closed over it. */
    private static final BlockPos GAP = new BlockPos(23, 10, 5);
    private static final java.util.Set<BlockPos> GABLE = java.util.Set.of(GAP, GAP.above(), GAP.above().east()),
            OVER = java.util.Set.of(GAP.above().north(), GAP.above().south(), GAP.above().west());

    /** The end of the west gable beside its vent, and what each of the five has in the pack. */
    private static final java.util.Set<BlockPos> WEST = java.util.Set.of(new BlockPos(2, 9, 8), new BlockPos(2, 10, 8), new BlockPos(2, 10, 9), new BlockPos(2, 11, 8), new BlockPos(2, 11, 9));
    private static final List<Map<String, Integer>> WESTERN = List.of(Map.of("stone_bricks", 2), Map.of("stone_bricks", 3), Map.of("dirt", 12), Map.of("stone_bricks", 4, "dirt", 8), Map.of("spruce_planks", 13));

    /** Under the edge of the roof, over the yard before the west gable. */
    private static final BlockPos VERGE = new BlockPos(0, 9, 11);
    /** On the wall in the open gable of the lodge. */
    private static final BlockPos VENT = new BlockPos(2, 8, 6);
    /** A stone with water on all sides, one block deep. */
    private static final BlockPos STONE = new BlockPos(-5, -1, 1);
    /** In the middle of the hall floor. */
    private static final BlockPos BOARD = new BlockPos(12, 0, 6);

    /** What each of the five holds in the case post. The last one gets the log, and still has a long way to go. */
    private static final List<Map<String, Integer>> PACKS = List.of(Map.of(), Map.of(),
            Map.of("sandstone", 3, "cobblestone", 26, "stone_pickaxe", 1), Map.of("wooden_pickaxe", 1), Map.of());

    /** The last block of {@link #POST}, and the ticks after which the log comes without a face as well. */
    private static final BlockPos EAVES = new BlockPos(5, 4, 6);
    private static final int LATE = 1500;
    /** The three that burn, and ticks after the sign-off by which somebody has to have taken the last one along. */
    private static final List<BlockPos> FIRES = List.of(new BlockPos(-8, 0, 45), new BlockPos(9, 0, 48), new BlockPos(0, 0, -46));
    private static final int AFTER = 2_400;
    /** Ticks that a house may stay open after its last block. */
    private static final int SIGNED = 300;
    /** The stone face under {@link #EAVES}. */
    private static final BlockPos FACE = EAVES.below();

    /** In the case moat, the one open plank of the wall, and the step in the pool. */
    private static final BlockPos PLUG = new BlockPos(0, 2, 3), ISLE = new BlockPos(3, 0, -14);

    /** The boards of the eaves in the scene {@code row}. */
    private static boolean eaves(BlockPos at) { return at.getZ() == 13 && at.getY() == 7 && at.getX() <= 7; }

    /** The stair of the eaves that the row goes on from. Nobody walks out onto the boards from there before it is in. */
    private static final BlockPos STAIR = new BlockPos(8, 7, 13);

    /** Somebody of the scene {@code row}: the column, whether up on the roof, and the boards and logs in the pack. */
    private record Rower(int x, int z, boolean up, int boards, int logs) {}
    private static final List<Rower> ROWERS = List.of(new Rower(22, 4, true, 48, 0), new Rower(16, 9, true, 4, 0), new Rower(22, 18, false, 3, 0), new Rower(7, 15, false, 32, 0),
            new Rower(-1, 11, false, 6, 0), new Rower(21, -7, false, 8, 0), new Rower(10, 14, false, 4, 11), new Rower(4, 3, true, 0, 15), new Rower(2, 6, true, 0, 16), new Rower(3, 10, true, 2, 9));

    private static final class Run {
        /** When each open cell of the scene {@code row} was laid. */
        final Map<BlockPos, Integer> laidAt = new java.util.TreeMap<>(java.util.Comparator.comparing((BlockPos at) -> at.getZ() * 100 + at.getY()).thenComparing(at -> -at.getX()));
        final int number;
        final String scene;
        final BlockPos origin;
        final List<Agent> crew = new ArrayList<>();
        SchematicBuild build;
        int builtAt = -1, signed = -1, lastPaidAt, longest, paid, due, downAt = -1, ovens = -1, goneAt;
        String wrong = "";
        boolean shut, toured;
        /** Who still waits for the order, see the case meet. */
        Agent late;
        /** Those who live on as residents, see the case signkiln. */
        final java.util.Set<Agent> free = new java.util.HashSet<>();
        /** Stands in the room and belongs to no crew, see the case guest. */
        Agent guest;
        SchematicProbe.Spec spec;
        java.util.Set<BlockPos> gaps = java.util.Set.of();
        Run(int number, String scene, BlockPos origin) { this.number = number; this.scene = scene; this.origin = origin; }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, ready, age = -1;
    private AimProbe clicks = ALL ? new AimProbe() : null;
    private boolean missed;

    @Override public int limit() { return BUDGET + 4000; }

    /** The analysed plan of a fixture. */
    static SchematicPlan plan(SchematicProbe.Spec spec, List<SchematicMaterials.Recipe> recipes) {
        var palette = new ArrayList<>(List.of("minecraft:air"));
        var cells = new short[spec.w() * spec.h() * spec.l()];
        spec.blocks().forEach((at, state) -> {
            if (!palette.contains(state)) palette.add(state);
            cells[(at.getY() * spec.l() + at.getZ()) * spec.w() + at.getX()] = (short) palette.indexOf(state);
        });
        return SchematicPlan.analyze(spec.name(), new SchematicFile.Model("schem", spec.w(), spec.h(), spec.l(), palette, cells,
                spec.blocks().size(), 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1), recipes, Map.of());
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (clicks != null) {
            try {
                if (clicks.tick(server, command)) clicks = null;
            } catch (AssertionError failure) {
                LOG.error("LAB_RESULT case=aim failed", failure);
                missed = true;
                clicks = null;
            }
            return false;
        }
        int hands = SITES.stream().mapToInt(ClickProbe::hands).sum();
        if (++ticks == 1) {
            check(hands >= 1 && hands <= CREW.size(), "Too many sites");
            for (int i = 0; i < hands; i++) if (player(server, new Agent(CREW.get(i), CREW.get(i))) == null) command.accept("spawn " + CREW.get(i));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            tasks = StockProbe.tasks();
            return false;
        }
        // A join takes as long as it takes.
        if (ready == 0) {
            for (int i = 0; i < hands; i++) if (player(server, new Agent(CREW.get(i), CREW.get(i))) == null) return false;
            ready = ticks;
            for (int i = 0; i < hands; i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
            }
        }
        if (ticks == ready + 20) stage(server, level);
        if (ticks < ready + 60) return false;
        if (++age == 0) for (var run : runs) for (var agent : run.crew) {
            // Whoever is well fed heals a little before it begins.
            if (run.scene.equals("vent") && agent == run.crew.getFirst()) player(server, agent).setHealth(18);
            if (sign(run.scene) && agent == run.crew.get(2)) player(server, agent).setHealth(7);
            if (agent != run.late) start(server, run, agent);
        }
        boolean over = true;
        for (var run : runs) {
            if (run.builtAt >= 0) continue;
            for (var agent : run.crew) {
                var p = player(server, agent);
                check(p != null && p.isAlive(), "Lost " + agent.alias());
                p.getFoodData().setFoodLevel(run.scene.equals("vent") ? 17 : 20);
            }
            if (run.late != null && player(server, run.crew.getFirst()).blockPosition().equals(run.origin.offset(DOOR))) {
                LOG.info("LAB_MEET site={} age={} open={}", run.number, age, level.getBlockState(run.origin.offset(DOOR)).getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
                start(server, run, run.late);
                run.late = null;
            }
            if (run.guest != null && age == STAY) {
                LOG.info("LAB_GUEST site={} age={} laid={}", run.number, age, run.build.stats().paid());
                put(player(server, run.guest), run.origin.offset(-12, 0, -12));
            }
            // Whoever has built the walls has seen the rooms.
            if (toured(run.scene) && !run.toured && ClickAudit.get(run.build, "sight") instanceof SchematicSight sight) {
                run.toured = true;
                for (var at : BlockPos.betweenClosed(run.origin.offset(-3, -1, -3), run.origin.offset(28, 13, 16))) sight.learn(at);
            }
            if ((load(run.scene) || sill(run.scene) || lip(run.scene)) && run.downAt < 0 && player(server, run.crew.getFirst()).getY() < run.origin.getY() + 3) {
                run.downAt = age;
                LOG.info("LAB_DOWN site={} age={} at={}", run.number, age, player(server, run.crew.getFirst()).blockPosition().subtract(run.origin).toShortString());
            }
            if (run.scene.equals("row")) for (var at : run.gaps) if (!run.laidAt.containsKey(at) && !level.getBlockState(run.origin.offset(at)).canBeReplaced()
                    && level.getBlockState(run.origin.offset(at)).getBlock() != net.minecraft.world.level.block.Blocks.DIRT) run.laidAt.put(at.immutable(), age);
            int paid = run.build.stats().paid();
            if (paid > run.paid) {
                if (last(run.scene)) LOG.info("LAB_DOOR case={} site={} age={} after={}", run.scene, run.number, age, age - run.lastPaidAt);
                run.paid = paid;
                run.lastPaidAt = age;
            }
            run.longest = Math.max(run.longest, age - run.lastPaidAt);
            if (run.signed < 0 && run.build.built()) run.signed = age;
            if (age % 200 == 0) LOG.info("LAB_PROGRESS site={} age={} left={} crew={}", run.number, age, run.build.open(12), run.build.actions());
            if (purlin(run.scene) && age % 200 == 0) LOG.info("LAB_PACKS site={} age={} {}", run.number, age, run.crew.stream()
                    .map(agent -> agent.alias() + "=" + new java.util.TreeMap<>(SchematicSupply.held(player(server, agent)))).toList());
            if (post(run.scene) && !run.shut) {
                boolean face = java.util.Arrays.stream(net.minecraft.core.Direction.values()).anyMatch(side -> level.getBlockState(run.origin.offset(EAVES).relative(side))
                        .is(net.minecraft.world.level.block.Blocks.COBBLESTONE));
                if (face || age >= LATE) {
                    run.shut = true;
                    give(player(server, run.crew.getLast()), "spruce_log", 1);
                    LOG.info("LAB_FACE site={} age={} face={}", run.number, age, face);
                }
            }
            if (post(run.scene) && age % 100 == 50) LOG.info("LAB_POST site={} age={} held={} standing={}", run.number, age, run.build.held(4), run.build.standing(6));
            if (kiln(run.scene) && !run.shut) shutBehind(level, run, player(server, run.crew.getFirst()));
            if (sign(run.scene) && run.build.built() && age < BUDGET) {
                if (run.signed == age) {
                    LOG.info("LAB_SIGNOFF site={} age={} after={} crew={}", run.number, age, age - run.lastPaidAt, run.crew.stream().map(agent -> agent.alias() + "@"
                            + player(server, agent).blockPosition().subtract(run.origin).toShortString() + " " + tasks.state(agent)).toList());
                }
                if (run.scene.equals("signkiln")) {
                    for (var agent : run.crew) if (!run.free.contains(agent) && !tasks.busy(agent)) {
                        run.free.add(agent);
                        command.accept("mode " + agent.alias() + " civilization");
                    }
                    int left = ovens(level, run);
                    if (left != run.ovens) LOG.info("LAB_OVENS site={} age={} after={} left={} crew={}", run.number, age, age - run.signed, run.ovens = left,
                            run.crew.stream().map(agent -> agent.alias() + " " + tasks.state(agent)).toList());
                    // The last one has to land in the pack.
                    if (left > 0) run.goneAt = age;
                    if (age < (left > 0 ? run.signed + AFTER : run.goneAt + 60)) {
                        over = false;
                        continue;
                    }
                } else
                if (age < run.signed + 400 && run.crew.stream().anyMatch(agent -> tasks.busy(agent) || onHouse(player(server, agent), run))) {
                    over = false;
                    continue;
                }
            }
            if (joiner(run.scene) && run.downAt < 0 && BENCHED.keySet().stream().noneMatch(at -> level.getBlockState(run.origin.offset(at)).canBeReplaced())) {
                run.downAt = age;
                LOG.info("LAB_MADE case={} site={} age={}", run.scene, run.number, age);
            }
            if (run.build.built() || age >= BUDGET) {
                if (run.scene.equals("row")) LOG.info("LAB_ROW site={} eaves={} all={} each={}", run.number, run.laidAt.entrySet().stream().filter(e -> eaves(e.getKey())).mapToInt(Map.Entry::getValue).max().orElse(-1),
                        run.laidAt.values().stream().mapToInt(i -> i).max().orElse(-1), run.laidAt.entrySet().stream().map(e -> e.getKey().toShortString().replace(" ", "") + "=" + e.getValue()).toList());
                run.wrong = wrong(server, run);
                if (perch(run.scene) > 0 || run.scene.equals("lamp") || run.scene.equals("porch") || sill(run.scene) || stairs(run.scene) || posts(run.scene) || giver(run.scene) || joiner(run.scene) || run.scene.equals("hand") || last(run.scene) || run.scene.equals("west")) LOG.info("LAB_CREST case={} site={} last={} signed={} wrong=\"{}\"", run.scene, run.number, run.lastPaidAt, age, run.wrong);
                if (crest(run.scene)) {
                    for (var cell : crestAt(run.scene)) if (!level.getBlockState(run.origin.offset(cell).north()).canBeReplaced()) run.wrong = "a face is left on the ridge";
                    LOG.info("LAB_CREST case={} site={} last={} signed={} wrong=\"{}\"", run.scene, run.number, run.lastPaidAt, age, run.wrong);
                }
                if (closed(run.scene) || kiln(run.scene) || run.scene.equals("bank") || roofless(run.scene) || sign(run.scene)) LOG.info("LAB_SHUT case={} site={} ticks={} wrong=\"{}\"", run.scene, run.number, age, run.wrong);
                report(level, run);
            }
            else over = false;
        }
        if (!over) return false;
        for (var run : runs) for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        LOG.info("LAB_TOTAL case={} sites={} built={} work={} {}", CASE, runs.size(), runs.stream().filter(r -> r.build.built()).count(),
                runs.stream().map(r -> r.scene + "=" + (r.build.built() ? String.valueOf(r.builtAt) : "never")).toList(), SchematicPlace.stats.line());
        check(!missed, "A single click went wrong");
        check(Boolean.getBoolean("olympus.test.labReport") || runs.stream().allMatch(r -> r.build.built() && r.wrong.isEmpty()), "Work was left open");
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        var recipes = SchematicRecipes.capture(server);
        var archive = new SchematicArchive(Path.of("click-probe.json"));
        var scenes = new java.util.HashMap<String, Scene>();
        int next = 0;
        for (int i = 0; i < SITES.size(); i++) {
            var scene = scenes.computeIfAbsent(SITES.get(i), name -> scene(name, recipes));
            var run = new Run(i + 1, SITES.get(i), new BlockPos(100 + 64 * i, GROUND, 0));
            var spec = scene.spec();
            run.spec = spec;
            run.gaps = scene.gaps();
            var plan = scene.plan();
            var done = new BitSet();
            spec.blocks().forEach((at, state) -> {
                if (!scene.gaps().contains(at)) level.setBlock(run.origin.offset(at), TwinStage.state(state), 18);
            });
            for (int t = 0; t < plan.targets.size(); t++) {
                var at = plan.targets.get(t);
                if (!scene.gaps().contains(new BlockPos(at.x(), at.y(), at.z()))) done.set(t);
            }
            run.due = plan.targets.size() - done.cardinality();
            check(run.due > 0 || closed(run.scene) || kiln(run.scene) || run.scene.startsWith("crestleft"), "Nothing to build");
            // What the crew remembers of the house after a restart.
            var temporary = new ArrayList<List<Integer>>();
            for (var cell : left(run.scene)) {
                var at = run.origin.offset(cell);
                boolean snow = run.scene.equals("drift");
                level.setBlock(at, (snow ? net.minecraft.world.level.block.Blocks.SNOW : run.scene.equals("face") ? net.minecraft.world.level.block.Blocks.COBBLESTONE : net.minecraft.world.level.block.Blocks.DIRT).defaultBlockState(), 18);
                if (!snow) temporary.add(List.of(at.getX(), at.getY(), at.getZ()));
            }
            var receipt = new SchematicArchive.Site(plan.fingerprint, spec.name(), run.origin.getX(), run.origin.getY(), run.origin.getZ(),
                    spec.w(), spec.h(), spec.l(), plan.targets.size(), SchematicArchive.encode(done), temporary, false, true);
            if (load(run.scene)) for (int x = 0; x < 7; x++) for (int z = -2; z <= 3; z++) for (int y = 0; y < 7 - x; y++)
                level.setBlock(run.origin.offset(26 + x, y, z), (y == 6 - x ? net.minecraft.world.level.block.Blocks.GRASS_BLOCK
                        : net.minecraft.world.level.block.Blocks.DIRT).defaultBlockState(), 18);
            if (roof(run.scene) || crest(run.scene)) snow(level, run.origin, spec, i);
            if (kiln(run.scene)) behind(level, run.origin);
            if (purlin(run.scene)) rock(level, run.origin, spec);
            if (sign(run.scene)) hill(level, run.origin);
            if (run.scene.equals("signkiln")) burn(level, run.origin);
            if (run.scene.equals("lastfire")) for (int j = 0; j < 6; j++) cold(level, run.origin, run.origin.offset(7 + 2 * j, 0, 19));
            if (run.scene.equals("pond")) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0)
                level.setBlock(run.origin.offset(STONE).offset(x, 0, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), 18);
            if (run.scene.equals("pick"))
                level.setBlock(run.origin.offset(BOARD), net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState(), 18);
            if (loft(run.scene)) for (int y = 0; y < LOFT.getY(); y++) level.setBlock(run.origin.offset(LOFT.atY(y)), net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState(), 18);
            if (run.scene.equals("moat")) {
                for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = 1; y <= 3; y++)
                    level.setBlock(run.origin.offset(ISLE).offset(x, -y, z), (y == 3 || x == 0 && z == 0 ? net.minecraft.world.level.block.Blocks.STONE
                            : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState(), 18);
            }
            if (run.scene.equals("sash")) for (int x = 3; x <= 6; x++) for (int z = 1; z <= 3; z++) for (int y = 0; y < SILL.getY(); y++)
                level.setBlock(run.origin.offset(SILL.atY(y)).offset(x, 0, z), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
            if (run.scene.equals("bank")) for (int x = -3; x < 18; x++) for (int y = 0; y < 4; y++) for (int z = 1; z <= 4; z++) for (int at : new int[]{-z, 10 + z})
                level.setBlock(run.origin.offset(x, y, at), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
            if (run.scene.equals("pen") || run.scene.equals("guest")) for (int x = 1; x <= 5; x++) for (int y = 0; y < 3; y++) for (int z = 1; z <= 3; z++)
                level.setBlock(run.origin.offset(x, y, -z), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
            for (int k = 0; k < hands(run.scene); k++) {
                var agent = new Agent(CREW.get(next), CREW.get(next++));
                if (run.scene.equals("guest") && k == 0) run.guest = agent;
                else run.crew.add(agent);
                var p = player(server, agent);
                p.getInventory().clearContent();
                if (post(run.scene)) {
                    PACKS.get(k).forEach((id, count) -> give(p, id, count));
                    put(p, k == 4 ? run.origin.offset(2, 0, -60) : run.origin.offset(-2 + 2 * k, 0, k == 0 ? -3 : 9));
                    continue;
                }
                if (run.scene.equals("vent")) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, k == 0 ? run.origin.offset(VENT) : run.origin.offset(-5, 0, 6));
                    continue;
                }
                if (lip(run.scene)) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, k == 0 ? run.origin.offset(LIP) : run.origin.offset(-5, 0, 6));
                    if (k == 0) {
                        p.snapTo(p.position().add(0, .5, (run.scene.equals("lip") ? ON_LIP : OVER_LIP) - .5));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                if (run.scene.equals("west")) {
                    WESTERN.get(k).forEach((id, count) -> give(p, id, count));
                    put(p, run.origin.offset(List.of(VENT, new BlockPos(-4, 0, 9), new BlockPos(14, 0, -4), new BlockPos(1, 0, 22), new BlockPos(10, 0, 18)).get(k)));
                    continue;
                }
                if (sill(run.scene)) {
                    (run.scene.equals("sash") ? IDLE : THREE).get(k).forEach((id, count) -> give(p, id, count));
                    put(p, run.origin.offset(k == 0 ? SILL : new BlockPos(28, 0, 2 + 4 * k)));
                    if (k == 0 && run.scene.equals("sash")) {
                        p.snapTo(p.position().add(.2, 0, .15));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                if (load(run.scene)) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, run.origin.offset(k == 0 ? new BlockPos(3, 12, 6) : new BlockPos(35, 0, 0)));
                    continue;
                }
                if (gable(run.scene)) {
                    if (k == 0) give(p, "spruce_planks", 64);
                    if (k == 0) give(p, "spruce_planks", 12);
                    else scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, run.origin.offset(k == 0 ? GAP : k > 1 && run.scene.equals("ridgein") ? ON_ROOF.west(2 * k) : new BlockPos(27, 0, 3 + 2 * k)));
                    if (k == 0) {
                        p.snapTo(p.position().add(.29, 0, 0));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                if (run.scene.equals("pond")) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, k == 0 ? run.origin.offset(STONE).above() : run.origin.offset(-4, 0, 9));
                    if (k == 0) {
                        p.snapTo(p.position().add(.74, 0, 0));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                if (run.scene.equals("pick")) {
                    scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k == 1) give(p, "wooden_pickaxe", 1);
                    put(p, run.origin.offset(9 + 6 * k, 1, 5));
                    continue;
                }
                if (sign(run.scene)) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k > 2) give(p, "iron_pickaxe", 1);
                    put(p, k == 1 ? run.origin.offset(3, 0, 90) : k == 2 ? run.origin.offset(4, 5, 4) : run.origin.offset(-2 + k, 0, -3));
                    continue;
                }
                if (last(run.scene)) {
                    boolean fire = run.scene.equals("lastfire");
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k == 1 || k == 2 && fire) give(p, "spruce_door", 1);
                    if (k > 0 && fire) give(p, "iron_pickaxe", 1);
                    put(p, run.origin.offset(k == 0 ? new BlockPos(-3, 0, 9) : new BlockPos(23 - 5 * (k - 1), 0, 14 + k / 2)));
                    continue;
                }
                if (run.scene.equals("hand")) {
                    if (k == 0) give(p, "spruce_slab", run.due);
                    give(p, "dirt", 8);
                    put(p, run.origin.offset(k == 0 ? new BlockPos(2, 12, 6) : new BlockPos(22, 12, 6)));
                    continue;
                }
                if (joiner(run.scene)) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    else give(p, "dirt", 4);
                    if (k == 1) give(p, "crafting_table", 1);
                    put(p, run.origin.offset(k == 0 ? new BlockPos(14, 1, 2) : new BlockPos(16 + 2 * k, 1, 2)));
                    continue;
                }
                if (run.scene.equals("row")) {
                    var who = ROWERS.get(k);
                    give(p, "spruce_planks", who.boards());
                    give(p, "spruce_log", who.logs());
                    if (who.boards() == 32) give(p, "spruce_stairs", 1);
                    scene.kit().forEach((id, count) -> give(p, id, count));
                    int feet = who.up() ? 1 + spec.blocks().keySet().stream().filter(at -> at.getX() == who.x() && at.getZ() == who.z()).mapToInt(BlockPos::getY).max().orElseThrow() : 0;
                    put(p, run.origin.offset(who.x(), feet, who.z()));
                    continue;
                }
                if (giver(run.scene)) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    else give(p, "dirt", 4);
                    put(p, run.origin.offset(run.scene.equals("holder") ? k == 0 ? 6 : 26 : k == 0 ? 13 : 23, 1, 2));
                    continue;
                }
                if (posts(run.scene)) {
                    scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, run.origin.offset(4, 1, 4));
                    continue;
                }
                if (stairs(run.scene)) {
                    if (k == 0) give(p, "spruce_stairs", run.due);
                    if (k == 1) give(p, "spruce_planks", 12);
                    if (k != 1) give(p, "dirt", 8 + 4 * k);
                    put(p, run.origin.offset(k == 2 ? new BlockPos(6, 0, -5) : ON_ROOF.west(4 * k)));
                    continue;
                }
                if (run.scene.equals("porch")) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k == 1) give(p, "oak_door", 1);
                    put(p, run.origin.offset(k == 0 ? new BlockPos(-3, 0, 12) : new BlockPos(3 * k, 0, -3)));
                    continue;
                }
                if (run.scene.equals("lamp")) {
                    scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k < 2) give(p, k == 0 ? "oak_planks" : "oak_door", 1);
                    put(p, run.origin.offset(k == 0 ? new BlockPos(2, 1, 4) : new BlockPos(1 + 3 * k, 0, -10)));
                    continue;
                }
                if (run.scene.equals("edge")) {
                    put(p, run.origin.offset(k == 0 ? EDGE.offset(-1, 1, 0) : EDGE.offset(k - 2, 0, k % 2 == 0 ? 3 : -3)));
                    if (k == 0) {
                        p.snapTo(p.position().add(.35, 0, 0));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                boolean up = roof(run.scene) && !run.scene.startsWith("yard") && k == 0;
                if (loft(run.scene) ? k == 0 : up || !run.scene.startsWith("carry") && !(roofless(run.scene) && k == 0)) scene.kit().forEach((id, count) -> give(p, id, count));
                if (loft(run.scene) && k == 1) give(p, "oak_planks", 10);
                if (run.scene.equals("purlin")) give(p, "spruce_log", k == 0 ? 8 : 5);
                if (run.scene.equals("ridge")) give(p, "spruce_planks", 12);
                give(p, "dirt", Integer.getInteger("olympus.test.labDirt", 0));
                var at = up ? run.origin.offset(ON_ROOF) : loft(run.scene) && k == 0 ? run.origin.offset(LOFT) : run.scene.equals("bank") ? run.origin.offset(4 + 3 * k, 1, 5) : run.scene.equals("frame") ? run.origin.offset(3, 1, 1 - k) : run.scene.equals("meet") ? run.origin.offset(3 - 2 * k, 1, 4)
                        : roofless(run.scene) && k == 0 ? run.origin.offset(3, 1, 3) : kiln(run.scene) && k > 0 ? run.origin.offset(OVEN).offset(k == 1 ? -2 : 2, 0, 1)
                        : run.origin.offset(1 + 2 * k, 0, run.scene.equals("column") ? -2 : -5);
                if (kiln(run.scene) && (k == 0 || run.scene.equals("kiln"))) give(p, "iron_pickaxe", 1);
                put(p, at);
            }
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, receipt);
            tasks.claims().reserveYard(run.build, run.build.area());
            if (run.scene.equals("meet")) run.late = run.crew.getLast();
            runs.add(run);
        }
    }

    private static void put(EntityPlayerMPFake p, BlockPos at) {
        p.snapTo(Vec3.atBottomCenterOf(at));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static Scene scene(String name, List<SchematicMaterials.Recipe> recipes) {
        var spec = switch (name) {
            case "tail", "post", "face" -> TwinPlans.cottage();
            case "beam" -> beam();
            case "column", "away" -> column();
            case "shut", "drift", "meet", "frame", "edge", "lid", "moat", "signoff", "signkiln" -> shut(false);
            case "pen", "guest" -> pen();
            case "lamp" -> lamp();
            case "porch" -> porch();
            case "bank" -> bank();
            case "kiln", "chase" -> shut(true);
            case "loft" -> closed();
            case "row", "crest1", "crest2", "crest3", "crestleft1", "crestleft2", "crestleft3", "glass", "ground", "empty", "hall", "vent", "lip", "lipover", "pick", "pond", "purlin", "ridge", "gable", "ridgein", "load", "last", "lastfire", "west", "sill", "sash", "stairs", "stairs3", "eave", "eave3", "hand" -> TwinPlans.lodge();
            case "posts", "postsbare" -> posts();
            case "giver" -> giver();
            case "holder" -> holder();
            case "joiner", "joinlog" -> joiner();
            default -> {
                if (perch(name) > 0) yield perch();
                check(roof(name), "Unknown case " + name);
                yield TwinPlans.lodge();
            }
        };
        Map<String, Integer> kit = switch (name) {
            case "tail" -> Map.of("sandstone", 4);
            case "post", "face", "purlin", "ridge", "west", "sill", "sash", "stairs", "stairs3", "eave", "eave3", "hand" -> Map.of();
            case "posts" -> Map.of("spruce_log", 4, "dirt", 4);
            case "postsbare" -> Map.of("spruce_log", 4);
            case "vent", "lip", "lipover" -> Map.of("spruce_door", 3);
            case "giver" -> Map.of("spruce_planks", 4, "spruce_log", 4);
            case "row" -> Map.of("dirt", 8);
            case "holder" -> Map.of("spruce_planks", 16, "spruce_log", 1);
            case "joiner" -> Map.of("spruce_planks", 84);
            case "joinlog" -> Map.of("spruce_log", 21);
            case "pick" -> Map.of("spruce_planks", 1);
            case "load" -> Map.of("spruce_planks", 6);
            case "last", "lastfire" -> Map.of("spruce_planks", 1, "dirt", 10);
            case "gable", "ridgein" -> Map.of("spruce_planks", 6, "spruce_slab", 1, "stone_bricks", 1, "dirt", 24);
            case "pond" -> Map.of("spruce_log", 25);
            case "beam" -> Map.of("spruce_log", 7, "spruce_stairs", 7, "chest", 2);
            case "column", "away" -> Map.of("oak_planks", 1, "oak_door", 1);
            case "loft" -> Map.of("oak_door", 2);
            case "lamp" -> Map.of("dirt", 8);
            case "porch" -> Map.of("oak_planks", 1, "dirt", 16);
            case "shut", "drift", "meet", "frame", "edge", "hall", "kiln", "chase" -> Map.of("dirt", 8);
            case "crest1", "crest2", "crest3" -> Map.of("spruce_planks", 3, "dirt", 10);
            case "crestleft1", "crestleft2", "crestleft3" -> Map.of("dirt", 3);
            case "bank", "moat", "signoff", "signkiln" -> Map.of("oak_planks", 2, "dirt", 16);
            case "lid", "pen", "guest" -> Map.of("oak_planks", 64, "dirt", 16);
            case "glass" -> Map.of("glass", 32);
            case "empty" -> Map.of("spruce_door", 1, "chest", 2, "crafting_table", 1, "furnace", 1);
            case "ground" -> Map.of("spruce_door", 1, "chest", 2);
            default -> perch(name) > 0 ? Map.of("oak_planks", 3, "dirt", perch(name)) : Map.of("spruce_planks", 4);
        };
        java.util.function.BiPredicate<BlockPos, String> open = switch (name) {
            case "post" -> (at, state) -> POST.contains(at);
            case "purlin" -> (at, state) -> PURLIN.contains(at);
            case "ridge" -> (at, state) -> RIDGE.contains(at);
            case "west" -> (at, state) -> WEST.contains(at);
            case "sill", "sash" -> (at, state) -> LAST.contains(at);
            case "gable" -> (at, state) -> GABLE.contains(at);
            case "hand" -> (at, state) -> state.contains("_slab[");
            case "posts", "postsbare" -> (at, state) -> at.getY() == 3;
            case "giver", "holder" -> (at, state) -> at.getY() == 1;
            case "row" -> (at, state) -> eaves(at) || at.equals(STAIR) || at.getZ() == 12 && (at.getY() == 7 && at.getX() >= 2 && at.getX() <= 6 || at.getY() == 8 && at.getX() <= 6);
            case "joiner", "joinlog" -> (at, state) -> at.getY() > 0;
            case "stairs", "eave" -> (at, state) -> at.getZ() == 13 && state.contains("_stairs[");
            case "stairs3", "eave3" -> (at, state) -> at.getZ() == 13 && state.contains("_stairs[") && (at.getX() == 8 || at.getX() > 15);
            case "last", "lastfire" -> (at, state) -> at.equals(VERGE) || at.getX() == 23 && state.contains("_door[");
            case "load" -> (at, state) -> crestAt("crest1").contains(at);
            case "ridgein" -> (at, state) -> GABLE.contains(at) || OVER.contains(at);
            case "pick" -> (at, state) -> at.equals(BOARD);
            case "pond" -> (at, state) -> at.getX() == 2 && at.getY() == 1 && state.contains("_log[");
            case "face" -> (at, state) -> POST.contains(at) && !at.equals(EAVES);
            case "vent", "lip", "lipover" -> (at, state) -> state.contains("_door[");
            case "lamp" -> (at, state) -> at.equals(LAMP) || state.contains("_door[");
            case "porch" -> (at, state) -> at.equals(EAVE) || state.contains("_door[");
            case "moat", "signoff", "signkiln" -> (at, state) -> at.equals(PLUG);
            case "tail" -> (at, state) -> TwinPlans.cottageGaps().contains(at);
            case "beam" -> (at, state) -> at.getY() == 4 || at.getY() == 1 && at.getZ() == 2;
            case "column", "away" -> (at, state) -> at.equals(COLUMN) || state.contains("_door[");
            case "shut", "drift", "meet", "frame", "edge", "hall", "kiln", "chase" -> (at, state) -> false;
            case "bank" -> (at, state) -> at.getY() == 4 && (at.getX() == 0 && at.getZ() == 0 || at.getX() == 14 && at.getZ() == 10);
            case "lid", "pen", "guest" -> (at, state) -> at.getY() == 4 && Math.abs(at.getX() - 3) < 2 && Math.abs(at.getZ() - 3) < 2;
            case "glass" -> (at, state) -> state.endsWith("glass");
            case "empty" -> (at, state) -> state.matches(".*(_door|chest|furnace|crafting_table).*");
            case "ground" -> (at, state) -> state.contains("_door[") || state.contains("chest[");
            case "loft" -> (at, state) -> state.contains("_door[");
            case "crest1", "crest2", "crest3" -> (at, state) -> crestAt(name).contains(at);
            case "crestleft1", "crestleft2", "crestleft3" -> (at, state) -> false;
            default -> perch(name) > 0 ? (at, state) -> PERCH.contains(at) : (at, state) -> at.getY() == PLANK.getY() && at.getZ() == PLANK.getZ()
                    && Math.abs(at.getX() - PLANK.getX()) <= (name.endsWith("3") ? 1 : 0);
        };
        var gaps = spec.blocks().entrySet().stream().filter(e -> open.test(e.getKey(), e.getValue())).map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toSet());
        return new Scene(spec, plan(spec, recipes), gaps, kit);
    }

    /** One or two layers on six of ten columns of the yard and the roof, as in the scene of the two houses. */
    private static void snow(ServerLevel level, BlockPos origin, SchematicProbe.Spec spec, long seed) {
        var random = new java.util.Random(seed * 17 + 3);
        for (int x = -8; x < spec.w() + 8; x++) for (int z = -8; z < spec.l() + 8; z++) {
            double chance = random.nextDouble();
            if (chance > 0.6 || x == ON_ROOF.getX() && z == ON_ROOF.getZ()) continue;
            var at = origin.offset(x, spec.h() + 1, z);
            while (at.getY() > GROUND - 3 && level.getBlockState(at).isAir()) at = at.below();
            var snow = net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, chance < 0.2 ? 2 : 1);
            if (snow.canSurvive(level, at.above())) level.setBlock(at.above(), snow, 18);
        }
    }

    /** Rock in place of the grass and the earth under it, nineteen blocks all round. */
    private static void rock(ServerLevel level, BlockPos origin, SchematicProbe.Spec spec) {
        for (int x = -19; x < spec.w() + 19; x++) for (int z = -19; z < spec.l() + 19; z++) for (int y = -1; y >= -4; y--) {
            var at = origin.offset(x, y, z);
            var state = level.getBlockState(at);
            if (state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || state.is(net.minecraft.world.level.block.Blocks.DIRT))
                level.setBlock(at, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 18);
        }
    }

    /** Four posts on a floor, with nothing over them and nothing between them. */
    private static SchematicProbe.Spec posts() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int y = 1; y <= 3; y++) for (int x : new int[]{0, 8}) for (int z : new int[]{0, 8}) b.put(new BlockPos(x, y, z), "minecraft:spruce_log[axis=y]");
        return new SchematicProbe.Spec("posts", 9, 4, 9, b);
    }

    private static SchematicProbe.Spec giver() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 5; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int z = 0; z < 4; z++) {
            b.put(new BlockPos(2, 1, z), "minecraft:spruce_planks");
            b.put(new BlockPos(26, 1, z), "minecraft:spruce_log[axis=y]");
        }
        return new SchematicProbe.Spec("giver", 28, 2, 5, b);
    }

    /** What the bench makes in the scene {@code joiner}, by where it stands. */
    private static final Map<BlockPos, String> BENCHED = Map.of(new BlockPos(22, 1, 0), "minecraft:spruce_door[facing=north,half=lower,hinge=left,open=false,powered=false]",
            new BlockPos(24, 1, 0), "minecraft:spruce_door[facing=north,half=lower,hinge=left,open=false,powered=false]", new BlockPos(26, 1, 2), "minecraft:chest[facing=west,type=single,waterlogged=false]",
            new BlockPos(20, 1, 4), "minecraft:spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]", new BlockPos(21, 1, 4), "minecraft:spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
            new BlockPos(22, 1, 4), "minecraft:spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]", new BlockPos(23, 1, 4), "minecraft:spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");

    private static SchematicProbe.Spec joiner() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 5; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int x = 1; x <= 12; x++) for (int z = 0; z < 4; z++) b.put(new BlockPos(x, 1, z), "minecraft:spruce_planks");
        BENCHED.forEach((at, state) -> {
            b.put(at, state);
            if (state.contains("half=lower")) b.put(at.above(), state.replace("half=lower", "half=upper"));
        });
        return new SchematicProbe.Spec("joiner", 28, 3, 5, b);
    }

    private static SchematicProbe.Spec holder() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 5; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int x = 1; x <= 4; x++) for (int z = 0; z < 4; z++) b.put(new BlockPos(x, 1, z), "minecraft:spruce_planks");
        b.put(new BlockPos(11, 1, 1), "minecraft:spruce_log[axis=y]");
        return new SchematicProbe.Spec("holder", 28, 2, 5, b);
    }

    /** Nine wide on a floor of planks. The ends of the beam are free, so its first log can get a temporary face there. */
    private static SchematicProbe.Spec beam() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 3; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int y = 1; y <= 3; y++) for (int x : new int[]{1, 7}) b.put(new BlockPos(x, y, 1), "minecraft:spruce_log[axis=y]");
        for (int x = 1; x <= 7; x++) {
            b.put(new BlockPos(x, 4, 1), "minecraft:spruce_log[axis=x]");
            b.put(new BlockPos(x, 4, 0), "minecraft:spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
        }
        b.put(new BlockPos(3, 1, 2), "minecraft:chest[facing=north,type=left,waterlogged=false]");
        b.put(new BlockPos(4, 1, 2), "minecraft:chest[facing=north,type=right,waterlogged=false]");
        return new SchematicProbe.Spec("beam", 9, 5, 3, b);
    }

    /**
     * A house with a porch three high, behind it a roof eleven high, and one plank open at its edge, as at the ridge of the lodge. Every face of the plank is
     * a hand's breadth out of reach from the yard, and the porch keeps everybody that far away. A parapet round the other sides lets nobody up.
     * Two more are open in the row below, so that the builder has been up there and seen the roof before.
     */
    private static SchematicProbe.Spec perch() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 11; x++) for (int z = 0; z < 9; z++) {
            int top = z < 3 ? 3 : x == 0 || x == 10 || z == 8 ? 15 : z == 3 ? 11 : 12;
            for (int y = 0; y < top; y++) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("perch", 11, 15, 9, b);
    }
    private static final java.util.Set<BlockPos> PERCH = java.util.Set.of(new BlockPos(5, 11, 4), new BlockPos(3, 10, 3), new BlockPos(7, 10, 3));

    /** The open cell in the ceiling of {@link #column}, right over the crew's own dirt. */
    private static final BlockPos COLUMN = new BlockPos(3, 4, 3);

    /** One room of seven by seven, three high, under two layers of planks. */
    private static SchematicProbe.Spec column() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, doorway = x == 3 && z == 0 && (y == 1 || y == 2);
            if (y == 0 || y >= 4 || wall && !doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        }
        return new SchematicProbe.Spec("column", 7, 6, 7, b);
    }

    private static final BlockPos DOOR = new BlockPos(3, 1, 0);
    /** What the crew has left in the yard, as high as a table. */
    private static final BlockPos EDGE = new BlockPos(-4, 0, 3);

    /** The crew's own dirt that a restart finds in the house. */
    private static List<BlockPos> left(String name) {
        if (name.equals("moat")) return List.of(ISLE);
        if (name.startsWith("crestleft")) return crestAt(name).stream().limit(2).map(BlockPos::north).toList();
        if (name.equals("face")) return List.of(FACE);
        if (dirt(name)) return java.util.stream.IntStream.rangeClosed(1, COLUMN.getY()).mapToObj(COLUMN::atY).toList();
        if (name.equals("edge")) return List.of(EDGE);
        return !closed(name) || name.equals("meet") || name.equals("lamp") ? List.of() : name.equals("shut") || name.equals("frame") ? List.of(new BlockPos(3, 1, 4))
                : name.equals("drift") ? List.of(new BlockPos(3, 1, 4), new BlockPos(1, 1, 1))
                : List.of(new BlockPos(7, 1, 2), new BlockPos(7, 2, 2), new BlockPos(7, 3, 2));
    }

    /** Where the one with both doors stands. */
    private static final BlockPos LOFT = new BlockPos(-4, 12, 3);

    /** The house of {@link #shut} with a door in both walls, both drawn shut. */
    private static SchematicProbe.Spec closed() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        shut(true).blocks().forEach((at, state) -> b.put(at, state.replace("open=true", "open=false")));
        return new SchematicProbe.Spec("loft", 7, 5, 7, b);
    }

    /** The furnace behind the house, on the ground. */
    private static final BlockPos OVEN = new BlockPos(3, 0, 11);

    /** A wall of stone runs on from the house for 24 blocks to either side. */
    private static void behind(ServerLevel level, BlockPos origin) {
        for (int x = -24; x < 31; x++) for (int y = 0; y < 4; y++) if (x < 0 || x > 6)
            level.setBlock(origin.offset(x, y, 3), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 18);
        var at = origin.offset(OVEN);
        level.setBlock(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 18);
        ((StorageMark) level.getBlockEntity(at)).olympus$placed(Long.MIN_VALUE);
        KilnArchive.of(level).add(at, origin, at.north());
    }

    private static void shutDoors(ServerLevel level, BlockPos origin) {
        for (int z : new int[]{0, 6}) for (int y = 1; y <= 2; y++) {
            var at = origin.offset(3, y, z);
            level.setBlock(at, level.getBlockState(at).setValue(net.minecraft.world.level.block.DoorBlock.OPEN, false), 18);
        }
    }

    private static void shutBehind(ServerLevel level, Run run, EntityPlayerMPFake first) {
        var at = first.position().subtract(Vec3.atLowerCornerOf(run.origin));
        if (at.x < 1 || at.x > 6 || at.z < 2 || at.z > 5) return;
        shutDoors(level, run.origin);
        run.shut = true;
        LOG.info("LAB_BEHIND site={} the doors are shut", run.number);
    }

    /** One room of five by five under a flat roof, with a door in the north wall and no window. With a second one in the south
     * wall both are drawn open, since a crew takes an open door for one that is still missing. */
    private static SchematicProbe.Spec shut(boolean both) {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, door = x == DOOR.getX() && (z == DOOR.getZ() || both && z == 6) && (y == 1 || y == 2);
            if (door) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=" + both + ",powered=false]");
            else if (y == 0 || y == 4 || wall) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec(both ? "through" : "shut", 7, 5, 7, b);
    }

    private static final BlockPos LAMP = new BlockPos(3, 8, 3);

    /** One room of five by five and eight high with a door in the north wall, and one plank that hangs under the middle of its roof. */
    private static SchematicProbe.Spec lamp() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 10; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            var at = new BlockPos(x, y, z);
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, door = x == DOOR.getX() && z == DOOR.getZ() && (y == 1 || y == 2);
            if (door) b.put(at, "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
            else if (y == 0 || y == 9 || wall || at.equals(LAMP)) b.put(at, "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("lamp", 7, 10, 7, b);
    }

    /** The corner of the eaves in {@link #porch}, under which somebody has to climb. */
    private static final BlockPos EAVE = new BlockPos(0, 8, 10);

    /**
     * One high room with a door, under a roof that stands out two blocks on each side. The board at the far corner of the eaves is the last one, and its column
     * stands within the drawing and out of the house. A mate with the door waits on the other side.
     */
    private static SchematicProbe.Spec porch() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 9; y++) for (int z = 0; z < 11; z++) for (int x = 0; x < 11; x++) {
            boolean in = x >= 2 && x <= 8 && z >= 2 && z <= 8, wall = in && (x == 2 || z == 2 || x == 8 || z == 8), door = x == 5 && z == 2 && (y == 1 || y == 2);
            if (door) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
            else if (y == 0 && in || y == 8 || wall) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("porch", 11, 9, 11, b);
    }

    /** How long the visitor stays. */
    private static final int STAY = 600;

    /** The small house with an open doorway in place of the door. */
    private static SchematicProbe.Spec pen() {
        var b = new java.util.LinkedHashMap<>(shut(false).blocks());
        b.values().removeIf(state -> state.contains("_door["));
        return new SchematicProbe.Spec("pen", 7, 5, 7, b);
    }

    /** A room of nine by thirteen places, three high, with a doorway without a door in both long walls. */
    private static SchematicProbe.Spec bank() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) for (int z = 0; z < 11; z++) for (int x = 0; x < 15; x++) {
            boolean wall = x == 0 || z == 0 || x == 14 || z == 10, doorway = x == 7 && (z == 0 || z == 10) && (y == 1 || y == 2);
            if (y == 0 || y == 4 || wall && !doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("bank", 15, 5, 11, b);
    }

    private static final BlockPos HILL = new BlockPos(-18, 3, -18);

    /** Three steps up to a place of five by five, and the furnace on it with a load that is done. */
    private static void hill(ServerLevel level, BlockPos origin) {
        for (int y = 0; y < HILL.getY(); y++) for (int x = y - 5; x <= 5 - y; x++) for (int z = y - 5; z <= 5 - y; z++)
            level.setBlock(origin.offset(HILL.getX() + x, y, HILL.getZ() + z), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
        var at = origin.offset(HILL);
        level.setBlock(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 18);
        var oven = (net.minecraft.world.level.block.entity.FurnaceBlockEntity) level.getBlockEntity(at);
        oven.setItem(2, new ItemStack(net.minecraft.world.item.Items.STONE, 8));
        ((StorageMark) oven).olympus$placed(Long.MIN_VALUE);
        FieldKilns.leave(level, at, true);
        KilnArchive.of(level).add(at, origin, at.north());
    }

    /** A furnace of the site with nothing in it. */
    private void cold(ServerLevel level, BlockPos origin, BlockPos at) {
        level.setBlock(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 18);
        ((StorageMark) level.getBlockEntity(at)).olympus$placed(Long.MIN_VALUE);
        FieldKilns.leave(level, at, true);
        KilnArchive.of(level).add(at, origin, at.north());
        tasks.claims().loads.learn(SiteKiln.cell(at), SiteKiln.cell(origin), SiteKiln.cell(at.north()), false, level.getServer().getTickCount());
    }

    /** Stones without wood on the hill, and three furnaces with eight that burn. */
    private void burn(ServerLevel level, BlockPos origin) {
        int now = level.getServer().getTickCount();
        for (int i = 0; i <= FIRES.size(); i++) {
            var at = origin.offset(i == 0 ? HILL : FIRES.get(i - 1));
            level.setBlock(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 18);
            var oven = (net.minecraft.world.level.block.entity.FurnaceBlockEntity) level.getBlockEntity(at);
            oven.setItem(0, new ItemStack(net.minecraft.world.item.Items.COBBLESTONE, i == 0 ? 4 : 8));
            oven.setItem(1, i == 0 ? ItemStack.EMPTY : new ItemStack(net.minecraft.world.item.Items.OAK_PLANKS, 6));
            oven.setItem(2, i == 0 ? new ItemStack(net.minecraft.world.item.Items.STONE, 2) : ItemStack.EMPTY);
            ((StorageMark) oven).olympus$placed(Long.MIN_VALUE);
            FieldKilns.leave(level, at, true);
            KilnArchive.of(level).add(at, origin, at.north());
            var loads = tasks.claims().loads;
            var kiln = loads.learn(SiteKiln.cell(at), SiteKiln.cell(origin), SiteKiln.cell(at.north()), false, now);
            loads.closed(kiln, "stone", i == 0 ? 2 : 0, i == 0 ? 4 : 8, i == 0 ? 0 : 8, SiteKiln.cell(at.north()), now);
        }
    }

    private static int ovens(ServerLevel level, Run run) {
        return (int) java.util.stream.Stream.concat(java.util.stream.Stream.of(HILL), FIRES.stream())
                .filter(at -> level.getBlockState(run.origin.offset(at)).is(net.minecraft.world.level.block.Blocks.FURNACE)).count();
    }

    /** Over the ground floor and within its walls. */
    private static boolean onHouse(EntityPlayerMPFake p, Run run) {
        var at = p.blockPosition().subtract(run.origin);
        return at.getY() > 2 && at.getX() >= -1 && at.getZ() >= -1 && at.getX() <= run.spec.w() && at.getZ() <= run.spec.l();
    }

    /** What is wrong with a closed house now that the work is over, or nothing. */
    private String wrong(MinecraftServer server, Run run) {
        var level = server.overworld();
        var out = new ArrayList<String>();
        if (sign(run.scene)) {
            int after = run.signed - run.lastPaidAt;
            if (run.signed < 0 || after > SIGNED) out.add(run.signed < 0 ? "never signed off" : "signed off " + after + " ticks after the last block");
            for (var agent : run.crew) if (onHouse(player(server, agent), run)) out.add(agent.alias() + " is still up on the house");
            if (run.scene.equals("signkiln")) {
                int left = ovens(level, run), packed = 0, stones = 0;
                for (var agent : run.crew) {
                    var pack = SchematicSupply.held(player(server, agent));
                    packed += pack.getOrDefault("furnace", 0);
                    stones += pack.getOrDefault("stone", 0) + pack.getOrDefault("cobblestone", 0);
                    LOG.info("LAB_KILN_PACK site={} agent={} furnaces={} stone={}", run.number, agent.alias(), pack.getOrDefault("furnace", 0), pack.getOrDefault("stone", 0));
                }
                LOG.info("LAB_KILNS site={} signed={} ended={} standing={} packed={} stones={}", run.number, run.signed, age, left, packed, stones);
                if (left > 0) out.add(left + " furnaces still stand");
                if (packed + left != 1 + FIRES.size()) out.add(packed + " furnaces in the packs");
                if (left == 0 && stones < 6 + 8 * FIRES.size()) out.add(stones + " stones in the packs");
            }
        }
        if (!closed(run.scene) && !kiln(run.scene) && !roofless(run.scene)) return String.join(", ", out);
        if (run.late != null) out.add("the two never met in the doorway");
        if (kiln(run.scene) && !level.getBlockState(run.origin.offset(OVEN)).isAir()) out.add("the furnace still stands");
        for (var cell : left(run.scene)) if (!level.getBlockState(run.origin.offset(cell)).isAir()) out.add("something at " + cell.toShortString());
        run.spec.blocks().forEach((at, state) -> {
            if (!state.contains("_door[") || kiln(run.scene) && !run.shut) return;
            var door = level.getBlockState(run.origin.offset(at));
            if (!(door.getBlock() instanceof net.minecraft.world.level.block.DoorBlock)) out.add("no door at " + at.toShortString());
            else if (door.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) out.add("an open door at " + at.toShortString());
        });
        // Between the walls. The strip under the eaves of the lodge belongs to the drawing and still is outside.
        var room = !run.scene.equals("hall") ? new net.minecraft.world.phys.AABB(1, 0, 1, 6, roofless(run.scene) ? 4 : 12, 6) : new net.minecraft.world.phys.AABB(3, 0, 2, 23, 12, 12);
        for (var agent : run.crew) if (room.contains(player(server, agent).position().subtract(Vec3.atLowerCornerOf(run.origin)))) out.add(agent.alias() + " is inside");
        return String.join(", ", out);
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), run.build::finished);
    }

    private void report(ServerLevel level, Run run) {
        run.builtAt = age;
        if (run.scene.equals("beam")) LOG.info("LAB_CHEST site={} usable={}", run.number, usable(level, run.origin.offset(3, 1, 2)));
        if (run.scene.equals("ground") || run.scene.equals("empty")) for (int x : new int[]{8, 15}) LOG.info("LAB_CHEST site={} usable={}", run.number, usable(level, run.origin.offset(x, 1, 11)));
        if (run.scene.equals("ground") || run.scene.equals("empty")) for (var at : List.of(new BlockPos(12, 1, 1), new BlockPos(13, 1, 1), new BlockPos(23, 1, 6)))
            LOG.info("LAB_DOOR site={} at={} state={}", run.number, at.toShortString(), level.getBlockState(run.origin.offset(at)));
        var stats = run.build.stats();
        LOG.info("LAB_RESULT case={} site={} built={} ticks={} placed={}/{} longestGap={} {} left={}", run.scene, run.number, run.build.built(), age,
                stats.paid(), run.due, run.longest, stats.line(run.origin), run.build.open(12));
    }

    /** One container of 54 places behind both halves, and nothing that keeps the lid shut. */
    private static String usable(ServerLevel world, BlockPos left) {
        var state = world.getBlockState(left);
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock chest)) return "none: " + state;
        var all = net.minecraft.world.level.block.ChestBlock.getContainer(chest, state, world, left, false);
        return (all == null ? "shut" : all.getContainerSize() + " places") + " " + state + " " + world.getBlockState(left.east());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (count > 0) check(p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count)),
                "Cannot carry " + id);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
