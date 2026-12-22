package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Phase 78 only. Recreate a halted, east-facing receipt before the normal server restore. */
public final class EntranceProbe {
    private final boolean harvest = "harvest".equals(System.getProperty("olympus.test.westComplete"));
    private final boolean west = harvest || Boolean.getBoolean("olympus.test.westComplete");
    private final Agent helper = new Agent("Hermes","Hermes");
    private Skill timber;
    private final List<String> crew = List.of("Atlas", west ? "Ares" : "Hermes", "Athena");
    private static final BlockPos ORIGIN = new BlockPos(-3, -60, -3);
    private Path file;
    private ProjectJournal.Entry prior;
    private BuildLayout layout;
    private boolean invited, sawOpen;
    private int ticks, removed;

    public void prepare(MinecraftServer server) {
        var plan = west ? Blueprint.house("rustic", 7, 7, "oak", 1).onFootings(IntStream.range(0, 9)
                .mapToObj(i -> new Blueprint.Block(i / 3, -1, i % 3, "oak_planks", Blueprint.Role.FOUNDATION)).toList())
                : Blueprint.receipt(7, 7, HouseStyle.generate("rustic", 7, 7, "oak")).rotate(1);
        layout = new BuildLayout(plan, false);
        var paid = IntStream.range(0, plan.blocks().size()).filter(i -> {
            var cell = plan.blocks().get(i);
            return cell.z() == 3 && cell.y() <= 2 || west && (cell.y() == -1 || cell.z() < 3);
        }).boxed().toList();
        check(plan.raised() == west && paid.size() == (west ? 75 : 10), "Wrong saved entrance or west wing");
        prior = new ProjectJournal.Entry(1, "Rustic house", "halted", ORIGIN.getX(), ORIGIN.getY(),
                ORIGIN.getZ(), 7, 7, crew, plan.blocks(), paid);
        file = server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json");
        try {
            Files.writeString(file, new Gson().toJson(prior), StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList();
        if (!invited) {
            invited = true;
            command.accept("spawn " + crew.get(1));
            command.accept("spawn Athena");
        }
        if (ticks == 0 && players.getPlayerCount() != 3) return false;
        var level = server.overworld();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            for (int i = 0; i < 3; i++) {
                var player = players.getPlayerByName("AI." + crew.get(i));
                check(player != null && player.getInventory().isEmpty(), "Wrong crew or stock");
                player.snapTo(Vec3.atBottomCenterOf(at(i == 0 ? 3 : i == 1 ? 0 : 6, 0, -6)));
                player.connection.resetPosition();
                if (i == 0) player.getInventory().add(new ItemStack(Items.STONE_AXE));
                else if (!west) player.getInventory().add(new ItemStack(Items.OAK_LOG, 64));
            }
            for (int i : prior.verified()) {
                var b = prior.cells().get(i);
                var pos = ORIGIN.offset(b.x(), b.y(), b.z());
                if (b.role() == Blueprint.Role.DOOR) {
                    var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
                    level.setBlock(pos, door, Block.UPDATE_CLIENTS);
                    level.setBlock(pos.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_CLIENTS);
                } else {
                    var state = switch (b.item()) {
                        case "oak_planks" -> Blocks.OAK_PLANKS.defaultBlockState();
                        case "oak_log" -> Blocks.OAK_LOG.defaultBlockState();
                        case "oak_fence" -> Blocks.OAK_FENCE.defaultBlockState();
                        case "oak_stairs" -> Blocks.OAK_STAIRS.defaultBlockState()
                                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
                        default -> throw new AssertionError("Unexpected paid block " + b);
                    };
                    level.setBlockAndUpdate(pos, state);
                }
            }
            level.setBlockAndUpdate(at(1, 0, -3), Blocks.CRAFTING_TABLE.defaultBlockState());
        }
        if (ticks == 25) command.accept(west ? "gallery Atlas 75" : "gallery Atlas 10");
        if (west && ticks == 30) command.accept("spawn Hermes");
        if (west && ticks == 52) {
            var spare = players.getPlayerByName("AI.Hermes");
            check(spare != null && spare.getInventory().isEmpty(), "Volunteer missing or already stocked");
            spare.snapTo(Vec3.atBottomCenterOf(at(5, 0, harvest ? -15 : -5)));
            spare.connection.resetPosition();
            if (harvest) spare.getInventory().add(new ItemStack(Items.STONE_AXE));
            else {
                spare.getInventory().add(new ItemStack(Items.OAK_LOG, 18));
                spare.getInventory().add(new ItemStack(Items.BIRCH_LOG, 3));
                spare.getInventory().add(new ItemStack(Items.OAK_PLANKS, 48));
            }
        }
        if (west && ticks == 65) command.accept(harvest ? "mode Hermes civilization" : "group mode civilization");
        if (harvest && ticks >= 65) {
            var tasks = StockProbe.tasks();
            var spare = players.getPlayer(helper.id());
            if (timber == null && tasks.state(helper).startsWith("bringing timber to the builders")) {
                timber = tasks.job(helper);
                check(spare.getInventory().countItem(Items.OAK_LOG) == 0, "Started with timber");
                for (int x : new int[]{4,8}) {
                    var root = at(x, 0, -18);
                    for (int y = 0; y < 4; y++) level.setBlockAndUpdate(root.above(y), Blocks.OAK_LOG.defaultBlockState());
                    level.setBlockAndUpdate(root.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
                }
            }
            check(ticks < 2500, "No timber return " + tasks.state(helper));
            if (timber == null || tasks.job(helper) == timber) return false;
            int mined = spare.getStats().getValue(net.minecraft.stats.Stats.BLOCK_MINED, Blocks.OAK_LOG);
            int held = spare.getInventory().countItem(Items.OAK_LOG);
            check(mined >= 4 && held > 0 && spare.blockPosition().distSqr(at(3,0,-4)) <= 8*8,
                    "Volunteer failed to bring timber home " + mined + " held=" + held + " " + spare.position() + " " + timber.detail());
            Olympus.LOG.info("TIMBER_HELP volunteer=Hermes mined={} retained={} ticks={}", mined,held,ticks);
            return true;
        }
        if (ticks < 25) return false;
        var door = level.getBlockState(at(3, 0, 0));
        check(door.is(Blocks.OAK_DOOR) && level.getBlockState(at(3, 1, 0)).is(Blocks.OAK_DOOR),
                "Changed the paid door");
        sawOpen |= door.getValue(DoorBlock.OPEN);
        int clear = 0;
        for (int i : prior.verified()) {
            var b = prior.cells().get(i);
            var state = level.getBlockState(ORIGIN.offset(b.x(), b.y(), b.z()));
            if (!west && b.role() == Blueprint.Role.ROOF && state.isAir()) clear++;
            else check(b.item().equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()), "Damaged paid cell " + b);
        }
        check(clear >= removed && clear <= 5, "Rebuilt the low beam");
        removed = clear;
        if (ticks % 100 != 0) return false;
        if (ticks % 500 == 0) {
            command.accept("project");
            for (var worker : crew) command.accept("inspect " + worker);
        }
        var now = new Gson().fromJson(Files.readString(file), ProjectJournal.Entry.class);
        if (now.equals(prior) && ticks < 1000) return false;
        check(!now.state().equals("halted"), "Project halted after " + now.verified().size() + " receipts");
        if (!now.state().equals("built")) return false;
        var raised = Blueprint.receipt(7, 7, now.cells());
        check(raised.raised() && removed == (west ? 0 : 5) && sawOpen && !door.getValue(DoorBlock.OPEN), "Incomplete conversion");
        check(now.x() == ORIGIN.getX() && now.y() == ORIGIN.getY() && now.z() == ORIGIN.getZ()
                && now.workers().equals(west ? List.of("Atlas", "Ares", "Hermes") : crew)
                && now.verified().size() == now.cells().size(), "Wrong structure or receipts " + now.workers());
        for (var b : now.cells()) {
            var state = level.getBlockState(ORIGIN.offset(b.x(), b.y(), b.z()));
            check(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(b.item()), "World mismatch " + b);
        }
        for (int z = 1; z <= 5; z++)
            check(level.getBlockState(at(3, 3, z)).is(Blocks.OAK_PLANKS), "Hole in the raised ceiling");
        if (west) {
            check(now.verified().size() == 157, "Expected 82 additional placements");
            var volunteer = players.getPlayerByName("AI.Hermes");
            check(volunteer.getInventory().countItem(Items.OAK_LOG) < 18
                    && volunteer.getInventory().countItem(Items.OAK_PLANKS) < 48, "Volunteer did not pay for the wing");
            Olympus.LOG.info("WEST_COMPLETE retained=75 new=82 verified=157 volunteer=Hermes ticks={} oakRemaining={} birchRemaining={} boardsRemaining={}",
                    ticks, volunteer.getInventory().countItem(Items.OAK_LOG), volunteer.getInventory().countItem(Items.BIRCH_LOG),
                    volunteer.getInventory().countItem(Items.OAK_PLANKS) + volunteer.getInventory().countItem(Items.BIRCH_PLANKS));
        } else Olympus.LOG.info("ENTRANCE old=10 retained=5 raised=5 verified={} ticks={}", now.verified().size(), ticks);
        return true;
    }

    private BlockPos at(int x, int y, int z) { return SiteSurvey.at(ORIGIN, layout, x, y, z); }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
