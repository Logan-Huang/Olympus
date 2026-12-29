package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static dev.olympus.server.SiteStage.check;

/**
 * One builder with sand and coal, one furnace of the crew, and eight cobblestones in it that nobody has put wood under. {@code spare}: the house takes glass only, so the
 * stones come out and the sand goes in. {@code wanted}: it takes the stones as well, so those burn first and nobody takes them out.
 * {@code :server:smokeSiteLab -PsiteLab=StaleKilnProbe -PlabCase=spare}
 */
public final class StaleKilnProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final Agent BUILDER = new Agent("Atlas", "Atlas");
    private static final BlockPos SITE = new BlockPos(112, SiteStage.FLOOR, 96), START = SITE.north(5), OVEN = START.east(2);
    private static final int TIME = 400, STONES = 8;
    private final boolean wanted = "wanted".equals(System.getProperty("olympus.test.labCase", "spare"));
    private Tasks tasks;
    private SchematicBuild build;
    private int settle, start;

    @Override public int limit() { return 1_800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn " + BUILDER.alias());
            return false;
        }
        if (!SiteStage.here(server, List.of(BUILDER))) return false;
        var p = SiteStage.player(server, BUILDER);
        if (settle == 0) {
            command.accept("mode " + BUILDER.alias() + " manual");
            command.accept("combat " + BUILDER.alias() + " false");
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of("sand", 10, "coal", 4, "bread", 8));
        }
        if (++settle < 24) return false;
        int now = server.getTickCount();
        if (build == null) {
            begin(server, p, now);
            return false;
        }
        var oven = (FurnaceBlockEntity) server.overworld().getBlockEntity(OVEN);
        var raw = oven.getItem(0);
        int stones = p.getInventory().countItem(Items.COBBLESTONE) + (raw.is(Items.COBBLESTONE) ? raw.getCount() : 0) + oven.getItem(2).getCount();
        boolean fire = server.overworld().getBlockState(OVEN).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT);
        String state = "raw=" + raw + " done=" + oven.getItem(2) + " fire=" + fire + " pack=" + SchematicSupply.held(p) + " work=" + tasks.report(BUILDER);
        if (raw.is(Items.SAND) && fire) {
            check(!wanted, "The wall wants the stones, and somebody took them out: " + state);
            check(stones == STONES, "Lost stones: " + state);
            return done("glass", now, state);
        }
        if (wanted && raw.is(Items.COBBLESTONE) && fire) return done("stone", now, state);
        check(now - start < TIME, "Nothing burns after " + TIME + " ticks: " + state);
        return false;
    }

    private boolean done(String what, int now, String state) {
        LOG.info("LAB_RESULT scene=stale-kiln case={} burns={} ticks={} {}", wanted ? "wanted" : "spare", what, now - start, state);
        return true;
    }

    private void begin(MinecraftServer server, EntityPlayerMPFake p, int now) {
        var blocks = new java.util.HashMap<BlockPos, String>();
        for (int x = 0; x < 6; x++) blocks.put(new BlockPos(x, 0, 0), "minecraft:glass");
        if (wanted) for (int x = 0; x < STONES; x++) blocks.put(new BlockPos(x, 0, 2), "minecraft:stone");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("StaleKiln", STONES, 1, 3, blocks));
        build = new SchematicBuild(plan, SITE, List.of(BUILDER), tasks, new SchematicArchive(Path.of("stale-kiln.json")), SchematicRecipes.capture(server), null);
        var claims = tasks.claims();
        claims.reserveYard(build, build.area());
        check(claims.loads.install(SiteKiln.cell(SITE), p.getUUID(), 1, now), "No site permit");
        server.overworld().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
        claims.kilns.placed(p, OVEN);
        ((FurnaceBlockEntity) server.overworld().getBlockEntity(OVEN)).setItem(0, new ItemStack(Items.COBBLESTONE, STONES));
        var kiln = claims.loads.at(SiteKiln.cell(OVEN));
        claims.loads.closed(kiln, "stone", 0, STONES, 0, SiteKiln.cell(START), now);
        FieldKilns.leave(server.overworld(), OVEN, true);
        start = now;
        tasks.start(BUILDER, p, UUID.randomUUID(), build.member(BUILDER), build::finished);
    }
}
