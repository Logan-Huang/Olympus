package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Only the two initial sight lines reproduce observations. Both banks are synthetic. */
public final class SpruceRiseProbe implements SiteLab {
    private static final int HEIGHT = 4;
    private final boolean snow = switch (System.getProperty("olympus.test.labCase", "rise")) {
        case "rise" -> false;
        case "snow" -> true;
        default -> throw new IllegalArgumentException("Use -PlabCase=rise or -PlabCase=snow");
    };
    private final BlockPos root = new BlockPos(200, SiteStage.FLOOR + (snow ? 0 : 2), 200);
    private final BlockPos start = snow ? root.east(14) : root.offset(2, -2, 9);
    private final BlockPos screen = root.offset(8, 1, 0);
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private Gather gather;
    private Tasks.Completion end;
    private int staged, started, speed, witnessed;
    private BlockPos step, firstCut, violation;

    @Override public int limit() { return 6000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, scout);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost the survival scout");
        int now = server.getTickCount();
        if (staged == 0) {
            if (p.onGround()) stage(p, now);
            return false;
        }
        if (gather == null) {
            if (now - staged >= 30 && p.onGround()) begin(p, now);
            return false;
        }
        if (!snow && step == null && firstCut == null && p.onGround() && p.getBlockY() == root.getY() - 1
                && p.getBlockX() >= root.getX() + 3) step = p.blockPosition().immutable();
        check(violation == null, "Unwitnessed, unclaimed or unrelated break at " + violation);
        int age = now - started;
        if (end == null) {
            if (age > 5200 || !tasks.current(scout, id) || !tasks.assigned(scout, gather))
                throw new AssertionError("Lost or stalled gather at " + p.blockPosition() + " step=" + step
                        + " firstCut=" + firstCut + " age=" + age + " action=" + gather.detail());
            return false;
        }
        var stats = p.getStats();
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        int missing = 0;
        for (int y = 0; y < HEIGHT; y++) if (!p.level().getBlockState(root.above(y)).is(Blocks.SPRUCE_LOG)) missing++;
        check(end.id().equals(id) && end.agent().equals(scout) && !tasks.claims().harvesting(p, root)
                && cut == witnessed && cut == missing, "Unexpected cuts or unreleased column " + end);
        if (snow) for (int z = -2; z <= 2; z++)
            check(p.level().getBlockState(screen.south(z)).is(Blocks.SNOW), "Removed the snow screen");
        boolean refused = snow && end.status().equals("failed") && gather.bare();
        if (refused) {
            check(cut == 0 && held == 0 && picked == 0 && gather.collected() == 0, "Partial harvest reported as refusal");
        } else {
            check(end.status().equals("succeeded") && (snow || step != null) && firstCut != null
                    && !p.level().getBlockState(root).is(Blocks.SPRUCE_LOG) && held > 0 && picked == held
                    && cut >= held && gather.collected() == held, "No paid local pickup at " + p.blockPosition()
                    + " step=" + step + " firstCut=" + firstCut + " mined=" + cut + " picked=" + picked
                    + " held=" + held + " end=" + end);
        }
        p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, speed, server);
        Olympus.LOG.info("LAB_RESULT scene=spruceRise case={} result={} ticks={} step={} firstCut={} "
                        + "witnessed={} mined={} picked={} held={} detail={}", snow ? "snow" : "rise",
                refused ? "refused" : "harvested", age, step, firstCut, witnessed, cut, picked, held, end.detail());
        return true;
    }

    private void stage(EntityPlayerMPFake p, int now) {
        var level = p.level();
        var server = level.getServer();
        check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                && p.getInventory().isEmpty(), "Expected an empty, fresh SiteLab");
        server.tickRateManager().setTickRate(120);
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        SiteStage.put(p, start);
        level.getChunkAt(root);
        if (snow) {
            // Screen the base, with open ends and visible upper wood. Do not force a route.
            for (int z = -2; z <= 2; z++) {
                level.setBlockAndUpdate(screen.south(z).below(), Blocks.GRASS_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(screen.south(z), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3));
            }
        } else {
            // The south face is two blocks high. The only intermediate landing is on the east.
            for (int x = -3; x <= 4; x++) for (int z = -3; z <= 3; z++) {
                level.setBlockAndUpdate(root.offset(x, -2, z), (x >= 3 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                if (x < 3) level.setBlockAndUpdate(root.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState());
            }
        }
        for (int y = 0; y < HEIGHT; y++) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) level.setBlockAndUpdate(root.offset(x, HEIGHT, z), leaves);
        staged = now;
    }

    private void begin(EntityPlayerMPFake p, int now) {
        var claims = tasks.claims();
        var ray = Sight.ray(p, Vec3.atCenterOf(root), Sight.RANGE);
        check(p.blockPosition().equals(start) && p.getInventory().isEmpty() && !claims.inYard(root)
                && !claims.building(root) && Protection.permits(p, root) && !p.isWithinBlockInteractionRange(root, 0)
                && Sight.hits(ray, snow ? screen : root) && Sight.spots(p, root) == !snow && Sight.spots(p, root.above(2)),
                "Invalid initial sight line from " + p.blockPosition() + " hit=" + (ray == null ? null : ray.getBlockPos()));
        // Observe the actual crosshair before each break. Never rotate the player, authorize a cut or supply a target.
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
            if (player != p || end != null || !state.is(Blocks.SPRUCE_LOG)) return true;
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            if (!p.onGround() || !p.isWithinBlockInteractionRange(pos, 0) || !Protection.permits(p, pos)
                    || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos) || !claims.harvesting(p, pos)
                    || pos.getX() != root.getX() || pos.getZ() != root.getZ()
                    || pos.getY() < root.getY() || pos.getY() >= root.getY() + HEIGHT) violation = pos.immutable();
            if (firstCut == null) firstCut = p.blockPosition().immutable();
            witnessed++;
            return true;
        });
        Olympus.LOG.info("LAB_PROGRESS scene=spruceRise feet={} hit={} screened={}", start.subtract(root),
                ray.getBlockPos().subtract(root), snow);
        started = now;
        gather = new Gather(claims, 1, null, 24).ofWood("spruce").forCrew();
        tasks.start(scout, p, id, gather, result -> end = result);
    }
}
