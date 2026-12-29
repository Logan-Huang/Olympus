package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable paired swim. Same flush north bank, with or without a screen across the pool.
 * No commission, travel order or movement inputs from this scene. */
public final class SurfaceBankProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 1_200);
    private final List<Pool> pools = List.of(new Pool("Atlas", 200, false), new Pool("Persephone", 248, true));
    private final List<Agent> crew = pools.stream().map(pool -> pool.agent).toList();
    private Reflexes reflexes;
    private Tasks tasks;
    private int ticks, started;

    @Override public int limit() { return BUDGET + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            for (var a : crew) command.accept("spawn " + a.alias());
            return false;
        }
        if (tasks == null) {
            if (!SiteStage.here(server, crew)) return false;
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            tasks = StockProbe.tasks();
            for (var pool : pools) {
                command.accept("mode " + pool.agent.alias() + " manual");
                command.accept("combat " + pool.agent.alias() + " false");
                pool.stage(SiteStage.player(server, pool.agent));
            }
            return false;
        }
        if (started == 0) {
            if (!SiteStage.here(server, crew)) return false;
            for (var pool : pools)
                if (!NavigationTerrain.loaded(server.overworld(), pool.start, pool.bank)) return false;
            for (var pool : pools) SiteStage.put(SiteStage.player(server, pool.agent), pool.start);
            started = ticks;
            return false;
        }
        for (var pool : pools) if (!pool.done) pool.observe(SiteStage.player(server, pool.agent), ticks - started);
        if (pools.stream().anyMatch(pool -> !pool.done)) return false;
        for (var pool : pools) check(pool.passed(), "Bank recovery failed for " + pool.agent.alias() + ", see SURFACE_BANK");
        return true;
    }

    private final class Pool {
        final Agent agent;
        final BlockPos center, start, bank;
        final boolean screened;
        int wet, surface, takeovers, firstLook, firstSight, visible, choice, adjacent, passage, landing, dry;
        int surveys, exhausted;
        boolean wasSurface, exhaustedAtSight, done;
        Vec3 sightFrom, landedAt;
        BlockPos target;
        WaterCrossing.Exits survey;

        Pool(String name, int x, boolean screened) {
            agent = new Agent(name, name);
            center = new BlockPos(x, SiteStage.FLOOR, 216);
            start = center.south(4).below(2);
            bank = center.north(6);
            this.screened = screened;
        }

        // As in SurfaceBackfillProbe, except for a five-wide partition with three water columns on either side.
        void stage(EntityPlayerMPFake p) {
            var level = p.level();
            level.getChunkAt(center);
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                var at = center.offset(x, 0, z);
                boolean wall = Math.abs(x) == 6 || Math.abs(z) == 6 || screened && z == 0 && Math.abs(x) <= 2;
                for (int y = -3; y < (wall && !at.equals(bank) ? 2 : 0); y++)
                    level.setBlock(at.above(y), (wall ? Blocks.STONE : Blocks.WATER).defaultBlockState(), 2);
            }
            SiteStage.put(p, center.south(10));
            SiteStage.kit(p, Map.of("iron_ingot", 4, "raw_iron", 5, "crafting_table", 1, "cobblestone", 423));
        }

        // Independently test what the eyes can see. Never advance or restart the production search.
        void sight(EntityPlayerMPFake p, int age) {
            int water = WaterCrossing.waterTop(p);
            if (p.isUnderWater() || water != bank.getY() - 1) return;
            boolean seen = bank.equals(WaterCrossing.bank(p, bank.getX(), bank.getZ(), water));
            if (seen) visible++;
            if (seen && firstSight == 0) {
                firstSight = age;
                sightFrom = p.position();
                exhaustedAtSight = survey != null && survey.exhausted();
            }
            if (firstLook != 0 || p.getEyePosition().y < bank.getY()) return;
            firstLook = age;
            if (!screened) {
                check(seen, "Clear control missing its bank at " + p.position());
                return;
            }
            var hit = WaterCrossing.look(p, Vec3.atBottomCenterOf(bank).add(0, -0.02, 0));
            check(!seen && hit != null && hit.getType() == HitResult.Type.BLOCK
                    && hit.getBlockPos().getZ() == center.getZ() && Math.abs(hit.getBlockPos().getX() - center.getX()) <= 2,
                    "Partition did not initially hide the bank at " + p.position());
        }

        void observe(EntityPlayerMPFake p, int age) {
            var bag = p.getInventory();
            check(!tasks.busy(agent) && p.isAlive() && p.getHealth() == p.getMaxHealth() && p.hurtTime == 0
                    && bag.countItem(Items.IRON_INGOT) == 4 && bag.countItem(Items.RAW_IRON) == 5
                    && bag.countItem(Items.CRAFTING_TABLE) == 1 && bag.countItem(Items.COBBLESTONE) == 423,
                    "Unexpected work, damage or cargo change for " + agent.alias() + " at " + p.position());
            String state = reflexes.state(agent);
            boolean surfacing = state.equals("survival SURFACE");
            if (surfacing) {
                surface++;
                if (!wasSurface) takeovers++;
                observeChoice(age);
            }
            wasSurface = surfacing;
            if (p.isInWater()) {
                wet++;
                sight(p, age);
            }
            if (passage == 0 && p.getBlockZ() == center.getZ() && Math.abs(p.getBlockX() - center.getX()) > 2)
                passage = age;
            boolean grounded = wet > 0 && p.onGround() && !p.isInLiquid();
            if (grounded && landing == 0) {
                landing = age;
                landedAt = p.position();
                check(p.getBlockX() == bank.getX() && landedAt.y == bank.getY()
                        && p.getBoundingBox().minZ < bank.getZ() + 1, "Unexpected landing " + landedAt);
            }
            dry = grounded && state.isEmpty() ? dry + 1 : 0;
            done = dry >= 4 || age >= BUDGET;
            if (done) Olympus.LOG.info("SURFACE_BANK agent={} screened={} ticks={} wet={} surface={} takeovers={} "
                            + "firstLook={} firstSight={} from={} visible={} surveys={} exhausted={} exhaustedAtSight={} choice={} target={} "
                            + "adjacent={} passage={} landing={} feet={} dry={} hp={} cargoIntact=true at={}",
                    agent.alias(), screened, age, wet, surface, takeovers, firstLook, firstSight, sightFrom, visible,
                    surveys, exhausted, exhaustedAtSight, choice, target, adjacent, passage, landing, landedAt, dry,
                    p.getHealth(), p.position());
        }

        void observeChoice(int age) {
            Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
            var state = states.get(agent);
            EmergencyExit exit = field(state.getClass(), state, "exit");
            WaterCrossing.Exits scan = field(EmergencyExit.class, exit, "exits");
            if (scan != null && scan != survey) {
                survey = scan;
                surveys++;
            }
            if (scan != null && scan.exhausted() && exhausted == 0) exhausted = age;
            if (choice == 0) {
                target = field(EmergencyExit.class, exit, "bank");
                if (target != null) choice = age;
            }
            Vec3 shore = field(EmergencyExit.class, exit, "shore");
            if (adjacent == 0 && shore != null && bank.equals(BlockPos.containing(shore))) adjacent = age;
        }

        boolean passed() {
            return wet >= 20 && surface >= 20 && firstLook > 0 && firstSight > 0 && landing >= firstSight && dry >= 4
                    && (!screened || firstSight > firstLook && passage > 0);
        }
    }
}
