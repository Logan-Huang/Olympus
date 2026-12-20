package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

/**
 * Phases 230-234, test-only fixtures: a plain chat request is parsed exactly as typed, then Atlas obtains the item
 * with survival skills (chopping placed trees, quarrying a placed stone ledge, crafting, smelting) and hands it to
 * Hermes. Fixtures place the trees, the ledge and any starting stock; the order itself never creates an item.
 */
public final class RequestProbe {
    private final int phase;
    private int ticks, stage, logsPlaced, stonePlaced;
    private Tasks tasks;
    private Agent atlas;
    private EntityPlayerMPFake hermes;
    private SupplyTrip job;
    private BlockPos stand;
    private final List<BlockPos> trees = new ArrayList<>();
    private final List<BlockPos> ledge = new ArrayList<>();

    public RequestProbe(int phase) { this.phase = phase; }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var players = server.getPlayerList();
        var p = (EntityPlayerMPFake) players.getPlayerByName("AI.Atlas");
        check(p != null && p.isAlive(), "Atlas is gone");
        var level = p.level();
        check(++ticks < 30000, "request phase " + phase + " stalled at " + (job == null ? "setup" : job.detail()));
        if (ticks == 1) {
            tasks = StockProbe.tasks();
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                var roster = AgentManager.class.getDeclaredField("roster");
                roster.setAccessible(true);
                atlas = ((Roster) roster.get(field.get(null))).find("Atlas").orElseThrow();
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("No manager", e);
            }
            server.tickRateManager().setTickRate(80);
            command.accept("spawn Hermes");
            return false;
        }
        if (hermes == null) {
            hermes = (EntityPlayerMPFake) players.getPlayerByName("AI.Hermes");
            return false;
        }
        if (!hermes.onGround() && stand == null) return false;
        if (stand == null) {
            stand = p.blockPosition().immutable();
            check(p.getInventory().isEmpty(), "Atlas must start with an empty pack");
            hermes.snapTo(Vec3.atBottomCenterOf(stand.west(6)), 90, 0);
            hermes.connection.resetPosition();
            fixtures(p);
            return false;
        }
        if (job == null) {
            job = next(p);
            if (job == null) return report(p);
            LoggerFactory.getLogger("olympus-test").info("REQUEST phase={} stage={} order={}", phase, stage, job.detail());
            return false;
        }
        if (ticks % 200 == 0) LoggerFactory.getLogger("olympus-test").info("REQUEST phase={} at={} job={}",
                phase, p.blockPosition().toShortString(), job.detail());
        var result = job.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        check(result == Skill.Outcome.SUCCESS, "phase " + phase + " stage " + stage + " failed: " + job.detail()
                + " pack=" + MenuActions.inventory(p) + " recipient=" + MenuActions.inventory(hermes));
        job = null;
        stage++;
        return false;
    }

    /** The order for this stage, parsed from the exact chat text, or null when the phase is complete. */
    private SupplyTrip next(EntityPlayerMPFake p) {
        String text = switch (phase * 10 + stage) {
            case 2300 -> "give me a stone pickaxe";
            case 2310 -> "give me 32 oak planks";
            case 2320 -> "i need 4 torches";
            case 2330 -> "give me some wood";
            case 2331 -> "I need sixteen torchs";
            case 2340 -> "give me three iron ingots";
            default -> null;
        };
        if (text == null) return null;
        var request = SupplyRequest.parse(text);
        check(request != null && request.kind() == SupplyRequest.Kind.GIVE && request.handOver(), "unparsed: " + text);
        return new SupplyTrip(tasks, atlas, hermes, request, null, request.count(), true, null);
    }

    private void fixtures(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        switch (phase) {
            case 230 -> {
                tree(p, stand.north(5));
                tree(p, stand.north(5).east(4));
                ledge(p, stand.east(6), 6);
            }
            case 231 -> {
                tree(p, stand.north(5));
                tree(p, stand.north(5).east(4));
                tree(p, stand.north(5).west(4));
            }
            case 232 -> {
                tree(p, stand.north(5));
                tree(p, stand.north(5).east(4));
                tree(p, stand.north(5).west(4));
                ledge(p, stand.east(6), 12);
            }
            case 233 -> {
                inv.add(new ItemStack(Items.OAK_LOG, 16));
                inv.add(new ItemStack(Items.BIRCH_LOG, 10));
                inv.add(new ItemStack(Items.TORCH, 20));
            }
            case 234 -> {
                inv.add(new ItemStack(Items.RAW_IRON, 3));
                inv.add(new ItemStack(Items.COBBLESTONE, 8));
                inv.add(new ItemStack(Items.OAK_PLANKS, 8));
            }
            default -> throw new AssertionError("Unknown request phase " + phase);
        }
    }

    private void tree(EntityPlayerMPFake p, BlockPos root) {
        for (int i = 0; i < 4; i++) p.level().setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            p.level().setBlockAndUpdate(root.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(x) + Math.abs(z)));
        trees.add(root);
        logsPlaced += 4;
    }

    /** One-high exposed stone on the surface, two rows deep. */
    private void ledge(EntityPlayerMPFake p, BlockPos start, int count) {
        for (int i = 0; i < count; i++) {
            var pos = start.offset(i / 2, 0, i % 2);
            p.level().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            ledge.add(pos);
            stonePlaced++;
        }
    }

    private int logsLeft(EntityPlayerMPFake p) {
        int n = 0;
        for (var root : trees) for (int i = 0; i < 4; i++) if (p.level().getBlockState(root.above(i)).is(Blocks.OAK_LOG)) n++;
        return n;
    }

    private int stoneLeft(EntityPlayerMPFake p) {
        return (int) ledge.stream().filter(pos -> p.level().getBlockState(pos).is(Blocks.STONE)).count();
    }

    /** Furnaces standing anywhere around the fixture, placed by the crew with a real use action. */
    private int furnaces(EntityPlayerMPFake p) {
        int n = 0;
        for (var pos : BlockPos.betweenClosed(stand.offset(-16, -3, -16), stand.offset(16, 3, 16)))
            if (p.level().getBlockState(pos).is(Blocks.FURNACE)) n++;
        return n;
    }

    private static int plain(EntityPlayerMPFake p, Item item) {
        return p.getInventory().getNonEquipmentItems().stream()
                .filter(s -> s.is(item) && s.getComponentsPatch().isEmpty()).mapToInt(ItemStack::getCount).sum();
    }

    private boolean report(EntityPlayerMPFake p) {
        var got = MenuActions.inventory(hermes).stream().filter(s -> s.count() > 0).toList();
        int chopped = logsPlaced - logsLeft(p);
        int quarried = stonePlaced - stoneLeft(p);
        switch (phase) {
            case 230 -> {
                check(plain(hermes, Items.STONE_PICKAXE) == 1, "no stone pickaxe handed over: " + got);
                check(chopped >= 3 && quarried >= 3, "did not chop and quarry: logs=" + chopped + " stone=" + quarried);
                check(p.getInventory().countItem(Items.WOODEN_PICKAXE) == 1, "crafter lost its own wooden pickaxe");
            }
            case 231 -> {
                check(plain(hermes, Items.OAK_PLANKS) == 32, "wrong planks: " + got);
                check(chopped >= 8, "did not chop 8 oak logs: " + chopped);
            }
            case 232 -> {
                check(plain(hermes, Items.TORCH) == 4, "wrong torches: " + got);
                check(chopped >= 4 && quarried >= 8, "did not chop and quarry: logs=" + chopped + " stone=" + quarried);
                check(furnaces(p) == 1 || p.getInventory().countItem(Items.FURNACE) == 1, "no furnace was built");
            }
            case 233 -> {
                check(plain(hermes, Items.OAK_LOG) == 16 && plain(hermes, Items.BIRCH_LOG) == 0, "wrong wood: " + got);
                check(plain(hermes, Items.TORCH) == 16, "wrong torches: " + got);
                check(plain(p, Items.TORCH) == 4 && plain(p, Items.BIRCH_LOG) == 10, "took too much: " + MenuActions.inventory(p));
            }
            case 234 -> {
                check(plain(hermes, Items.IRON_INGOT) == 3, "no iron ingots: " + got);
                check(p.getInventory().countItem(Items.RAW_IRON) == 0, "raw iron left over");
            }
            default -> throw new AssertionError("Unknown request phase " + phase);
        }
        LoggerFactory.getLogger("olympus-test").info("REQUEST_PROBE phase={} handed={} chopped={} quarried={} ticks={}",
                phase, got, chopped, quarried, ticks);
        return true;
    }
}
