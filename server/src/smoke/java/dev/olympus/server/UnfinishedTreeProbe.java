package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Phases 262 and 263. Generated acacias on a disposable flat world. Somebody is stopped in the middle of each tree, or a
 * crown hangs there that nobody cut. A tree counts as finished when no acacia log is left of it. The setup alone edits
 * the world, moves players and fills packs. Phase 263 boots the same world again after the server stopped mid-tree.
 */
public final class UnfinishedTreeProbe {
    private enum Case { CONTROL, LOGOUT, CANCELLED, FULL_PACK, DEATH, KNOCKED, SUPPLY, FORGOTTEN, HIGH_CROWN, STOPPED }

    private static final BlockPos YARD = new BlockPos(112, -60, 0);
    private static final int PATIENCE = Integer.getInteger("olympus.test.treePatience", 3600);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.treeReport");
    private final Map<String, Integer> left = new LinkedHashMap<>();
    private final List<BlockPos> ornaments = new ArrayList<>();
    private int ticks, caseTicks, interrupted, number = Integer.getInteger("olympus.test.treeFrom", 0), before;
    private boolean ready, supplied;
    private BlockPos root, other;

    private static BlockPos site(int i) {
        double angle = Math.PI / 4 * (i % 8);
        return YARD.offset((int) Math.round(18 * Math.cos(angle)), 0, (int) Math.round(18 * Math.sin(angle)));
    }

    public boolean tick(MinecraftServer server, Consumer<String> command, boolean secondBoot) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            var rules = level.getGameRules();
            rules.set(GameRules.ADVANCE_TIME, false, server);
            rules.set(GameRules.RANDOM_TICK_SPEED, 0, server);
            rules.set(GameRules.RESPAWN_RADIUS, 0, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 1000);
            command.accept("spawn Hermes");
        }
        var hermes = player(server, "Hermes");
        if (hermes == null || !hermes.onGround()) return false;
        if (secondBoot) return afterRestart(server, command, hermes);
        var scene = Case.values()[number];
        var atlas = player(server, "Atlas");
        if (!ready) {
            if (atlas == null) {
                if (caseTicks++ == 0) command.accept("spawn Atlas");
                return false;
            }
            if (!atlas.isAlive() || !atlas.onGround()) return false;
            prepare(level, atlas, hermes, command, scene);
            return false;
        }
        caseTicks++;
        if (caseTicks < 20) return false;
        if (caseTicks == 20) {
            if (left.isEmpty()) command.accept("sethome Hermes");
            before = logs(level).size();
            LOG.info("UNFINISHED_START case={} tree={} logs={}", scene, root.toShortString(), shape(level));
            if (scene != Case.FORGOTTEN && scene != Case.HIGH_CROWN) command.accept("gather Atlas 1");
            else interrupted = caseTicks;
            if (scene == Case.FORGOTTEN || scene == Case.HIGH_CROWN) command.accept("mode Hermes civilization");
        }
        int now = logs(level).size();
        if (interrupted == 0) {
            if (scene == Case.CONTROL) {
                // Nobody disturbs this one. Whatever the order leaves is for the next free hand.
                if (!StockProbe.tasks().busy(agent("Atlas"))) {
                    interrupted = caseTicks;
                    LOG.info("UNFINISHED_ORDER case={} left={}", scene, now);
                    command.accept("mode Hermes civilization");
                }
            } else if (atlas != null && before - now >= 2 && (scene != Case.KNOCKED || onPillar(level, atlas))) {
                interrupted = caseTicks;
                LOG.info("UNFINISHED_INTERRUPTED case={} left={} atlas={} doing={}", scene, now,
                        atlas.position().subtract(Vec3.atBottomCenterOf(root)), StockProbe.tasks().state(agent("Atlas")));
                if (scene == Case.STOPPED) return finish(level);
                interrupt(server, atlas, command, scene);
            } else check(StockProbe.tasks().busy(agent("Atlas")), "The order ended before " + scene + " at " + shape(level));
            if (caseTicks > PATIENCE * 2) return close(level, scene, now);
            return false;
        }
        if (scene == Case.SUPPLY && !supplied) {
            if (caseTicks == interrupted + 5) command.accept("gather Hermes 1");
            else if (caseTicks > interrupted + 5 && !StockProbe.tasks().busy(agent("Hermes"))) {
                supplied = true;
                LOG.info("UNFINISHED_ORDER case={} left={} fresh={}", scene, now, level.getBlockState(other).is(Blocks.ACACIA_LOG));
                command.accept("mode Hermes civilization");
            }
        }
        if (caseTicks % 200 == 0) LOG.info("UNFINISHED_WAIT case={} left={} hermes={} {} atlas={}", scene, now,
                hermes.blockPosition().subtract(root).toShortString(), StockProbe.tasks().state(agent("Hermes")),
                atlas == null ? "gone" : atlas.blockPosition().subtract(root).toShortString() + " " + StockProbe.tasks().state(agent("Atlas")));
        // Let the last drops land before the site is cleared.
        if (now == 0 && !gathering("Hermes") && !gathering("Atlas") || caseTicks > interrupted + PATIENCE) return close(level, scene, now);
        return false;
    }

    private boolean afterRestart(MinecraftServer server, Consumer<String> command, EntityPlayerMPFake hermes) {
        var level = server.overworld();
        root = site(Case.STOPPED.ordinal());
        if (++caseTicks == 1) {
            // The worker who began this tree is not back.
            command.accept("remove Atlas");
            kit(hermes, 0);
            place(hermes, YARD);
            before = logs(level).size();
            LOG.info("UNFINISHED_START case=AFTER_RESTART tree={} logs={}", root.toShortString(), shape(level));
            command.accept("mode Hermes civilization");
            return false;
        }
        int now = logs(level).size();
        if (caseTicks % 200 == 0) LOG.info("UNFINISHED_WAIT case=AFTER_RESTART left={} hermes={} {}", now,
                hermes.blockPosition().subtract(root).toShortString(), StockProbe.tasks().state(agent("Hermes")));
        if ((now > 0 || gathering("Hermes")) && caseTicks < PATIENCE) return false;
        LOG.info("UNFINISHED_RESULT case=AFTER_RESTART before={} left={} ticks={}", before, now, caseTicks);
        check(before > 0, "Nothing was left standing when the server stopped");
        check(REPORT || now == 0, "The tree from before the restart was never finished: " + shape(level));
        return true;
    }

    private void prepare(ServerLevel level, EntityPlayerMPFake atlas, EntityPlayerMPFake hermes, Consumer<String> command, Case scene) {
        ready = true;
        caseTicks = interrupted = 0;
        command.accept("mode Atlas manual");
        command.accept("mode Hermes manual");
        for (var name : List.of("Atlas", "Hermes")) if (StockProbe.tasks().busy(agent(name))) command.accept("cancel " + name);
        root = site(number);
        kit(atlas, 0);
        kit(hermes, scene == Case.HIGH_CROWN ? 0 : 6);
        place(hermes, YARD);
        if (ornaments.isEmpty()) ornaments(level);
        var toward = Vec3.atCenterOf(YARD).subtract(Vec3.atCenterOf(root)).normalize().scale(4);
        place(atlas, root.offset((int) Math.round(toward.x), 0, (int) Math.round(toward.z)));
        other = null;
        // Start at the trunk. A fork with open air under it is another matter, and the last one needs a climb.
        for (long seed = 40 + number * 1000L; ; seed++) {
            check(seed < 640 + number * 1000L, "No fitting acacia for " + scene);
            plant(level, root, seed);
            int top = logs(level).stream().mapToInt(BlockPos::getY).max().orElseThrow() - root.getY();
            if (!openFork(level) && !(scene == Case.SUPPLY && lowBend(level)) && top >= (scene == Case.KNOCKED || scene == Case.HIGH_CROWN ? 8 : 5)) break;
            clear(level, root);
        }
        if (scene == Case.FORGOTTEN || scene == Case.HIGH_CROWN) {
            // Everything but the top was cut long ago. Nobody has any record of it.
            int top = logs(level).stream().mapToInt(BlockPos::getY).max().orElseThrow();
            int keep = scene == Case.FORGOTTEN ? root.getY() + 5 : top - 1;
            for (var log : logs(level)) if (log.getY() < keep) level.setBlockAndUpdate(log, Blocks.AIR.defaultBlockState());
            place(atlas, YARD.north(8));
        }
        if (scene == Case.HIGH_CROWN) plant(level, other = root.offset(-9, 0, 9), 77);
        if (scene == Case.SUPPLY) plant(level, other = YARD.east(5), 78);
    }

    private boolean openFork(ServerLevel level) {
        return logs(level).stream().anyMatch(log -> log.getY() >= root.getY() + 3 && log.getY() <= root.getY() + 6 && level.getBlockState(log.below()).isAir());
    }

    /** Side logs so low that the harvest itself does not count them to the tree. */
    private boolean lowBend(ServerLevel level) {
        return logs(level).stream().anyMatch(log -> log.getY() < root.getY() + 3 && (log.getX() != root.getX() || log.getZ() != root.getZ()));
    }

    private void clear(ServerLevel level, BlockPos tree) {
        for (var cell : BlockPos.betweenClosed(tree.offset(-8, 0, -8), tree.offset(8, 16, 8))) {
            var state = level.getBlockState(cell);
            if ((state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) && ornaments.stream().noneMatch(o -> o.distManhattan(cell) <= 2))
                level.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private void interrupt(MinecraftServer server, EntityPlayerMPFake atlas, Consumer<String> command, Case scene) {
        switch (scene) {
            case LOGOUT -> command.accept("remove Atlas");
            case CANCELLED, SUPPLY -> command.accept("cancel Atlas");
            case FULL_PACK -> {
                for (int i = 0; i < 36; i++) if (atlas.getInventory().getItem(i).isEmpty() || atlas.getInventory().getItem(i).is(Items.ACACIA_LOG))
                    atlas.getInventory().setItem(i, new ItemStack(Items.BIRCH_PLANKS, 64));
            }
            case DEATH -> atlas.kill(server.overworld());
            // One blow from a mob. The worker lands beside the pillar with the crown still up.
            case KNOCKED -> atlas.knockback(1.1, 1, 0.2, server.overworld().damageSources().generic(), 1);
            default -> throw new AssertionError(scene);
        }
        // Atlas alone must recover from the blow. Everywhere else he is gone or on orders, and Hermes has a free hand.
        if (scene == Case.KNOCKED) command.accept("mode Atlas civilization");
        else if (scene != Case.SUPPLY) command.accept("mode Hermes civilization");
    }

    private boolean onPillar(ServerLevel level, EntityPlayerMPFake p) {
        return p.onGround() && p.getBlockY() >= root.getY() + 3 && level.getBlockState(p.blockPosition().below()).is(Blocks.ACACIA_LOG);
    }

    private boolean close(ServerLevel level, Case scene, int now) {
        LOG.info("UNFINISHED_RESULT case={} before={} left={} ticks={} shape={}", scene, before, now, caseTicks - interrupted, shape(level));
        left.put(scene.name(), now);
        clear(level, root);
        if (other != null) clear(level, other);
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(YARD).inflate(48))) item.discard();
        ready = false;
        caseTicks = 0;
        number++;
        return false;
    }

    private boolean finish(ServerLevel level) {
        LOG.info("UNFINISHED_SUMMARY {}", left);
        check(REPORT || left.values().stream().allMatch(n -> n == 0), "Trees left standing: " + left);
        check(ornaments.stream().allMatch(pos -> level.getBlockState(pos).is(Blocks.ACACIA_LOG)),
                "Cut into something a player built");
        return true;
    }

    /** Three hanging pieces that are no leftovers: dressed with placed leaves, joined to boards, and inside a yard. */
    private void ornaments(ServerLevel level) {
        var placed = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
        var grown = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int i = 0; i < 3; i++) {
            var log = YARD.offset(i == 0 ? -7 : i == 1 ? 0 : 0, 4, i == 0 ? 0 : i == 1 ? -8 : 8);
            ornaments.add(log);
            level.setBlockAndUpdate(log, Blocks.ACACIA_LOG.defaultBlockState());
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(log.relative(side), i == 0 ? placed : grown);
            level.setBlockAndUpdate(log.above(), i == 0 ? placed : grown);
            if (i == 1) level.setBlockAndUpdate(log.east(), Blocks.ACACIA_PLANKS.defaultBlockState());
            if (i == 2) StockProbe.tasks().claims().reserveYard(new AABB(log.below(4)).inflate(1, 6, 1));
        }
    }

    private void plant(ServerLevel level, BlockPos at, long seed) {
        var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(TreeFeatures.ACACIA).value();
        check(feature.place(level, level.getChunkSource().getGenerator(), RandomSource.create(seed), at), "No acacia grew at " + at);
    }

    private List<BlockPos> logs(ServerLevel level) {
        var found = new ArrayList<BlockPos>();
        for (var cell : BlockPos.betweenClosed(root.offset(-5, 0, -5), root.offset(5, 16, 5)))
            if (level.getBlockState(cell).is(Blocks.ACACIA_LOG) && !ornaments.contains(cell)) found.add(cell.immutable());
        return found;
    }

    private String shape(ServerLevel level) {
        return logs(level).stream().sorted(java.util.Comparator.comparingInt(BlockPos::getY))
                .map(pos -> pos.subtract(root)).map(pos -> pos.getX() + "," + pos.getY() + "," + pos.getZ()).toList().toString();
    }

    private static void kit(EntityPlayerMPFake p, int climbing) {
        var pack = p.getInventory();
        pack.clearContent();
        int slot = 0;
        for (var stack : List.of(new ItemStack(Items.IRON_AXE), new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_SHOVEL),
                new ItemStack(Items.IRON_SWORD), new ItemStack(Items.COOKED_BEEF, 48), new ItemStack(Items.OAK_LOG, 48),
                new ItemStack(Items.OAK_PLANKS, 64), new ItemStack(Items.OAK_PLANKS, 64), new ItemStack(Items.TORCH, 16),
                new ItemStack(Items.COBBLESTONE, 32))) pack.setItem(slot++, stack);
        if (climbing > 0) pack.setItem(slot, new ItemStack(Items.ACACIA_LOG, climbing));
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    private static void place(EntityPlayerMPFake p, BlockPos at) {
        p.snapTo(Vec3.atBottomCenterOf(at));
        p.connection.resetPosition();
    }

    private static boolean gathering(String name) { return StockProbe.tasks().job(agent(name)) instanceof Gather; }
    private static Agent agent(String name) { return new Agent(name, name); }

    private static EntityPlayerMPFake player(MinecraftServer server, String name) {
        return server.getPlayerList().getPlayerByName("AI." + name) instanceof EntityPlayerMPFake p ? p : null;
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("olympus-test");

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
