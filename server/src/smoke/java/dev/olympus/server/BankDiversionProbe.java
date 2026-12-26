package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Observe the real manager handoff between two reopened grade payments. */
public final class BankDiversionProbe implements SiteLab {
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private static final BlockPos ORIGIN = new BlockPos(64, SiteStage.FLOOR, 80);
    private static final BlockPos START = ORIGIN.offset(-5, 0, 3), LAWN = ORIGIN;
    private static final BlockPos A = ORIGIN.offset(3, 0, 3), B = A.south(), OUT = ORIGIN.offset(46, 0, 3);
    private static final List<BlockPos> PAIR = List.of(A, B);
    private static final int WIDTH = 21, LENGTH = 7;
    private static final int BUDGET = 3200;
    private final boolean crater = switch (System.getProperty("olympus.test.labCase", "alone")) {
        case "alone" -> false;
        case "crater" -> true;
        default -> throw new IllegalArgumentException("Use alone or crater");
    };
    private AgentManager manager;
    private SchematicBuild build;
    private Skill worker;
    private BitSet done, paid, busy, parked;
    private int a, b, lawn, age, tick, staged, damage, speed, blast, outside, reopened;
    private int load, wanted, returned, carried, first, confirmed, nextClaim, second, completed, claimed, filled;
    private BlockPos other;
    private Craters.Crater rival;
    private boolean readyAtClick, seenAtClick, inspected;

    @Override public int limit() { return BUDGET + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++tick == 1) {
            check(level.getSeed() == 20261217L && StockProbe.tasks().activeCount() == 0
                    && Craters.view(level).isEmpty(), "Use an empty disposable SiteLab");
            manager = field(Olympus.class, null, "manager");
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            server.tickRateManager().setTickRate(80);
            return false;
        }
        var p = SiteStage.player(server, ATLAS);
        if (p == null) return false;
        if (staged == 0) {
            stage(server, level, p);
            staged = tick;
            return false;
        }
        if (tick < staged + 30) return false;
        if (build == null) {
            check(p.onGround() && START.equals(p.blockPosition()) && Farm.ready(p), "Invalid bank start");
            command.accept("mode Atlas civilization");
            manager.launchSchematic(new CrewOrder<>(List.of(ATLAS), Map.of(), Set.of()), ORIGIN.offset(10, 0, 3), true);
            build = manager.schematicBuild();
            List<Skill> members = field(SchematicBuild.class, build, "members");
            check(ORIGIN.equals(build.origin) && members.size() == 1, "Wrong commission");
            worker = members.getFirst();
            done = field(SchematicBuild.class, build, "done");
            paid = field(SchematicBuild.class, build, "paidHere");
            busy = field(SchematicBuild.class, build, "busy");
            parked = field(SchematicBuild.class, build, "parked");
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            return false;
        }
        age++;
        check(Survival.allowed(ATLAS, p) && p.isAlive() && !p.isInLiquid() && !p.isOnFire()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                && StockProbe.tasks().assigned(ATLAS, worker) && manager.schematicBuild() == build,
                "Lost original healthy builder at " + age);
        if (blast == 0) {
            check(age < 500, "Setup never verified both targets " + build.status());
            Set<Integer> growing = field(SchematicBuild.class, build, "growing");
            if (age < 60 || !done.get(a) || !done.get(b) || !growing.contains(lawn)
                    || SiteDamage.owner(level, A) != SiteDamage.Owner.BUILDING
                    || SiteDamage.owner(level, B) != SiteDamage.Owner.BUILDING) return false;
            check(build.prefilled() == 2 && paid.isEmpty() && p.getInventory().isEmpty(), "Unexpected prior payment");
            if (outside == 0) {
                if (crater) {
                    check(!withinOffer(p) && Craters.inZone(level, OUT) && !Craters.plot(level, OUT)
                            && Protection.permits(p, OUT), "External blast setup outside settlement or too close");
                    detonate(level, p, Vec3.atCenterOf(OUT));
                    rival = Craters.view(level).stream().filter(c -> c.cells.containsKey(OUT)).findFirst().orElseThrow();
                    check(rival.kind == CraterPlan.Kind.BLAST && rival.center.equals(OUT) && rival.cells.size() == 1
                            && Craters.available(level) && SiteDamage.owner(level, OUT) == SiteDamage.Owner.NONE
                            && level.getBlockState(OUT).isAir(), "Expected one eligible outside blast");
                }
                outside = age;
                return false;
            }
            if (age - outside < 5) return false;
            detonate(level, p, Vec3.atCenterOf(A).add(0, 0, 0.5));
            for (var at : PAIR) {
                var site = SiteDamage.ledger(level).missing(at);
                check(level.getBlockState(at).isAir() && site != null && site.corner.equals(ORIGIN)
                        && site.lost.get(at).cause() == DamageLedger.Cause.BLAST && !Craters.recorded(level, at),
                        "Grade loss belongs to original order at " + at);
            }
            blast = age;
            return false;
        }
        if (reopened == 0) {
            check(age - blast < 160, "Grade receipts never reopened");
            if (done.get(a) || done.get(b)) return false;
            check(build.due().getOrDefault("dirt", 0) == 2 && paid.isEmpty(), "Incorrect reopened bill");
            reopened = age;
            Olympus.LOG.info("BANK_REOPEN crater={} externalAt={} blast={} reopened={} feet={} due={}",
                    crater, crater ? outside : 0, blast, reopened, p.blockPosition(), build.due());
        }
        return observe(server, level, p);
    }

    // Only the scheduled blasts alter the disposable scene after assignment. Remove
    // their loose drops immediately so every later pickup is earned at the borrow patch.
    private void detonate(ServerLevel level, EntityPlayerMPFake p, Vec3 center) {
        check(p.position().distanceToSqr(center) > 36, "Worker inside fixture blast");
        level.explode(null, level.damageSources().badRespawnPointExplosion(center),
                null, center, 2.0f, false, Level.ExplosionInteraction.BLOCK);
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(BlockPos.containing(center)).inflate(5)))
            drop.discard();
    }

    private boolean observe(MinecraftServer server, ServerLevel level, EntityPlayerMPFake p) {
        int held = p.getInventory().countItem(Items.DIRT);
        var stats = p.getStats();
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int grass = stats.getValue(Stats.BLOCK_MINED, Blocks.GRASS_BLOCK);
        int used = stats.getValue(Stats.ITEM_USED, Items.DIRT);
        Skill child = field(worker.getClass(), worker, "child");
        Skill repair = field(worker.getClass(), worker, "repair");
        if (child instanceof EarthLoad && load == 0) {
            wanted = field(EarthLoad.class, child, "load");
            load = age;
        } else if (load > 0 && returned == 0 && !(child instanceof EarthLoad)) {
            returned = age;
            carried = held;
            Olympus.LOG.info("BANK_RETURN start={} end={} wanted={} carried={} dug={} grass={} picked={} feet={}",
                    load, returned, wanted, carried, mined, grass, picked, p.blockPosition());
            check(carried >= 4 && carried < wanted && picked == held && mined >= picked,
                    "Setup requires a partial earth load with spare dirt for an outside repair");
        }
        int now = server.getTickCount();
        if (returned > 0 && first == 0 && !inspected && p.onGround() && p.isWithinBlockInteractionRange(A, 0)
                && p.isWithinBlockInteractionRange(B, 0) && (visible(p, A) || visible(p, B))) {
            inspected = true;
            reportChoice(p, now, "arrival");
        }
        if (crater && claimed == 0 && p.getUUID().equals(rival.worker)) {
            claimed = age;
            Olympus.LOG.info("BANK_OFFER ticks={} repair={} held={} clicks={} verified={} busy={} feet={}",
                    age, repair != null, held, build.clicks(), build.verified(), busy, p.blockPosition());
            if (!done.get(a) || !done.get(b)) reportChoice(p, now, "intercepted");
            check(repair != null && done.get(a) && done.get(b), "Crater interrupted the payable pair");
        }
        if (crater && filled == 0 && !level.getBlockState(OUT).isAir()) {
            check(claimed > 0 && level.getBlockState(OUT).is(Blocks.DIRT), "Unowned exterior fill");
            filled = age;
        }
        int placed = 0;
        for (var at : PAIR) {
            int t = index(at);
            var state = level.getBlockState(at);
            check(level.getBlockState(at.below()).is(Blocks.OBSIDIAN) && !Craters.recorded(level, at)
                    && (state.isAir() || state.is(Blocks.DIRT)) && state.is(Blocks.DIRT) == paid.get(t)
                    && (!done.get(t) || paid.get(t)), "Unpaid or unstable grade at " + at);
            if (paid.get(t)) placed++;
        }
        if (grass != 0 || held + used != picked || picked > mined || used != placed + (filled == 0 ? 0 : 1)
                || build.clicks() != placed || done.get(lawn) || paid.get(lawn) || !level.getBlockState(LAWN).is(Blocks.DIRT))
            throw new AssertionError("Dirt or receipt imbalance at " + age + " feet=" + p.blockPosition()
                    + " held=" + held + " used=" + used + " picked=" + picked + " dirtMined=" + mined
                    + " grassMined=" + grass + " placed=" + placed + " clicks=" + build.clicks()
                    + " paid=" + paid + " done=" + done + " lawn=" + level.getBlockState(LAWN)
                    + " outsidePaidAt=" + filled + " wanted=" + wanted + " action=" + worker.detail());
        if (first == 0 && placed == 1) {
            first = age;
            other = paid.get(a) ? B : A;
            int t = index(other);
            seenAtClick = visible(p, other);
            readyAtClick = ready(t, now);
            reportChoice(p, now, "first");
            Olympus.LOG.info("BANK_FIRST ticks={} held={} other={} ready={} seen={} inReach={} busy={} available={} feet={}",
                    age, held, other, readyAtClick, seenAtClick, p.isWithinBlockInteractionRange(other, 0),
                    busy.get(t), Craters.available(level), p.blockPosition());
            check(returned > 0 && seenAtClick && readyAtClick && Protection.permits(p, other)
                    && !StockProbe.tasks().claims().inUse(p, other) && held >= 3 && p.isWithinBlockInteractionRange(other, 0)
                    && Craters.available(level) == crater && (!crater || withinOffer(p) && Farm.ready(p)
                    && rival.worker == null && rival.retryAt <= level.getGameTime() && rival.lease <= level.getGameTime()
                    && !Boolean.TRUE.equals(field(Craters.Crater.class, rival, "waits"))
                    && rival.cells.containsKey(OUT) && Protection.permits(p, p.blockPosition())
                    && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10 && p.onGround()
                    && CraterMaterials.spendable("dirt", held, held) > 0), "First payment was not a competing ready choice");
        }
        if (first > 0 && nextClaim == 0 && busy.get(index(other))) {
            nextClaim = age;
            Olympus.LOG.info("BANK_NEXT ticks={} held={} other={} outsideClaim={} feet={}",
                    age, held, other, claimed, p.blockPosition());
        }
        if (first > 0 && confirmed == 0 && done.get(index(other.equals(A) ? B : A))) {
            confirmed = age;
            int t = index(other);
            Olympus.LOG.info("BANK_CONFIRM ticks={} held={} secondReady={} secondClaim={} secondPaid={} outsideClaim={} repair={}",
                    age, held, ready(t, server.getTickCount()), busy.get(t), paid.get(t), claimed, repair != null);
        }
        if (placed == 2 && second == 0) second = age;
        if (done.get(a) && done.get(b) && completed == 0) completed = age;
        if (age % 400 == 0) Olympus.LOG.info("BANK_PROGRESS ticks={} feet={} held={} used={} paid={} action={}",
                age, p.blockPosition(), held, used, paid, worker.detail());
        if ((completed == 0 || crater && claimed == 0) && age - blast < BUDGET) return false;
        Olympus.LOG.info("LAB_RESULT case=bankDiversion crater={} returned={} carried={} first={} ready={} seen={} confirmed={} "
                        + "outsideClaim={} outsidePaid={} nextClaim={} second={} verifiedAt={} delay={} held={} picked={} used={} action={}",
                crater, returned, carried, first, readyAtClick, seenAtClick, confirmed, claimed, filled, nextClaim, second,
                completed, completed == 0 ? -1 : completed - confirmed, held, picked, used, worker.detail());
        check(inspected && first > returned && confirmed >= first && nextClaim >= confirmed && second >= nextClaim
                && completed >= second && (!crater || claimed >= completed)
                && build.stats().paid() == 2 && build.verified() == 2 && build.outstandingTemporary() == 0
                && SiteDamage.target(level, A) == null && SiteDamage.target(level, B) == null,
                "Two independently paid grade repairs did not finish");
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, speed, server);
        return true;
    }

    private int index(BlockPos at) { return at.equals(A) ? a : b; }

    private boolean visible(EntityPlayerMPFake p, BlockPos at) {
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, -0.01, 0));
        SchematicSight sight = field(SchematicBuild.class, build, "sight");
        return sight.known(at) && hit != null && hit.getType() == HitResult.Type.BLOCK
                && hit.getBlockPos().equals(at.below()) && hit.getDirection() == Direction.UP;
    }

    private void reportChoice(EntityPlayerMPFake p, int now, String phase) {
        int[] until = field(SchematicBuild.class, build, "parkedUntil");
        for (var at : PAIR) {
            int t = index(at);
            Olympus.LOG.info("BANK_CHOICE ticks={} phase={} at={} ready={} seen={} inReach={} busy={} claimed={} parkLeft={} paid={}",
                    age, phase, at, ready(t, now), visible(p, at), p.isWithinBlockInteractionRange(at, 0),
                    busy.get(t), StockProbe.tasks().claims().inUse(p, at), parked.get(t) ? until[t] - now : 0, paid.get(t));
        }
    }

    // Only open ground cells with no lower course, cooldown or claim. This
    // ready() path cannot clear a park or start a shortage clock.
    private boolean ready(int t, int now) {
        if (done.get(t) || busy.get(t) || parked.get(t)) return false;
        int[] beneath = field(SchematicBuild.class, build, "beneath");
        check(beneath[t] < 0, "Dependent grade cells");
        try {
            var method = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
            method.setAccessible(true);
            return (boolean) method.invoke(build, t, now);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private boolean withinOffer(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        return OUT.atY(feet.getY()).distSqr(feet) <= 48 * 48 && Math.abs(OUT.getY() - feet.getY()) <= 16;
    }

    private void stage(MinecraftServer server, ServerLevel level, EntityPlayerMPFake p) {
        var archive = HomeStoreProbe.archive();
        check(archive.sites().isEmpty() && p.getInventory().isEmpty(), "Expected clean bank and inventory");
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        check(speed > 0, "Expected natural grass spread");
        // Keep one old, unrelated lawn waiting for spread, so the same commission
        // stays live while its two original receipts are destroyed and reopened.
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        // EarthLoad gets upper() at origin + (width, length), and near() includes
        // both ends. Even one exposed grass block can drop dirt without a dirt cut.
        int reach = EarthLoad.FARTHEST;
        for (int x = -reach; x <= WIDTH + reach; x++) for (int z = -reach; z <= LENGTH + reach; z++)
            level.setBlock(ORIGIN.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        for (var base : List.of(A, OUT)) {
            level.getChunkAt(base);
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 5; z++)
                level.setBlock(base.offset(x, -1, z), Blocks.OBSIDIAN.defaultBlockState(), 2);
        }
        level.setBlock(OUT, Blocks.DIRT.defaultBlockState(), 2);
        level.setBlock(LAWN.east(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        // Eight cuts outside the site, each with its own intact rim even after
        // the preceding pickup. A compact trench can hide the next cut's rim.
        for (int x = -9; x <= -7; x += 2) for (int z = 0; z <= 6; z += 2) {
            var at = ORIGIN.offset(x, -1, z);
            level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(at, Blocks.DIRT.defaultBlockState(), 2);
        }
        SiteStage.put(p, START);
        // The wide order keeps the older blast inside the settlement but out of
        // offer range until the builder walks east with the first load.
        var cells = new short[WIDTH * 2 * LENGTH];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", WIDTH, 2, LENGTH,
                List.of("minecraft:dirt", "minecraft:grass_block"), cells, 3, 0, 0, 0, 1).withSections(null, 1);
        for (var at : List.of(A, B, LAWN)) {
            var rel = at.subtract(ORIGIN);
            cells[model.index(rel.getX(), 0, rel.getZ())] = (short) (at.equals(LAWN) ? 1 : 0);
            level.setBlock(at, Blocks.DIRT.defaultBlockState(), 2);
        }
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-BankDiversion.schem", model, recipes, Map.of());
        var standing = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            var at = ORIGIN.offset(target.x(), target.y(), target.z());
            if (at.equals(A)) a = t;
            else if (at.equals(B)) b = t;
            else if (at.equals(LAWN)) lawn = t;
            else throw new AssertionError("Unexpected target " + at);
            if (!at.equals(LAWN)) standing.set(t);
        }
        check(plan.targets.size() == 3 && standing.cardinality() == 2 && plan.temps.isEmpty(), "Unexpected bank plan");
        archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(standing),
                List.of(), false, true));
        BlueprintLibrary library = field(AgentManager.class, manager, "library");
        library.recipes(recipes);
        try {
            var preview = BlueprintLibrary.class.getDeclaredField("schematic");
            preview.setAccessible(true);
            preview.set(library, plan);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
