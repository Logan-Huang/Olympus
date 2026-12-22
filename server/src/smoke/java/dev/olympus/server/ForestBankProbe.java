package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** Only in the disposable forestry world. A worker straddles a lip on the way home,
 * then starts a new job on a one-block shelf above a steep slope. */
public final class ForestBankProbe {
    private static final BlockPos LIP = new BlockPos(22, 95, 11);
    private static final BlockPos HOME = LIP.west(12).above(8);
    private static final BlockPos SPAWN_SHELF = new BlockPos(-11, 95, -9);
    private static final BlockPos SHELF = SPAWN_SHELF.east(64);
    private static final BlockPos TREE = SHELF.east(8).above(5);
    private int ticks;
    private boolean loaded = true;
    private boolean protectedShelf;
    private boolean wounded;
    private Skill relocate;
    private Scout scout;
    private final Survey survey = new Survey();
    private Skill job;

    public boolean tick(ServerPlayer player) {
        var p = (EntityPlayerMPFake) player;
        var level = p.level();
        var pack = p.getInventory();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            if (loaded) {
                level.getServer().tickRateManager().setTickRate(90);
                level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
                level.setRespawnData(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(),
                        new BlockPos(0, 100, 0), 0, 0));
                if (!pack.isEmpty()) throw new AssertionError("Expected empty pack");
                pack.add(new ItemStack(Items.OAK_LOG, 12));
                for (int dx = -3; dx <= 14; dx++) for (int dz = -2; dz <= 2; dz++) {
                    int h = dx < 0 ? -3 : Math.clamp(dx - 2, 0, 8);
                    level.setBlockAndUpdate(LIP.offset(-dx, h - 1, dz), Blocks.GRASS_BLOCK.defaultBlockState());
                }
                p.snapTo(Vec3.atBottomCenterOf(LIP).add(.6, 0, 0), 90, 0);
            } else {
                var shelf = protectedShelf ? SPAWN_SHELF : SHELF;
                var rows = new int[][]{
                        {91, 93, 97, 98, 99, 100, 100}, {91, 91, 93, 97, 98, 99, 100},
                        {91, 91, 90, 95, 98, 99, 99}, {91, 90, 89, 91, 97, 98, 99},
                        {91, 90, 90, 91, 94, 97, 98}};
                for (int x = -5; x <= 12; x++) for (int z = -5; z <= 5; z++) {
                    int h = x > 3 ? 100 : rows[Math.clamp(z + 2, 0, 4)][Math.clamp(x + 3, 0, 6)];
                    for (int y = Math.max(88, h - 5); y < h; y++)
                        level.setBlockAndUpdate(shelf.offset(x, y - 95, z),
                                (y == h - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                }
                if (protectedShelf) {
                    if (wounded) {
                        pack.clearContent();
                        pack.add(new ItemStack(Items.OAK_PLANKS, 3));
                        pack.add(new ItemStack(Items.CRAFTING_TABLE));
                    }
                    p.setHealth(wounded ? 9.333334F : 14.87F);
                    p.getFoodData().setFoodLevel(wounded ? 14 : 17);
                    scout = Scout.timber(96, tasks.claims());
                } else {
                    for (int h = 0; h < 4; h++) level.setBlockAndUpdate(TREE.above(h), Blocks.OAK_LOG.defaultBlockState());
                    for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                        level.setBlockAndUpdate(TREE.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                                .setValue(BlockStateProperties.DISTANCE, 1));
                        if (x != 0 && z != 0) level.setBlockAndUpdate(TREE.offset(x, 0, z), Blocks.LEAF_LITTER.defaultBlockState());
                    }
                    pack.add(new ItemStack(Items.OAK_SAPLING, 2));
                }
                if (relocate == null) p.snapTo(Vec3.atBottomCenterOf(shelf).add(.042, 0, .241), 90, 0);
                else p.snapTo(Vec3.atBottomCenterOf(shelf).add(-.35, 0, .45), 90, 0);
            }
            p.connection.resetPosition();
        }
        if (ticks < 12) return false;
        if (protectedShelf) {
            float startHp = wounded ? 9.333334F : 14.87F;
            if (!level.getServer().isUnderSpawnProtection(level, SPAWN_SHELF, p))
                throw new AssertionError("Fixture lacks spawn protection");
            if (job != null) {
                var status = Solo.tick(job, p);
                if (ticks > 300 || status == Skill.Outcome.FAILED || p.getHealth() < startHp)
                    throw new AssertionError("Could not continue from second ledge at " + p.position());
                if (status == Skill.Outcome.RUNNING) return false;
                job.stop(p);
                if (p.getBlockY() > 91 || !p.onGround()) throw new AssertionError("Did not reach the valley");
                Olympus.LOG.info("FOREST_BANK valley tick={} hp={} at={}", ticks, p.getHealth(), p.blockPosition());
                if (wounded) {
                    if (pack.countItem(Items.OAK_PLANKS) != 3 || pack.countItem(Items.CRAFTING_TABLE) != 1)
                        throw new AssertionError("Lost inventory on the protected shelf");
                    if (relocate != null) return true;
                    relocate = new Relocate(tasks.claims());
                }
                wounded = true;
                ticks = 0;
                job = null;
                return false;
            }
            var result = relocate == null ? scout.tick(p, survey) : Solo.tick(relocate, p);
            if (ticks > 240 || result == Skill.Outcome.FAILED || p.getHealth() < startHp)
                throw new AssertionError("Protected shelf blocked at " + p.position());
            if (result == Skill.Outcome.RUNNING) return false;
            if (relocate == null) scout.stop(p);
            else relocate.stop(p);
            if (!p.blockPosition().equals(SPAWN_SHELF.west().north().below(2)) || !p.onGround()
                    || !level.getBlockState(SPAWN_SHELF.north().above()).is(Blocks.GRASS_BLOCK))
                throw new AssertionError("Did not descend around the solid bank at " + p.position());
            Olympus.LOG.info("FOREST_BANK protected descent tick={} hp={}", ticks, p.getHealth());
            job = new Relocate(tasks.claims());
            return false;
        }
        if (job == null) job = loaded ? ForestReturn.homeward(tasks, p, HOME, 1.5)
                : new Gather(tasks.claims(), 1, null).forCrew().ofWood("oak");
        var outcome = Solo.tick(job, p);
        if (ticks > 2200 || outcome == Skill.Outcome.FAILED || p.getHealth() != 20) {
            var view = new NavigationTerrain(p, true).surfaceTrip();
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var edge = p.blockPosition().relative(side);
                Olympus.LOG.info("FOREST_BANK side={} observed={}", side, view.at(new NavigationRoute.Cell(edge.getX(), edge.getZ())));
            }
            throw new AssertionError("Forest bank at " + p.position() + " tick=" + ticks + " " + job.detail());
        }
        if (outcome != Skill.Outcome.SUCCESS) return false;
        job.stop(p);
        job = null;
        if (loaded) {
            if (pack.countItem(Items.OAK_LOG) != 12 || HOME.distSqr(p.blockPosition()) > 4)
                throw new AssertionError("Load not delivered at " + p.position());
            Olympus.LOG.info("FOREST_BANK loaded return logs=12 tick={}", ticks);
            ticks = 0;
            loaded = false;
            return false;
        }
        int planted = 0;
        for (var pos : BlockPos.betweenClosed(TREE.offset(-3, 0, -3), TREE.offset(3, 0, 3))) {
            if (level.getBlockState(pos).is(Blocks.OAK_SAPLING)) planted++;
            if (pos.getX() != TREE.getX() && pos.getZ() != TREE.getZ() && !level.getBlockState(pos).is(Blocks.LEAF_LITTER))
                throw new AssertionError("Replaced litter at " + pos);
        }
        if (pack.countItem(Items.OAK_LOG) != 16 || pack.countItem(Items.OAK_SAPLING) != 1 || planted != 1
                || !level.getBlockState(SHELF.below()).is(Blocks.GRASS_BLOCK) || pack.countItem(Items.DIRT) < 1)
            throw new AssertionError("Unpaid harvest or planting at " + p.position() + " planted=" + planted
                    + " dirt=" + pack.countItem(Items.DIRT) + " logs=" + pack.countItem(Items.OAK_LOG));
        Olympus.LOG.info("FOREST_BANK cut={} logs=4 saplings=1 planted={} tick={}", pack.countItem(Items.DIRT), planted, ticks);
        protectedShelf = true;
        ticks = 0;
        return false;
    }
}
