package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Interrupt between the paid placement and its first menu, with no autonomous replanning. */
public final class FirstBatchStopProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(104, SiteStage.FLOOR, 104);
    private final Agent miner = new Agent("Hades", "Hades"), peer = new Agent("Hestia", "Hestia");
    private final String mode = System.getProperty("olympus.test.labCase", "cancel");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private Tasks.Completion result;
    private List<CraftPlan.Stack> paid;
    private FurnaceBlockEntity oven;
    private int tick, staged, start, placed, released, callbacks;

    @Override public int limit() { return 900; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = SiteStage.player(server, miner);
        var other = SiteStage.player(server, peer);
        if (++tick == 1) {
            check(mode.equals("cancel") || mode.equals("replace"), "Use cancel or replace");
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Hades");
        } else if (tasks == null) {
            if (p == null) return false;
            tasks = StockProbe.tasks();
            command.accept("mode Hades manual");
            command.accept("spawn Hestia");
        } else if (staged == 0) {
            if (other == null) return false;
            command.accept("mode Hestia manual");
            SiteStage.put(p, START);
            SiteStage.put(other, START.north(2));
            SiteStage.kit(p, Map.of("furnace", 1, "raw_iron", 4, "coal", 2, "crafting_table", 1, "oak_planks", 8));
            SiteStage.kit(other, Map.of());
            staged = tick;
        } else if (start == 0) {
            if (tick - staged < 24 || !p.onGround() || !other.onGround() || !p.level().isPositionEntityTicking(START))
                return false;
            check(p.blockPosition().equals(START) && other.blockPosition().equals(START.north(2))
                    && Workshop.visible(p, Blocks.FURNACE) == null && KilnArchive.of(p.level()).stands().isEmpty()
                    && !tasks.busy(miner) && !tasks.busy(peer), "Expected a clear field");
            var pack = p.getInventory();
            check(pack.countItem(Items.FURNACE) == 1 && pack.countItem(Items.RAW_IRON) == 4
                    && pack.countItem(Items.COAL) == 2 && pack.countItem(Items.IRON_INGOT) == 0
                    && pack.countItem(Items.CRAFTING_TABLE) == 1 && pack.countItem(Items.OAK_PLANKS) == 8,
                    "Expected one fully funded batch");
            var plan = FieldKit.plan(miner, p, tasks, Direction.NORTH, new MineTrail(), true, 0);
            check(plan != null && plan.goal().objective().equals("Make shield"), "Missing personal shield order");
            paid = MenuActions.inventory(p).stream().map(s -> s.id().equals("furnace") ? s.minusOne() : s).toList();
            tasks.start(miner, p, id, plan.action(), end -> { result = end; callbacks++; });
            start = tick;
        } else return observe(p, other);
        return false;
    }

    private boolean observe(EntityPlayerMPFake p, EntityPlayerMPFake other) {
        var level = p.level();
        var claims = tasks.claims();
        if (placed == 0) {
            check(result == null && tick - start <= 40, "No placement checkpoint " + result + " " + tasks.state(miner));
            if (p.getStats().getValue(Stats.ITEM_USED, Items.FURNACE) == 0) return false;
            var stands = KilnArchive.of(level).stands();
            check(stands.size() == 1 && stands.getFirst().site().equals(stands.getFirst().at()), "Missing personal receipt");
            var at = stands.getFirst().at();
            check(tasks.current(miner, id) && FieldKilns.crews(level, at) && !Workshop.free(claims, other, at, true)
                    && tasks.skill(miner).equals("smelt"), "Unclaimed or unrelated placement at " + at);
            oven = (FurnaceBlockEntity) level.getBlockEntity(at);
            intact(p, other);
            placed = tick;
            if (mode.equals("cancel")) {
                tasks.cancel(miner, p);
                check(result != null && result.status().equals("cancelled"), "Cancellation delayed " + result);
            } else {
                // Fixture interference only. Same cell, type and facing, deliberately different block entity.
                var state = level.getBlockState(at);
                var original = oven;
                check(level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()) && level.setBlockAndUpdate(at, state),
                        "Could not replace furnace");
                oven = (FurnaceBlockEntity) level.getBlockEntity(at);
                check(original.isRemoved() && oven != null && oven != original && !FieldKilns.crews(level, at),
                        "Replacement inherited provenance");
                return false;
            }
        }
        intact(p, other);
        if (result == null) {
            check(tick - placed <= 5, "Old job still waiting at replacement");
            return false;
        }
        var at = oven.getBlockPos();
        check(callbacks == 1 && result.id().equals(id) && !tasks.busy(miner) && !claims.inUse(p, at)
                && (mode.equals("cancel") || result.status().equals("failed") && result.detail().contains("new furnace or pack changed")),
                "Unexpected end or leaked claim " + result);
        if (released == 0) {
            check(Workshop.free(claims, other, at, true) && Protection.permits(other, at) && UseBlock.open(other, at, Blocks.FURNACE)
                    && other.containerMenu instanceof FurnaceMenu menu && menu.getSlot(FurnaceMenu.INGREDIENT_SLOT).container == oven
                    && !menu.isLit() && menu.getBurnProgress() == 0, "Peer could not open the exact empty station");
            other.closeContainer();
            released = tick;
        }
        if (tick - released < 100) return false;
        check(other.getStats().getValue(Stats.CUSTOM.get(Stats.INTERACT_WITH_FURNACE)) == 1, "Expected one peer visit");
        Olympus.LOG.info("FIRST_BATCH_STOP mode={} placement={} releaseDelay={} status={} peer=1 ownerOpens=0 raw=4 coal=2 quiet=100",
                mode, placed - start, released - placed, result.status());
        return true;
    }

    private void intact(EntityPlayerMPFake p, EntityPlayerMPFake other) {
        var at = oven.getBlockPos();
        check(p.level().getBlockEntity(at) == oven && !oven.isRemoved() && oven.isEmpty()
                && !p.level().getBlockState(at).getValue(AbstractFurnaceBlock.LIT)
                && FieldKilns.crews(p.level(), at) == (placed == 0 || mode.equals("cancel")), "Station changed at " + at);
        check(p.getStats().getValue(Stats.ITEM_USED, Items.FURNACE) == 1
                && p.getStats().getValue(Stats.CUSTOM.get(Stats.INTERACT_WITH_FURNACE)) == 0
                && p.containerMenu == p.inventoryMenu && MenuActions.canUseMenu(p) && p.getOffhandItem().isEmpty()
                && MenuActions.inventory(p).equals(paid) && other.getInventory().isEmpty()
                && other.containerMenu == other.inventoryMenu, "Extra click or changed pack at " + tick + " " + result);
    }
}
