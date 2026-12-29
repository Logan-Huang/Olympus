package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gameevent.EntityPositionSource;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A hypothetical shielded builder at the foot of a graded site.
 * Only the east exit differs. All inputs after staging belong to the worker and reflexes. */
public final class GradedEscapeProbe implements SiteLab {
    private final List<Trial> trials = List.of(new Trial("Atlas", 216, true), new Trial("Hermes", 312, false));
    private final List<Agent> crew = trials.stream().map(t -> t.agent).toList();
    private Tasks tasks;
    private Reflexes reflexes;
    private SchematicArchive archive;
    private int tick, staged, begun;

    @Override public int limit() { return 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++tick == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            check(level.getGameRules().get(GameRules.MOB_GRIEFING), "Blast damage must be enabled");
            for (var a : crew) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, crew)) return false;
            tasks = StockProbe.tasks();
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            archive = new SchematicArchive(Path.of("graded-escape.json"));
            for (var t : trials) {
                command.accept("mode " + t.agent.alias() + " manual");
                command.accept("combat " + t.agent.alias() + " true");
                t.stage(SiteStage.player(server, t.agent));
            }
            ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
                if (!source.is(DamageTypeTags.IS_EXPLOSION)) return;
                for (var t : trials) if (entity == t.p && t.mob != null && source.getDirectEntity() == t.mob) {
                    t.damageTick = server.getTickCount();
                    t.blocked = blocked;
                }
            });
            staged = tick;
            return false;
        }
        if (begun == 0) {
            // Allow the normal precinct cache to include both reservations.
            if (tick - staged < 105 || !SiteStage.here(server, crew) || trials.stream().anyMatch(t ->
                    !level.isPositionEntityTicking(t.start) || !level.isPositionEntityTicking(t.start.south(5))
                            || !level.isPositionEntityTicking(t.start.east(8)))) return false;
            for (var t : trials) t.startJob();
            begun = tick;
            return false;
        }
        for (var t : trials) if (!t.done) {
            if (t.mob == null) t.contact();
            else t.observe();
        }
        if (trials.stream().anyMatch(t -> !t.done)) return false;
        for (var t : trials) {
            t.listener.remove(level);
            t.site.pause();
            tasks.cancel(t.agent, t.p);
        }
        archive.close();
        for (var t : trials) check(t.passed(), "Failed graded escape for " + t.agent.alias() + ", see GRADE_RESULT");
        return true;
    }

    private final class Trial implements GameEventListener {
        final Agent agent;
        final BlockPos start;
        final boolean open;
        final UUID job = UUID.randomUUID();
        final DynamicGameEventListener<Trial> listener = new DynamicGameEventListener<>(this);
        final Map<BlockPos, Integer> foundation = new HashMap<>();
        final Set<BlockPos> standing = new HashSet<>(), verified = new HashSet<>();
        EntityPlayerMPFake p;
        SchematicBuild site;
        Skill worker;
        Creeper mob;
        PositionSource source;
        int age, yielded, pausedWork, resumed, shield, guarding, fuse, escaped, quiet;
        int blastTick = -1, damageTick = -1, stat, lost, lostBase, lostVerified;
        boolean blocked, measured, done;
        double east, closest = Double.MAX_VALUE;
        float lowHealth;

        Trial(String name, int x, boolean open) {
            agent = new Agent(name, name);
            start = new BlockPos(x, SiteStage.FLOOR, 216);
            this.open = open;
        }

        void stage(EntityPlayerMPFake player) {
            p = player;
            var level = p.level();
            var corner = start.offset(-4, 0, -5);
            level.getChunkAt(corner);
            // Five-wide terrace, two-high front and three-high rear. Its upper deck remains unpaid.
            var cells = new short[100];
            int count = 0;
            for (int y = 0; y < 4; y++) for (int z = 0; z < (y < 2 ? 5 : 4); z++) for (int x = 0; x < 5; x++) {
                cells[(y * 5 + z) * 5 + x] = (short) (y == 3 ? 2 : 1);
                count++;
                if (y < 3) level.setBlock(corner.offset(x, y, z), Blocks.DIRT.defaultBlockState(), 2);
            }
            for (int z = 0; z <= 2; z++) for (int y = 0; y <= 1; y++) {
                level.setBlock(start.offset(-1, y, z), Blocks.DIRT.defaultBlockState(), 2);
                if (!open) level.setBlock(start.offset(1, y, z), Blocks.DIRT.defaultBlockState(), 2);
            }
            var model = new SchematicFile.Model("schem", 5, 4, 5,
                    List.of("minecraft:air", "minecraft:dirt", "minecraft:oak_planks"), cells, count, 0, 0, 0, 1)
                    .withSections(null, 3);
            var recipes = SchematicRecipes.capture(level.getServer());
            var plan = SchematicPlan.analyze("Studio-Site-Grade.schem", model, recipes, Map.of());
            for (int i = 0; i < plan.targets.size(); i++) {
                var cell = plan.targets.get(i);
                if (cell.item().equals("dirt")) foundation.put(corner.offset(cell.x(), cell.y(), cell.z()), i);
            }
            check(foundation.size() == 70, "Expected the entire dirt terrace in the drawing");
            site = new SchematicBuild(plan, corner, List.of(agent), tasks, archive, recipes, null);
            tasks.claims().reserveYard(site, site.area());
            SiteStage.kit(p, Map.of("oak_planks", 20));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            SiteStage.put(p, start);
            lowHealth = p.getHealth();
        }

        void startJob() {
            check(tasks.claims().precinct().plots(p.level()).contains(site.area()), "Missing active yard");
            worker = site.member(agent);
            tasks.start(agent, p, job, worker, site::finished);
        }

        void contact() {
            check(tick - begun <= 20 && tasks.assigned(agent, worker) && site.active(), "No running site worker");
            if (site.stats().ticks() == 0) return;
            check(p.onGround() && p.blockPosition().equals(start) && site.verified() < site.total(), "Worker left the lip");
            var terrain = new NavigationTerrain(p);
            for (int i : new int[]{-1, 1, 2, 3, 4}) {
                var tile = terrain.at(new NavigationRoute.Cell(start.getX() + i, start.getZ()));
                check((tile.usable() && tile.level(p.getY())) == (open && i > 0), "Unexpected lateral view at " + i);
            }
            check(!terrain.at(new NavigationRoute.Cell(start.getX(), start.getZ() - 1)).usable(), "Missing back wall");
            mob = EntityTypes.CREEPER.create(p.level(), EntitySpawnReason.NATURAL);
            check(mob != null, "No creeper");
            mob.snapTo(Vec3.atBottomCenterOf(start).add(0, 0, 4.9), 180, 0);
            check(p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p)
                    && Math.abs(p.distanceTo(mob) - 4.9) < .15, "Expected a visible approach");
            mob.setTarget(p);
            check(mob.getTarget() == p && p.getOffhandItem().is(Items.SHIELD), "Missing target or shield");
            source = new EntityPositionSource(mob, 0);
            listener.add(p.level());
            Olympus.LOG.info("GRADE_CONTACT open={} player={} job={} feet={} mob={} id={} target={} distance={} verified={}/{}",
                    open, agent.alias(), job, p.position(), mob.position(), mob.getId(), mob.getTarget() == p,
                    p.distanceTo(mob), site.verified(), site.total());
        }

        @Override public PositionSource getListenerSource() { return source; }
        @Override public int getListenerRadius() { return 4; }

        // Capture only this mob's explosion, before block loss. Compare once after the explosion tick.
        @Override public boolean handleGameEvent(ServerLevel level, Holder<GameEvent> event, GameEvent.Context context, Vec3 at) {
            if (event != GameEvent.EXPLODE || context.sourceEntity() != mob) return false;
            blastTick = level.getServer().getTickCount();
            stat = shieldStat();
            BitSet doneCells = field(SchematicBuild.class, site, "done");
            var center = BlockPos.containing(at);
            check(NavigationTerrain.loaded(level, center.offset(-4, 0, -4), center.offset(4, 0, 4)), "Unloaded blast margin");
            for (var pos : BlockPos.betweenClosed(center.offset(-4, -4, -4), center.offset(4, 4, 4))) {
                if (!level.getBlockState(pos).isAir()) standing.add(pos.immutable());
                Integer i = foundation.get(pos);
                if (i != null && doneCells.get(i) && level.getBlockState(pos).is(Blocks.DIRT)) verified.add(pos.immutable());
            }
            Olympus.LOG.info("GRADE_BLAST open={} tick={} id={} at={} target={} feet={} blocking={} health={}",
                    open, blastTick, mob.getId(), at, mob.getTarget() == p, p.position(), p.isBlocking(), p.getHealth());
            return true;
        }

        int shieldStat() { return p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD); }

        void observe() {
            age++;
            if (mob.isAlive()) {
                listener.move(p.level());
                closest = Math.min(closest, p.distanceTo(mob));
                if (fuse == 0 && mob.getSwelling(1) > 0) fuse = age;
            }
            if (blastTick >= 0 && !measured) {
                measured = true;
                for (var pos : standing) if (p.level().getBlockState(pos).isAir()) {
                    lost++;
                    if (foundation.containsKey(pos)) lostBase++;
                    if (verified.contains(pos)) lostVerified++;
                }
            }
            lowHealth = Math.min(lowHealth, p.getHealth());
            if (shield == 0 && p.getUseItem().is(Items.SHIELD)) shield = age;
            if (guarding == 0 && p.isBlocking()) guarding = age;
            boolean same = tasks.current(agent, job) && tasks.job(agent) == worker;
            boolean active = same && tasks.assigned(agent, worker);
            if (same && !active && yielded == 0) {
                Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
                var state = states.get(agent);
                check(state != null && "CREEPER".equals(field(state.getClass(), state, "response").toString())
                        && mob.getTarget() == p, "Expected this creeper to interrupt the worker");
                yielded = age;
                pausedWork = site.stats().ticks();
                Olympus.LOG.info("GRADE_YIELD open={} tick={} response={} at={} distance={}",
                        open, age, reflexes.state(agent), p.position(), p.distanceTo(mob));
            }
            boolean safe = mob.isAlive() ? mob.getSwelling(1) == 0 && (p.distanceTo(mob) >= CreeperDefense.BREAK
                    || mob.getTarget() != p && p.distanceTo(mob) > 8)
                    : measured || mob.getRemovalReason() == Entity.RemovalReason.KILLED;
            if (yielded > 0 && resumed == 0) {
                double offset = p.getX() - start.getX() - .5;
                east = Math.max(east, offset);
                if (escaped == 0 && offset >= 4 && mob.isAlive() && safe && p.onGround() && !p.isInLiquid()) escaped = age;
                if (active && site.stats().ticks() > pausedWork) resumed = age;
            }
            quiet = resumed > 0 && safe && active && reflexes.state(agent).isEmpty() ? quiet + 1 : 0;
            done = !p.isAlive() || !same || age >= 600 || quiet >= 20;
            if (done) Olympus.LOG.info("GRADE_RESULT open={} agent={} ticks={} yielded={} resumed={} quiet={} "
                            + "shield={} guarding={} fuse={} closest={} east={} escaped={} blastTick={} damageTick={} blocked={} "
                            + "shieldStatDelta={} lost9cube={} lostFoundation={} lostVerified={} minHealth={} at={}",
                    open, agent.alias(), age, yielded, resumed, quiet, shield, guarding, fuse, closest, east, escaped,
                    blastTick, damageTick, blocked, measured ? shieldStat() - stat : 0, lost, lostBase, lostVerified, lowHealth, p.position());
        }

        boolean passed() {
            return yielded > 0 && resumed > yielded && quiet >= 20 && lowHealth == p.getMaxHealth()
                    && p.isAlive() && p.getOffhandItem().is(Items.SHIELD)
                    && (open ? escaped > 0 && blastTick < 0 && lost == 0
                    : shield > 0 && guarding >= shield && fuse > 0 && measured && damageTick == blastTick
                            && blocked && shieldStat() > stat);
        }
    }
}
