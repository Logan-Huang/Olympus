package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** One empty pack. A two-log order must bring down a full eight-log tree and leave no field bench. */
final class ForestryProbe {
    private BlockPos root;
    private int ticks;
    private boolean stepped;
    private BlockPos bench;
    private net.minecraft.world.entity.Mob visitor;
    private int crossing;
    private int ready;
    private int previous = -1;
    private boolean borrowing;
    private BlockPos shared;
    private BlockPos camp;
    private BlockPos crown;
    private BlockPos spare;
    private boolean approached;
    private int finished;
    private int recovered;
    private int timberDone;
    private int strayDrop;
    private BlockPos hollow;
    private int hollowReady;
    private boolean ordered;
    private int escaped;
    private BlockPos thicket;
    private int enclosed;
    private boolean leafOrder;
    private ReplantProbe planting;
    private dev.olympus.server.TreetopProbe treetop;
    private final TimberDropProbe interrupted = new TimberDropProbe();
    private final dev.olympus.server.WoodStairsProbe stairs = new dev.olympus.server.WoodStairsProbe();
    private final dev.olympus.server.ForestBankProbe bank = new dev.olympus.server.ForestBankProbe();
    private final dev.olympus.server.CrewTimberProbe crew = new dev.olympus.server.CrewTimberProbe();
    private final dev.olympus.server.SixChunksProbe distant = new dev.olympus.server.SixChunksProbe();
    private final dev.olympus.server.ForestRevisitProbe revisit = new dev.olympus.server.ForestRevisitProbe();

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (Boolean.getBoolean("olympus.test.crewTimber")) return crew.tick(server, command);
        if (Boolean.getBoolean("olympus.test.timberDrops")) return interrupted.tick(server, command);
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (Boolean.getBoolean("olympus.test.forestRevisit")) return revisit.tick(p);
        if (Boolean.getBoolean("olympus.test.woodStairs")) return stairs.tick(p);
        if (Boolean.getBoolean("olympus.test.forestBank")) return bank.tick(p);
        var level = p.level();
        var pack = p.getInventory();
        if (treetop != null) return treetop.tick(p);
        if (Boolean.getBoolean("olympus.test.highLog") || Boolean.getBoolean("olympus.test.branchOak")) {
            if (++ticks == 1) {
                server.tickRateManager().setTickRate(75);
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, server);
                root = p.blockPosition().east(5);
                var post = root.west(5).north(3);
                level.setBlockAndUpdate(post, Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(post.north(), Blocks.OAK_PLANKS.defaultBlockState());
                level.setBlockAndUpdate(post.above(), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.PERSISTENT,true));
                level.setBlockAndUpdate(root.above(7), Blocks.OAK_LOG.defaultBlockState());
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                    level.setBlockAndUpdate(root.above(7).relative(side), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE,1));
                pack.setItem(17, new net.minecraft.world.item.ItemStack(Items.DIRT));
                command.accept("gather Atlas 1");
            }
            stepped |= level.getBlockState(root).is(Blocks.DIRT);
            check(ticks < 720 && p.getHealth() == p.getMaxHealth(), "Did not complete high crown safely at " + p.position());
            check(level.getBlockState(root.west(5).north(3)).is(Blocks.OAK_LOG), "Cut a decorative log");
            if (pack.countItem(Items.OAK_LOG) != 1 || !level.getBlockState(root).isAir() || !stepped) return false;
            check(level.getBlockState(root.above(7)).isAir(), "Left suspended log");
            LoggerFactory.getLogger("olympus-test").info("HIGH_LOG height=7 collected=1 stepRemoved=true postIntact=true ticks={}", ticks);
            treetop = new dev.olympus.server.TreetopProbe();
            return false;
        }
        if (Boolean.getBoolean("olympus.test.chartGrove")) {
            var origin = new BlockPos(0, -60, 4);
            if (++ticks == 1) {
                server.tickRateManager().setTickRate(75);
                check(pack.isEmpty(), "Expected empty pack");
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(origin), 0, 0);
                p.connection.resetPosition();
                root = origin.east(88);
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RESPAWN_RADIUS, 0, server);
                level.setRespawnData(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(),
                        root.south(10), 0, 0));
                command.accept("spawn Hermes");
            }
            check(ticks < 2480 && p.getHealth() == 20, "Charted grove was not harvested");
            var witness = server.getPlayerList().getPlayerByName("AI.Hermes");
            if (witness == null || !witness.onGround()) return false;
            if (ready == 0) {
                ready = ticks;
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, server);
                // A visible six-leaf remnant is closer but has no trunk. Test
                // both map ranking and steering in the presence of a visual lure.
                for (int dx = -15; dx <= -13; dx++) for (int dz = 0; dz <= 1; dz++)
                    level.setBlockAndUpdate(origin.offset(dx, 4, dz), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
                // A short ridge hides the eastern landings farther than one
                // block. Sideways travel is open but gets no closer to the grove.
                for (int dx = 1; dx <= 5; ++dx) for (int dz = -15; dz <= 15; ++dz)
                    for (int dy = 0; dy < Math.min(dx, 6 - dx); ++dy)
                        level.setBlockAndUpdate(origin.offset(dx, dy, dz), Blocks.STONE.defaultBlockState());
                if (Boolean.getBoolean("olympus.test.groveSearch")) {
                    // Walking east stalls against a bluff. A route around its
                    // end must temporarily take Atlas farther from the crown.
                    for (int dz = -21; dz <= 21; dz++) for (int dy = 0; dy < 4; dy++)
                        level.setBlockAndUpdate(origin.offset(34, dy, dz), Blocks.STONE.defaultBlockState());
                }
                for (int i = 0; i < 4; ++i) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
                for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
                    level.setBlockAndUpdate(root.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
            }
            if (ticks == ready + 300) {
                check(p.blockPosition().distSqr(root) > 80 * 80 && witness.blockPosition().distSqr(root) < 14 * 14,
                        "Tree must be beyond Atlas's sight, inside Hermes's view");
                command.accept("combat Atlas true");
                command.accept("mode Atlas civilization");
            }
            if (ticks % 180 == 0) LoggerFactory.getLogger("olympus-test").info("CHART_GROVE at={} ticks={}",
                    p.blockPosition().toShortString(), ticks);
            // An ordinary Atlas day-one search faces south and stays within 16 blocks.
            check(p.getBlockX() >= -4, "Chased the sparse western leaves");
            if (p.getBlockX() > 16 && p.getBlockX() < 22 && Math.abs(p.getBlockZ() - origin.getZ()) < 4)
                approached = true;
            if (approached && strayDrop == 0 && p.isSwinging() && p.getMainHandItem().isEmpty()
                    && p.blockPosition().distSqr(root) < 30) {
                strayDrop = ticks;
                var loose = new net.minecraft.world.entity.item.ItemEntity(level, p.getX(), p.getY(), p.getZ(),
                        new net.minecraft.world.item.ItemStack(Items.OAK_LOG), 0, 0, 0);
                check(level.addFreshEntity(loose), "Stray timber fixture");
            }
            if (strayDrop != 0 && ticks == strayDrop + 8)
                check(p.getMainHandItem().is(Items.OAK_LOG) && level.getBlockState(root).is(Blocks.OAK_LOG),
                        "Pickup should fill the bare hand before the first cut");
            if (timberDone == 0 && pack.countItem(Items.OAK_LOG) == 5) timberDone = ticks;
            if (timberDone == 0 || ticks < timberDone + 3) return false;
            check(approached && strayDrop != 0 && ticks - strayDrop >= 4 * 60
                            && level.getBlockState(root).isAir() && level.getBlockState(root.above(3)).isAir()
                            && witness.getInventory().isEmpty(),
                    "Incomplete or wrong worker");
            LoggerFactory.getLogger("olympus-test").info("CHART_GROVE witness=Hermes worker=Atlas distance=88 paid=4 stray=1 ticks={}", ticks);
            return true;
        }
        if (Boolean.getBoolean("olympus.test.groveSearch")) {
            var origin = new BlockPos(0, -60, 0);
            boolean six = Boolean.getBoolean("olympus.test.sixChunks");
            var protectedTree = origin.south(9);
            if (++ticks == 1) {
                server.tickRateManager().setTickRate(75);
                check(pack.isEmpty(), "Expected empty pack");
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, server);
                root = origin.east(six ? 86 : 58);
                for (var base : java.util.List.of(protectedTree, root, origin.west(9))) {
                    // Western crown has no trunk. The nearest complete tree is on protected land.
                    if (!base.equals(origin.west(9))) for (int i = 0; i < 4; ++i)
                        level.setBlockAndUpdate(base.above(i), Blocks.OAK_LOG.defaultBlockState());
                    for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
                        level.setBlockAndUpdate(base.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                                .setValue(BlockStateProperties.DISTANCE, 1));
                }
                if (!six) {
                    // A low natural skirt hides every log from the ordinary crosshair.
                    // Leave an open path right up to those leaves. The six-chunk
                    // variant still checks a directly exposed trunk.
                    for (int y = 0; y < 4; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                        if (x == 0 && z == 0) continue;
                        level.setBlockAndUpdate(root.offset(x, y, z), Blocks.OAK_LEAVES.defaultBlockState()
                                .setValue(BlockStateProperties.DISTANCE, Math.abs(x) + Math.abs(z)));
                    }
                }
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(origin), 0, 0);
                p.connection.resetPosition();
            }
            if (six && ticks <= 105) {
                distant.check(p, ticks, root);
                return false;
            }
            if (six && Boolean.getBoolean("olympus.test.sixOre")) return distant.collect(p, ticks);
            if (ticks == (six ? 106 : 14)) {
                command.accept("combat Atlas true");
                command.accept("mode Atlas civilization");
            }
            for (int i = 0; i < 4; i++) check(level.getBlockState(protectedTree.above(i)).is(Blocks.OAK_LOG),
                    "Protected tree disturbed");
            if (ticks % 120 == 0) LoggerFactory.getLogger("olympus-test").info("GROVE at={} ticks={}",
                    p.blockPosition().toShortString(), ticks);
            check(ticks < 2000 && p.getHealth() == 20, "Did not reach distant legal tree");
            if (pack.countItem(Items.OAK_LOG) < 4) return false;
            check(level.getBlockState(root.above(3)).isAir(), "Abandoned the crown");
            if (!six) check(net.minecraft.core.Direction.Plane.HORIZONTAL.stream()
                    .anyMatch(side -> level.getBlockState(root.relative(side)).isAir()
                            || level.getBlockState(root.relative(side).above()).isAir()), "Did not open the low crown");
            LoggerFactory.getLogger("olympus-test").info("GROVE paid=4 distance={} protected=4 ticks={}", root.getX(), ticks);
            return true;
        }
        if (Boolean.getBoolean("olympus.test.bankExit")) {
            if (++ticks == 1) {
                check(pack.isEmpty(), "Expected an empty pack");
                server.tickRateManager().setTickRate(75);
                hollow = new BlockPos(72, 84, p.getBlockZ());
                for (int x = -9; x <= 9; x++) for (int z = -9; z <= 9; z++) {
                    boolean floor = Math.abs(x) <= 1 && Math.abs(z) <= 1;
                    for (int y = -1; y < (floor ? 0 : 5); y++)
                        level.setBlockAndUpdate(hollow.offset(x, y, z), Blocks.DIRT.defaultBlockState());
                }
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(hollow), 0, 0);
                p.connection.resetPosition();
            }
            if (ticks == 14) command.accept("mode Atlas civilization");
            if (ticks % 150 == 0) LoggerFactory.getLogger("olympus-test").info("BANK_EXIT relative={} dirt={} tick={}",
                    p.blockPosition().subtract(hollow).toShortString(), pack.countItem(Items.DIRT), ticks);
            check(ticks < 2450, "Could not leave open bank at " + p.blockPosition());
            if (p.getBlockY() < hollow.getY() + 5 || !p.onGround()) return false;
            check(p.getHealth() == 20 && pack.countItem(Items.DIRT) > 0, "Expected paid escape without injury");
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                check(level.getBlockState(hollow.offset(x, -1, z)).is(Blocks.DIRT), "Damaged floor");
            LoggerFactory.getLogger("olympus-test").info("BANK_EXIT height=5 dirt={} ticks={}",
                    pack.countItem(Items.DIRT), ticks);
            return true;
        }
        if (Boolean.getBoolean("olympus.test.horizon")) {
            if (++ticks == 1) {
                check(pack.isEmpty(), "Expected an empty pack");
                server.tickRateManager().setTickRate(75);
                // Keep the full nine-block descent outside the forestry fixture's protected Y -50 layer.
                var ridge = new BlockPos(72, -51, p.getBlockZ());
                root = ridge.east(30).below(9);
                for (int x = -5; x < 30; x++) for (int z = -9; z <= 9; z++) {
                    int height = Math.min(9, Math.max(0, (x + 2) / 3));
                    for (int y = -10; y < -height; y++)
                        level.setBlockAndUpdate(ridge.offset(x, y, z), Blocks.GRASS_BLOCK.defaultBlockState());
                }
                for (int h = 0; h < 4; h++) level.setBlockAndUpdate(root.above(h), Blocks.OAK_LOG.defaultBlockState());
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                    level.setBlockAndUpdate(root.offset(dx, 4, dz), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(ridge), 0, 0);
                p.connection.resetPosition();
            }
            if (ticks == 14) {
                command.accept("combat Atlas true");
                command.accept("mode Atlas civilization");
            }
            if (ticks % 150 == 0) LoggerFactory.getLogger("olympus-test").info("HORIZON ticks={} relative={}",
                    ticks, p.blockPosition().subtract(root).toShortString());
            if (ticks % 20 == 0) for (var drop : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(root).inflate(6), e -> e.getItem().is(Items.OAK_LOG)))
                LoggerFactory.getLogger("olympus-test").info("LUMBER actor={} stack={} count={} age={} seen={} range={} firstAir={} secondAir={}",
                        p.position(), drop.position(), drop.getItem().getCount(), drop.getAge(), p.hasLineOfSight(drop),
                        p.getBoundingBox().inflate(1, .5, 1).intersects(drop.getBoundingBox()),
                        level.getBlockState(root).isAir(), level.getBlockState(root.above()).isAir());
            check(ticks < 2450, "No timber or early tools from the downhill forest");
            if (timberDone == 0) {
                if (pack.countItem(Items.OAK_LOG) < 4) return false;
                check(level.getBlockState(root.above(3)).isAir() && p.getHealth() == 20, "Canopy or fall damage");
                timberDone = ticks;
                LoggerFactory.getLogger("olympus-test").info("HORIZON paid=4 height=9 distance=30 ticks={}", ticks);
            }
            if (pack.countItem(Items.WOODEN_AXE) != 1 || pack.countItem(Items.WOODEN_PICKAXE) != 1
                    || pack.countItem(Items.CRAFTING_TABLE) != 1) return false;
            check(pack.countItem(Items.OAK_LOG) * 4 + pack.countItem(Items.OAK_PLANKS) == 4,
                    "First tools did not cost twelve planks");
            LoggerFactory.getLogger("olympus-test").info("EARLY_TOOLS axe=1 pick=1 bench=1 ticks={}", ticks);
            return true;
        }
        check(++ticks < 6600, "Forestry stalled at " + p.blockPosition() + " logs=" + pack.countItem(Items.OAK_LOG));
        if (borrowing) {
            var helper = server.getPlayerList().getPlayerByName("AI.Hermes");
            if (helper == null || !helper.onGround()) return false;
            var inventory = helper.getInventory();
            if (planting != null) return planting.tick(helper, command);
            if (thicket != null) {
                if (ticks % 120 == 0) LoggerFactory.getLogger("olympus-test").info(
                        "THICKET tick={} at={} spruce={} base={} middle={} top={}", ticks, helper.blockPosition(),
                        inventory.countItem(Items.SPRUCE_LOG), level.getBlockState(thicket.north(2)),
                        level.getBlockState(thicket.north(2).above()), level.getBlockState(thicket.north(2).above(2)));
                if (!leafOrder && ticks >= enclosed + 10) {
                    command.accept("gather Hermes 1");
                    leafOrder = true;
                }
                for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    if (dir == net.minecraft.core.Direction.NORTH) continue;
                    for (int y = 0; y <= 1; y++) check(level.getBlockState(thicket.relative(dir).above(y))
                            .is(Blocks.BIRCH_LEAVES), "Damaged persistent foliage");
                }
                check(level.getBlockState(thicket.below()).is(Blocks.OAK_LEAVES), "Mined own footing");
                if (inventory.countItem(Items.SPRUCE_LOG) < 3) return false;
                check(level.getBlockState(thicket.north()).isAir() && level.getBlockState(thicket.north().above()).isAir()
                        && helper.getHealth() == helper.getMaxHealth(), "Unsafe or incomplete leaf opening");
                LoggerFactory.getLogger("olympus-test").info("THICKET gap=2 persistentIntact=true spruce=3 ticks={}", ticks - enclosed);
                planting = new ReplantProbe();
                return false;
            }
            if (hollow != null) {
                if (!ordered && ticks >= hollowReady) {
                    command.accept("gather Hermes 1");
                    ordered = true;
                }
                if (ticks % 250 == 0) LoggerFactory.getLogger("olympus-test").info(
                        "BANK tick={} at={} spruce={} base={} middle={} top={}", ticks, helper.blockPosition(),
                        inventory.countItem(Items.SPRUCE_LOG), level.getBlockState(hollow.north(4)),
                        level.getBlockState(hollow.north(4).above()), level.getBlockState(hollow.north(4).above(2)));
                if (inventory.countItem(Items.SPRUCE_LOG) != 3 || ++escaped < 5) return false;
                int removed = 0;
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var block = hollow.relative(side);
                    check(!level.getBlockState(block).isAir(), "Mined a floor instead of cutting a step");
                    for (int y = 1; y <= 2; y++) if (level.getBlockState(block.above(y)).isAir()) removed++;
                }
                check(removed == 2 && helper.getHealth() == helper.getMaxHealth(), "Unexpected bank cuts or damage");
                LoggerFactory.getLogger("olympus-test").info("FORESTRY oak=8 step=true benchPacked=true borrowed=7 abandoned=4 birch=7 bank=2 ticks={}", ticks);
                thicket = hollow.east(19);
                enclosed = ticks;
                inventory.clearContent();
                var wall = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
                var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
                level.setBlockAndUpdate(thicket.below(2), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(thicket.below(), leaf);
                for (int y = 0; y < 3; y++) {
                    level.setBlockAndUpdate(thicket.north(2).above(y), Blocks.SPRUCE_LOG.defaultBlockState());
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        level.setBlockAndUpdate(thicket.offset(dx, y, dz), dx == 0 && dz == -1 ? leaf : wall);
                    }
                }
                level.setBlockAndUpdate(thicket.north(2).above(3), leaf);
                helper.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(thicket).add(0.03, 0, -0.19));
                helper.connection.resetPosition();
                return false;
            }
            if (shared == null) {
                camp = helper.blockPosition().immutable();
                shared = (helper.getX() < p.getX() ? camp.west(7) : camp.east(7)).above();
                level.setBlockAndUpdate(shared.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(shared, Blocks.CRAFTING_TABLE.defaultBlockState());
                inventory.setItem(0, new net.minecraft.world.item.ItemStack(Items.STICK, 2));
                inventory.setItem(1, new net.minecraft.world.item.ItemStack(Items.OAK_PLANKS, 3));
                command.accept("mode Hermes civilization");
                command.accept("priority Hermes tools");
            }
            check(level.getBlockState(shared).is(Blocks.CRAFTING_TABLE)
                    && inventory.countItem(Items.CRAFTING_TABLE) == 0, "Borrower removed another player's table");
            if (helper.blockPosition().distSqr(shared) < 25) approached = true;
            if (inventory.countItem(Items.WOODEN_PICKAXE) == 0 || ++finished < 100) return false;
            check(inventory.countItem(Items.OAK_PLANKS) == 0 && inventory.countItem(Items.STICK) == 0,
                    "Incorrect shared bench expenditure");
            if (crown == null) {
                check(approached && helper.blockPosition().distSqr(camp) <= 4, "Missing round trip to borrowed table");
                command.accept("mode Hermes manual");
                // Old birch crown three blocks above the ground. Prefer this to a closer intact tree.
                crown = helper.getZ() < p.getZ() ? camp.north(4) : camp.south(4);
                spare = shared.getX() < camp.getX() ? camp.west(3) : camp.east(3);
                for (int i = 0; i < 4; i++)
                    level.setBlockAndUpdate(crown.above(i + 3), Blocks.BIRCH_LOG.defaultBlockState());
                for (int i = 0; i < 7; i++)
                    level.setBlockAndUpdate(spare.above(i), Blocks.BIRCH_LOG.defaultBlockState());
                var leaf = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    level.setBlockAndUpdate(crown.above(6).relative(side), leaf);
                    level.setBlockAndUpdate(spare.above(6).relative(side), leaf);
                }
                level.setBlockAndUpdate(crown.above(7), leaf);
                level.setBlockAndUpdate(spare.above(7), leaf);
                command.accept("gather Hermes 1");
                return false;
            }
            if (recovered < 5) {
                for (int i = 0; i < 7; i++) check(level.getBlockState(spare.above(i)).is(Blocks.BIRCH_LOG),
                        "Felled a fresh tree before the abandoned crown");
                if (inventory.countItem(Items.BIRCH_LOG) < 4) return false;
                for (int i = 3; i <= 6; i++) check(level.getBlockState(crown.above(i)).isAir(), "Left a suspended birch log");
                if (++recovered == 5) command.accept("gather Hermes 1");
                return false;
            }
            if (inventory.countItem(Items.BIRCH_LOG) != 11 || ++timberDone < 5) return false;
            for (int i = 0; i < 7; i++) check(level.getBlockState(spare.above(i)).isAir(), "Left a standing birch log");
            check(helper.getHealth() == helper.getMaxHealth(), "Took damage harvesting birch");
            // Isolated fixture only. Put the player in a three-deep soil hollow with no walkable exit.
            // No position, health, equipment or terrain writes occur after the gather starts.
            hollow = root.east(22);
            helper.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(hollow));
            helper.connection.resetPosition();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                for (int y = 0; y < 3; y++)
                    level.setBlockAndUpdate(hollow.offset(dx, y, dz), Blocks.DIRT.defaultBlockState());
            }
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(hollow.north(4).above(y), Blocks.SPRUCE_LOG.defaultBlockState());
            level.setBlockAndUpdate(hollow.north(4).above(3), Blocks.SPRUCE_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
            hollowReady = ticks + 10;
            return false;
        }
        if (ticks == 1) {
            check(pack.isEmpty(), "Expected an empty pack");
            server.tickRateManager().setTickRate(80);
            root = p.blockPosition().east(4);
            for (int i = 0; i < 8; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
            var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
            level.setBlockAndUpdate(root.above(8), leaf);
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(root.above(7).relative(side), leaf);
            command.accept("gather Atlas 2");
            return false;
        }
        if (ready == 0) {
            int left = 0;
            for (int i = 0; i < 8; i++) if (level.getBlockState(root.above(i)).is(Blocks.OAK_LOG)) left++;
            if (left != previous || ticks % 250 == 0) {
                LoggerFactory.getLogger("olympus-test").info("TREE tick={} at={} left={} collected={} stump={}", ticks,
                        p.position().subtract(net.minecraft.world.phys.Vec3.atBottomCenterOf(root)), left,
                        pack.countItem(Items.OAK_LOG), level.getBlockState(root).is(Blocks.OAK_LOG));
                previous = left;
            }
            if (p.onGround() && p.blockPosition().equals(root.above()) && level.getBlockState(root).is(Blocks.OAK_LOG))
                stepped = true;
            if (pack.countItem(Items.OAK_LOG) != 8) return false;
            check(stepped && p.onGround() && p.getHealth() == p.getMaxHealth(), "Unsafe or missing stump step");
            for (int i = 0; i < 8; i++) check(level.getBlockState(root.above(i)).isAir(), "Left a trunk at " + i);
            ready = ticks;
        }
        if (ticks == ready + 5) {
            command.accept("mode Atlas civilization");
            command.accept("priority Atlas tools");
        }
        if (bench == null && ticks % 3 == 0) {
            for (var pos : BlockPos.betweenClosed(root.offset(-4, -1, -4), root.offset(4, 1, 4)))
                if (level.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) bench = pos.immutable();
        }
        // Reproduce a farm animal crossing the player's own bench during the packing swing.
        if (bench != null && pack.countItem(Items.WOODEN_PICKAXE) == 1 && level.getBlockState(bench).is(Blocks.CRAFTING_TABLE)
                && crossing == 0 && p.isSwinging()) {
            visitor = net.minecraft.world.entity.EntityTypes.COW.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            check(visitor != null, "Missing bench visitor");
            visitor.setNoAi(true);
            visitor.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(bench.above()), 0, 0);
            check(level.addFreshEntity(visitor), "Bench visitor unavailable");
            crossing = ticks;
        }
        if (visitor != null) {
            check(level.getBlockState(bench).is(Blocks.CRAFTING_TABLE) && visitor.getHealth() == visitor.getMaxHealth()
                    && visitor.blockPosition().equals(bench.above()), "Broke an occupied bench or hurt the visitor");
            if (ticks < crossing + 34) return false;
            visitor.discard();
            visitor = null;
        }
        if (bench == null || pack.countItem(Items.WOODEN_PICKAXE) != 1 || pack.countItem(Items.CRAFTING_TABLE) != 1)
            return false;
        check(crossing != 0 && ticks >= crossing + 34, "No workbench crossing");
        LoggerFactory.getLogger("olympus-test").info("BENCH_CROSSING occupied=34 cowUnhurt=true packedAfter={}", ticks - crossing);
        check(level.getBlockState(bench).isAir() && pack.countItem(Items.OAK_LOG) == 5
                && pack.countItem(Items.OAK_PLANKS) == 3 && pack.countItem(Items.STICK) == 2,
                "Bench recovery, log expenditure or tool recipe incorrect");
        command.accept("spawn Hermes");
        borrowing = true;
        return false;
    }
}
