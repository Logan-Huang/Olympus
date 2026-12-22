package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Disposable replay of the reported house locations, front strips and payer.
 * Supply the test stock through a shared chest menu before testing the walk. */
final class HouseVisitProbe {
    private final String mode = System.getProperty("olympus.test.shaftReturn", "");
    private final boolean hearth = mode.equals("stockHearth");
    private final boolean crowded = mode.equals("stockDoor");
    private final boolean injured = mode.equals("stockTide");
    private final String name = hearth ? "Athena" : crowded ? "Apollo" : "Hestia";
    private final Agent buyer = new Agent(name, name);
    private final Agent sorter = new Agent("Daedalus", "Daedalus");
    private final String item = hearth ? "raw_iron" : "diamond";
    private final int qty = hearth ? 2 : crowded ? 8 : 3;
    private final BlockPos box = hearth ? new BlockPos(9, 104, -20)
            : crowded ? new BlockPos(-7, 104, -29) : new BlockPos(-5, 104, -26);
    private int ticks, stage, begin;
    private boolean invited, opened;
    private BlockPos door;
    private Skill job;

    boolean selected() { return List.of("stockTide", "stockHearth", "stockDoor").contains(mode); }

    Interior.Piece shell(ServerLevel level, Tasks tasks) {
        var plan = Blueprint.cottage(hearth ? "hearth" : "tide", 7, 7, "oak", hearth ? 3 : 1);
        var home = new ProjectJournal.Entry(1, hearth ? "Hearth house" : "Tide house", "built",
                hearth ? 4 : -9, 104, hearth ? -24 : -30, 7, 7, List.of("Atlas","Hermes","Athena"),
                plan.blocks(), IntStream.range(0, plan.blocks().size()).boxed().toList());
        tasks.settlement.record(home);
        var room = Interior.from(home);
        door = room.door();
        var start = new BlockPos(home.x(), home.y(), home.z());
        for (var at : BlockPos.betweenClosed(start.below(), start.offset(6, 3, 6))) {
            boolean wall = at.getX() == home.x() || at.getX() == home.x() + 6 || at.getZ() == home.z()
                    || at.getZ() == home.z() + 6 || at.getY() >= home.y() + 3 || at.getY() < home.y();
            level.setBlockAndUpdate(at, (wall ? Blocks.OAK_PLANKS : Blocks.AIR).defaultBlockState());
        }
        for (int n = 1; n <= 3; n++) {
            var path = door.relative(room.inward().getOpposite(), n);
            for (var at : BlockPos.betweenClosed(path.offset(0, -1, -3), path.offset(0, 3, 3))) {
                var ground = at.getZ() == door.getZ() ? Blocks.DIRT_PATH : Blocks.GRASS_BLOCK;
                level.setBlockAndUpdate(at, (at.getY() < home.y() ? ground : Blocks.AIR).defaultBlockState());
            }
        }
        var panel = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, room.inward());
        level.setBlock(door, panel, 2);
        level.setBlock(door.above(), panel.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
        var target = Stream.concat(room.pieces().stream(), room.additions(home).stream())
                .filter(e -> e.at().equals(box) && (e.kind() == Interior.Kind.CHEST || e.kind() == Interior.Kind.PANTRY))
                .findFirst().orElseThrow(() -> new AssertionError("Missing bay " + box + " " + room + room.additions(home)));
        level.setBlockAndUpdate(box, (target.kind() == Interior.Kind.PANTRY ? Blocks.BARREL : Blocks.CHEST).defaultBlockState());
        return target;
    }

    private void start(EntityPlayerMPFake p) {
        var requested = hearth ? new BlockPos(-14, 91, -11) : crowded ? new BlockPos(0, 104, -26)
                : new BlockPos(-13, 91, -9);
        var ground = p.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, requested);
        Olympus.LOG.info("HOUSE_VISIT requested={} surface={} door={} chest={}", requested, ground, door, box);
        if (!ground.equals(requested)) throw new AssertionError("Unexpected launch position " + ground);
        p.snapTo(Vec3.atBottomCenterOf(ground));
        p.connection.resetPosition();
        if (!crowded) {
            p.getInventory().add(new ItemStack(Items.COBBLESTONE, 8));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            if (injured) {
                p.setHealth(7.933332f);
                p.getInventory().add(new ItemStack(Items.DIAMOND));
            }
            p.getFoodData().setFoodLevel(hearth ? 14 : 7);
            p.getFoodData().setSaturation(0);
        }
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + name);
            if (crowded) command.accept("spawn Daedalus");
        }
        if (!(server.getPlayerList().getPlayer(buyer.id()) instanceof EntityPlayerMPFake p)) return false;
        var donor = crowded ? (EntityPlayerMPFake) server.getPlayerList().getPlayer(sorter.id()) : p;
        if (donor == null) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        var material = hearth ? Items.RAW_IRON : Items.DIAMOND;
        if (++ticks == 1) {
            command.accept("mode " + name + " manual");
            if (crowded) command.accept("mode Daedalus manual");
            server.tickRateManager().setTickRate(115);
            level.getChunkAt(box);
            var target = shell(level, tasks);
            donor.snapTo(Vec3.atBottomCenterOf(target.stance()));
            donor.connection.resetPosition();
            donor.getInventory().add(new ItemStack(material, qty));
            if (crowded) donor.getInventory().add(new ItemStack(Items.COBBLESTONE, 4));
            if (crowded) start(p);
            return false;
        }
        var worker = stage < 2 ? donor : p;
        if (ticks > 2600) throw new AssertionError("Stuck at " + worker.position() + " " + stage);
        if (ticks < 40 || job == null && !worker.onGround()) return false;
        if (job == null) {
            if (stage == 0) {
                if (!tasks.storage().placed(donor, box)) throw new AssertionError("No witness from " + donor.position());
                job = new AtBlock(tasks.claims(), box, new Transfer(item, qty, true, box, tasks.storage()).shared());
            } else if (stage == 1) {
                var action = tasks.furnishings.store(sorter, donor, tasks, tasks.settlement);
                if (action == null) throw new AssertionError("No sort visit " + tasks.storage().remembered(donor, box));
                job = action.action();
            } else {
                begin = ticks;
                job = tasks.furnishings.withdraw(buyer, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, item, qty));
                if (job == null) throw new AssertionError("No visit " + p.position() + " " + tasks.storage().remembered(p, box));
            }
        }
        if (ticks % 200 == 0)
            Olympus.LOG.info("HOUSE_VISIT mode={} stage={} at={} tick={} {}", mode, stage, worker.position(), ticks, job.detail());
        var result = job.tick(worker);
        if (stage == 2) opened |= level.getBlockState(door).getValue(DoorBlock.OPEN);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(worker);
        Olympus.LOG.info("HOUSE_VISIT stage={} actor={} at={} tick={} result={} {}", stage, worker.getScoreboardName(),
                worker.position(), ticks, result, job.detail());
        if (result != Skill.Outcome.SUCCESS || level.getBlockState(door).getValue(DoorBlock.OPEN)
                || worker.containerMenu != worker.inventoryMenu)
            throw new AssertionError("Visit failed or door open " + job.detail());
        job = null;
        var receipt = tasks.storage().remembered(p, box);
        if (stage < 2) {
            if (!tasks.storage().fresh(receipt) || receipt.credited().getOrDefault(item, 0) != qty)
                throw new AssertionError("Credit lost " + receipt);
            if (stage == 0 && crowded) {
                if (!receipt.credited().containsKey("cobblestone")) {
                    job = new AtBlock(tasks.claims(), box, new Transfer("cobblestone", 4, true, box, tasks.storage()).shared());
                    return false;
                }
                donor.getInventory().setItem(0, new ItemStack(Items.COAL));
                for (int i = 1; i < 36; i++) donor.getInventory().setItem(i, new ItemStack(Items.APPLE, 3));
                stage = 1;
                return false;
            }
            if (crowded && (tasks.storage().space(receipt).needsSort()
                    || donor.blockPosition().atY(door.getY()).equals(door.east())))
                throw new AssertionError("Sorter blocked the porch or failed to sort " + receipt);
            if (!crowded) start(p);
            stage = 2;
            return false;
        }
        if (!opened || p.getInventory().countItem(material) != qty + (injured ? 1 : 0) || !tasks.storage().fresh(receipt)
                || receipt.credited().containsKey(item) || p.getHealth() < (injured ? 7.933332f : 20)
                || !crowded && !p.getOffhandItem().is(Items.SHIELD)
                || crowded && (donor.getInventory().getFreeSlot() >= 0 || donor.getHealth() < 20
                    || receipt.credited().getOrDefault("cobblestone", 0) != 4))
            throw new AssertionError("Missing withdrawal at " + p.position() + " " + receipt);
        Olympus.LOG.info("HOUSE_VISIT mode={} withdrew={} qty={} duration={} health={} stone={}", mode, item, qty,
                ticks - begin, p.getHealth(), p.getInventory().countItem(Items.COBBLESTONE));
        return true;
    }
}
