package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. The second scout must recover the first load, or cut fresh logs if
 * -PlabCase=missing removes the stack or -PlabCase=reserved leaves the original owner eligible.
 * In -PlabCase=coincident a different ordinary stack enters pickup range when the original disappears. */
public final class TimberRecoveryProbe implements SiteLab {
    private static final Agent FIRST = new Agent("Atlas", "Atlas"), NEXT = new Agent("Hermes", "Hermes");
    private static final List<Agent> CREW = List.of(FIRST, NEXT);
    private static final String LOG = "spruce_log";
    private static final BlockPos HOME = new BlockPos(256, SiteStage.FLOOR, 224), CORNER = HOME.offset(-6, -2, -6);
    // Keep the spare beyond both players' view during the first harvest. The loaded return passes it naturally.
    private static final BlockPos START = HOME.offset(21, 0, 244), SPARE = HOME.south(120);
    private final boolean missing = "missing".equals(System.getProperty("olympus.test.labCase"));
    private final boolean reserved = "reserved".equals(System.getProperty("olympus.test.labCase"));
    private final boolean coincident = "coincident".equals(System.getProperty("olympus.test.labCase"));
    private ItemEntity other;
    private int swappedAt, unrelated, initialCredit, creditAt;
    private String setupFailure;
    private LevelData.RespawnData spawn;
    private int radius;
    private final UUID outbound = UUID.randomUUID(), replacement = UUID.randomUUID();
    private Tasks tasks;
    private SchematicBuild site;
    private MaterialTrip trip;
    private Tasks.Completion end;
    private EntityPlayerMPFake dead;
    private BlockPos loss;
    private ItemEntity pile;
    private Recovery report;
    private int tick, staged, launched, loadedAt, died, sent, guided, visible, fresh, firstCut, recovered;
    private boolean witnessedSpare;
    private int inRange, diverted;
    private AABB witnessed;
    private int seenAt, pickedBefore, heldBefore;
    private double closest = Double.POSITIVE_INFINITY;

    @Override public int limit() { return 9000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++tick == 1) {
            for (var a : CREW) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, CREW)) return false;
            for (var a : CREW) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            server.tickRateManager().setTickRate(100);
            stage(server);
            staged = tick;
            return false;
        }
        var first = player(server, FIRST);
        var next = player(server, NEXT);
        check(site.verified() == 0 && site.clicks() == 0, "Unexpected placement credit");
        if (launched == 0) {
            check(tick - staged < 450, "No real stem report at the first stand");
            if (tick - staged < 40 || !SiteStage.here(server, CREW)) return false;
            var seen = lead(START.south(4), server.getTickCount());
            if (seen == null || !LOG.equals(seen.item())) return false;
            check(first.blockPosition().distSqr(SPARE) > Sight.VIEW * Sight.VIEW
                    && next.blockPosition().distSqr(SPARE) > Sight.VIEW * Sight.VIEW
                    && lead(SPARE, server.getTickCount()) == null, "Spare already in view or reported");
            command.accept("mode Atlas civilization");
            launch(FIRST, first, 7, Direction.SOUTH, outbound);
            launched = tick;
            Olympus.LOG.info("TIMBER_LOSS_START seen={} first={} next={}", seen, first.blockPosition(), next.blockPosition());
        } else if (died == 0) {
            check(end == null && tick - launched < 3600, "No loaded crossing " + end + " " + trip.detail() + " " + first.blockPosition());
            if (tick % 400 == 0) progress(first);
            if (!trip.homebound()) {
                check(first.blockPosition().distSqr(SPARE) > Sight.VIEW * Sight.VIEW, "First harvest left its stand");
                return false;
            }
            if (loadedAt == 0) loadedAt = server.getTickCount();
            if (!witnessedSpare && first.blockPosition().distSqr(SPARE) <= Sight.VIEW * Sight.VIEW) {
                // Read the ordinary shared report before checking the sightline. Never aim the scout or seed a lead.
                var spare = lead(SPARE, server.getTickCount());
                if (spare != null && LOG.equals(spare.item()) && spare.seen() >= loadedAt && intact(first)) {
                    check(next.blockPosition().distSqr(SPARE) > Sight.VIEW * Sight.VIEW
                            && cut(first) == 7 && picked(first) == 7 && held(first) == 7, "Invalid witness " + counts(first));
                    witnessedSpare = true;
                    Olympus.LOG.info("TIMBER_LOSS_SPARE age={} feet={} seen={} intact=4 {}", tick - launched,
                            first.blockPosition(), spare, counts(first));
                }
            }
            if (!first.onGround() || first.isInLiquid()) return false;
            var offset = first.blockPosition().subtract(HOME);
            check(offset.getZ() >= 42, "Missed loss corridor at " + offset + " witnessedSpare=" + witnessedSpare);
            if (!witnessedSpare || offset.getZ() > 85 || offset.getX() < 3 || offset.getX() > 16) return false;
            check(cut(first) == 7 && picked(first) == 7 && held(first) == 7 && tasks.assigned(FIRST, trip),
                    "Unpaid load " + counts(first));
            dead = first;
            loss = first.blockPosition().immutable();
            died = tick;
            Olympus.LOG.info("TIMBER_LOSS_PACK age={} feet={} {} detail={}", died - launched, loss, counts(first), trip.detail());
            if (reserved) {
                // Fixture only, as in RecoveryProbe. Change the ordinary respawn, never the drop or its owner.
                var level = first.level();
                spawn = level.getRespawnData();
                radius = level.getGameRules().get(GameRules.RESPAWN_RADIUS);
                level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
                level.setRespawnData(LevelData.RespawnData.of(level.dimension(), HOME.west(48), 0, 0));
            }
            // Same disposable death stimulus as SalvageProbe. Respawn, scatter and witnessing belong to the server.
            check(first.hurtServer(first.level(), first.damageSources().genericKill(), 1000) && first.isDeadOrDying(), "Death rejected");
            pile = Recovery.candidates(first, 2).stream().filter(drop -> Recovery.visible(first, drop)
                    && drop.getItem().is(Items.SPRUCE_LOG) && drop.getItem().getCount() == 7).findFirst().orElseThrow();
        } else if (sent == 0) {
            check(tick - died < 200, "No ordinary respawn");
            if (first == null || first == dead || !first.isAlive()) return false;
            if (reserved) {
                first.level().getGameRules().set(GameRules.RESPAWN_RADIUS, radius, server);
                first.level().setRespawnData(spawn);
            }
            ArrayDeque<Recovery> reports = field(Salvage.class, tasks.claims().salvage, "reports");
            report = reports.stream().filter(r -> r.personal(first) && r.recognizes(pile)).findFirst().orElseThrow();
            check(first.getUUID().equals(dead.getUUID()) && first.getInventory().isEmpty()
                    && end != null && end.id().equals(outbound) && end.status().equals("cancelled"), "Unexpected recovery " + end);
            if (reserved) {
                check(tasks.job(FIRST) == report && report.available(first)
                        && first.blockPosition().distSqr(loss) > 24 * 24 && first.blockPosition().distSqr(loss) <= 128 * 128,
                        "Reserved setup failed to assign the actual owner at " + first.blockPosition());
            } else check(first.blockPosition().distSqr(loss) > 128 * 128 && !report.available(first)
                    && !(tasks.job(FIRST) instanceof Recovery), "Expected distant respawn without personal recovery");
            // Keep Atlas out of the way in all cases. Only the near respawn retains personal priority.
            command.accept("mode Atlas manual");
            if (reserved) check(tasks.job(FIRST) == null && report.available(first)
                    && !report.collecting(server.getTickCount()), "Reserved setup lost personal priority");
            // Negative control removes only this witnessed fixture stack after the report, never the live tree.
            if (missing) {
                pile.discard();
                check(!pile.isAlive(), "Missing setup did not remove the witnessed pile");
            }
            Olympus.LOG.info("TIMBER_LOSS at={} age={} respawn={} report={} missing={} reserved={}",
                    loss, died - launched, first.blockPosition(), report.detail(), missing, reserved);
            // A different initial bearing makes the report, not an identical outward route, necessary.
            launch(NEXT, next, 4, Direction.WEST, replacement);
            sent = tick;
        } else return observe(next, first);
        return false;
    }

    private ForageMap.Patch lead(BlockPos root, int now) {
        int x = root.getX(), z = root.getZ();
        return tasks.claims().vision.forage.lead(LOG, x, z, x, z, 0, now);
    }

    private static boolean intact(EntityPlayerMPFake p) {
        for (int y = 0; y < 4; y++) {
            var at = SPARE.above(y);
            if (!Sight.sees(p, at) || !p.level().getBlockState(at).is(Blocks.SPRUCE_LOG)) return false;
        }
        return true;
    }

    private void launch(Agent who, EntityPlayerMPFake p, int due, Direction bearing, UUID id) {
        check(cut(p) == 0 && picked(p) == 0 && held(p) == 0 && p.onGround(), "Dirty departure " + counts(p));
        end = null;
        trip = MaterialTrip.expedition(tasks.claims(), p, LOG, due, CORNER, CORNER.offset(13, 5, 13),
                15 ^ (1 << bearing.get2DDataValue()));
        check(trip.heading() == bearing && MaterialTrip.timberSite(tasks.claims(), CORNER) == site, "Wrong order");
        Skill job = coincident && who == NEXT ? new CoincidentWalk() : trip;
        tasks.start(who, p, id, job, completion -> end = completion);
    }

    /** SiteLab runs after physics. Stage the disposable swap after the real trip's contact
     * observation and before physics, without advancing the trip twice or invoking pickup. */
    private final class CoincidentWalk implements Skill {
        @Override public String skillName() { return trip.skillName(); }
        @Override public String detail() { return trip.detail(); }
        @Override public boolean canResumeAway() { return trip.canResumeAway(); }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return trip.yieldForRetreat(p); }
        @Override public void stop(EntityPlayerMPFake p) { trip.stop(p); }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var result = trip.tick(p);
            if (other == null && result == Outcome.RUNNING && diverted > 0 && !trip.homebound()) {
                Skill child = field(MaterialTrip.class, trip, "child");
                Enum<?> step = field(MaterialTrip.class, trip, "step");
                if (child != null && step != null && step.name().equals("RECOVER")) {
                    int possible = field(child.getClass(), child, "possible");
                    if (possible == 7) setupFailure = swap(p, field(child.getClass(), child, "drop"));
                }
            }
            return result;
        }
    }

    private String swap(EntityPlayerMPFake p, ItemEntity original) {
        initialCredit = field(Recovery.class, report, "recovered");
        if (!original.getUUID().equals(pile.getUUID()) || !original.isAlive() || !Recovery.visible(p, original)
                || !report.recognizes(original) || original.getItem().getCount() != 7 || !original.onGround()
                || !p.getBoundingBox().inflate(1.35, .75, 1.35).intersects(original.getBoundingBox())
                || initialCredit != 0 || cut(p) != 0 || picked(p) != 0 || held(p) != 0)
            return "Coincident setup lacked clean contact with A";
        for (var drop : Recovery.candidates(p, 3))
            if (drop != original && Recovery.visible(p, drop) && drop.getItem().is(Items.SPRUCE_LOG))
                return "Coincident setup found another spruce stack beside A";
        double gap = p.distanceTo(original);
        original.discard();
        // As in SalvageProbe.loose, create an ordinary item entity. Only B exists during this pickup.
        other = new ItemEntity(p.level(), p.getX(), p.getY() + .2, p.getZ(),
                new ItemStack(Items.SPRUCE_LOG, 7), 0, 0, 0);
        if (original.isAlive() || !p.level().addFreshEntity(other) || other.hasPickUpDelay()
                || other.getUUID().equals(original.getUUID()) || report.recognizes(other)
                || !p.getBoundingBox().intersects(other.getBoundingBox()))
            return "Coincident setup failed to stage a distinct B";
        swappedAt = tick + 1 - sent;
        Olympus.LOG.info("TIMBER_SWAP age={} A={} gap={} contact=7 B={} credited={} {}", swappedAt,
                original.getUUID(), gap, other.getUUID(), initialCredit, counts(p));
        return null;
    }

    private boolean observe(EntityPlayerMPFake p, EntityPlayerMPFake owner) {
        int age = tick - sent;
        check(p.isAlive() && age < 4400, "Replacement stalled " + trip.detail() + " " + counts(p));
        if (reserved) check(owner != null && report.available(owner) && !report.collecting(p.level().getServer().getTickCount())
                && tasks.job(FIRST) == null, "Reserved setup lost the owner's priority at " + age);
        Enum<?> step = field(MaterialTrip.class, trip, "step");
        if (diverted == 0 && step != null && step.name().equals("RECOVER")) {
            diverted = age;
            check(!missing && !reserved && !trip.homebound(), "Unauthorized timber diversion at " + age);
        }
        if (guided == 0) {
            ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
            if (lead != null && LOG.equals(lead.item()) && lead.x() == SPARE.getX() && lead.z() == SPARE.getZ()
                    && p.blockPosition().distSqr(SPARE) > Sight.VIEW * Sight.VIEW) guided = age;
        }
        check(setupFailure == null, setupFailure);
        if (other != null) {
            // The previous sighting of A cannot establish which stack the player touched.
            int delta = (int) field(Recovery.class, report, "recovered") - initialCredit;
            if (unrelated == 0) {
                check(age == swappedAt && !other.isAlive() && picked(p) == 7 && held(p) == 7 && cut(p) == 0,
                        "Coincident setup missed vanilla B pickup before the next decision " + counts(p));
                unrelated = 7;
                Olympus.LOG.info("TIMBER_SWAP_PICKUP age={} B={} reportDelta={} {}", age, other.getUUID(), delta, counts(p));
            }
            if (delta != 0 && creditAt == 0) {
                creditAt = age;
                Olympus.LOG.info("TIMBER_SWAP_CREDIT age={} A={} B={} reportDelta={}", age, pile.getUUID(), other.getUUID(), delta);
            }
        } else if (!missing && recovered == 0 && loss.distSqr(p.blockPosition()) < 30 * 30) observePile(p, age);
        check(picked(p) <= cut(p) + recovered + unrelated, "Unexplained pickup " + counts(p));
        if (fresh == 0 && cut(p) == 0 && p.blockPosition().distSqr(SPARE) <= Sight.VIEW * Sight.VIEW
                && Sight.sees(p, SPARE.above()) && p.level().getBlockState(SPARE.above()).is(Blocks.SPRUCE_LOG)) fresh = age;
        if (cut(p) > 0 && firstCut == 0) {
            firstCut = age;
            check(fresh > 0 && fresh < firstCut, "Fresh cut without sight");
        }
        if (end == null) {
            if (age % 400 == 0) progress(p);
            return false;
        }
        int credited = field(Recovery.class, report, "recovered");
        Olympus.LOG.info("TIMBER_RECOVERY_RESULT age={} missing={} reserved={} guided={} visible={} closest={} inRange={} diverted={} recovered={} credited={} fresh={} firstCut={} {} result={} feet={}",
                age, missing, reserved, guided, visible, visible == 0 ? -1 : closest, inRange, diverted, recovered, credited,
                fresh, firstCut, counts(p), end, p.blockPosition());
        check(missing || inRange > 0, "Setup missed a visible, safe seven-log pile within 16 on the outward walk");
        check(guided > 0 && end.id().equals(replacement) && end.status().equals("succeeded")
                && trip.homebound() && p.onGround() && !p.isInLiquid() && site.atSiteFloor(p.blockPosition())
                && p.level().getBlockState(p.blockPosition().below()).is(Blocks.STONE_BRICKS)
                && picked(p) == held(p) && recovered + unrelated + cut(p) == held(p),
                "No verified physical delivery " + end + " " + counts(p));
        if (coincident) {
            check(diverted > 0 && swappedAt > 0 && unrelated == 7 && recovered == 0 && cut(p) == 0 && held(p) == 7,
                    "Coincident setup did not return the distinct B stack " + counts(p));
            Olympus.LOG.info("TIMBER_SWAP_RETURN age={} A={} B={} reportDelta={} creditAt={} feet={} {}",
                    age, pile.getUUID(), other.getUUID(), credited - initialCredit, creditAt, p.blockPosition(), counts(p));
            check(creditAt == 0 && credited == initialCredit, "Unrelated B pickup credited to A at " + creditAt);
        } else check(credited == recovered, "Recovery report disagrees with physical pickup " + credited + "/" + recovered);
        if (missing || reserved) {
            check(diverted == 0 && recovered == 0 && firstCut > 0 && cut(p) == 4 && held(p) == 4,
                    "Expected four fresh logs in control " + counts(p));
        } else if (!coincident) check(diverted > 0 && recovered == 7 && !pile.isAlive() && cut(p) == 0 && held(p) == 7,
                "Expected the actual seven-log recovery without fresh cuts " + counts(p));
        tasks.claims().releaseYard(site);
        return true;
    }

    /** Check either crossing. Only contact with the last visible resting stack plus both vanilla deltas counts. */
    private void observePile(EntityPlayerMPFake p, int age) {
        if (witnessed != null && age - seenAt <= 20 && p.getBoundingBox().inflate(1.35, .75, 1.35).intersects(witnessed)
                && picked(p) - pickedBefore == 7 && held(p) - heldBefore == 7) {
            recovered = 7;
            Olympus.LOG.info("TIMBER_LOSS_PICKUP age={} homebound={} {}", age, trip.homebound(), counts(p));
            return;
        }
        for (var drop : Recovery.candidates(p, 24)) {
            if (!drop.getUUID().equals(pile.getUUID()) || !Recovery.visible(p, drop) || p.distanceToSqr(drop) > 24 * 24
                    || !drop.onGround() || drop.hasPickUpDelay() || !report.recognizes(drop) || !Salvage.unclaimed(drop)
                    || tasks.claims().salvage.protectedDrop(drop) || !tasks.claims().salvage.safe(p, drop)) continue;
            check(drop.getItem().getCount() == 7, "Original seven-log stack changed before contact");
            if (visible == 0) visible = age;
            if (inRange == 0 && !trip.homebound() && p.distanceToSqr(drop) <= 16 * 16 && p.onGround()) {
                inRange = age;
                Olympus.LOG.info("TIMBER_LOSS_OPPORTUNITY age={} gap={} reserved={} logs=7", age, p.distanceTo(drop), reserved);
            }
            closest = Math.min(closest, p.distanceTo(drop));
            witnessed = drop.getBoundingBox();
            seenAt = age;
            heldBefore = held(p);
            pickedBefore = picked(p);
        }
    }

    private void progress(EntityPlayerMPFake p) {
        Olympus.LOG.info("TIMBER_LOSS_WAIT tick={} feet={} guided={} visible={} fresh={} {} detail={}",
                tick, p.blockPosition(), guided, visible, fresh, counts(p), trip.detail());
    }

    private static int held(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.SPRUCE_LOG); }
    private static int cut(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG); }
    private static int picked(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG); }
    private static String counts(EntityPlayerMPFake p) { return "cut=" + cut(p) + " picked=" + picked(p) + " held=" + held(p); }

    /** Flat test floor with the same unpaid graded destination as TimberDeliveryProbe. No starting logs. */
    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        var level = server.overworld();
        int area = 13 * 13;
        var cells = new short[area * 3];
        Arrays.fill(cells, area, 2 * area, (short) 1);
        Arrays.fill(cells, 2 * area + 14, 2 * area + 21, (short) 2);
        var model = new SchematicFile.Model("schem", 13, 3, 13,
                List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:spruce_log"),
                cells, area + 7, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-timber-recovery.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, CORNER, CREW, tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        for (int x : new int[]{0, 12}) for (int z : new int[]{0, 12}) level.getChunkAt(CORNER.offset(x, 1, z));
        for (int x = 0; x < 13; x++) for (int z = 0; z < 13; z++)
            level.setBlock(CORNER.offset(x, 1, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        tree(level, START.south(4), 4);
        tree(level, START.east(4), 3);
        tree(level, SPARE, 4);
        for (var agent : CREW) {
            var p = player(server, agent);
            SiteStage.put(p, agent == FIRST ? START : HOME);
            SiteStage.kit(p, Map.of("iron_axe", 1, "stone_pickaxe", 1, "bread", 8));
        }
    }

    private static void tree(ServerLevel level, BlockPos root, int height) {
        level.getChunkAt(root);
        for (int y = 0; y < height; y++) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        var crown = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
            level.setBlockAndUpdate(root.offset(dx, height, dz), crown);
    }
}
