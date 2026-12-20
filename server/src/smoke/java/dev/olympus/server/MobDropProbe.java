package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Mob-drop orders on a disposable flat world at night. Test-only setup: the fixture sets the clock, hands out
 * gear, places one hostile at a time (natural spawning is off in the smoke world) and, for the phantom case,
 * raises the player's time-since-rest statistic instead of waiting three real days. Every fight, kill, drop and
 * pickup is vanilla, and the order runs through the same manager path as an owner's chat request.
 */
public final class MobDropProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private enum Stage { BONES, STRING, EYES, PHANTOM, STOP }
    private Stage stage = Stage.BONES;
    private AgentManager manager;
    private Tasks tasks;
    private Agent atlas;
    private Vec3 start;
    private int ticks, spawned, kills, waitAt, phase;
    private int logMark;
    private Mob quarry;
    private Mob bystander;
    private ItemEntity decoy;
    private float frozen;
    private int stoppedAt;
    private boolean begun, decided;
    private int lookAt;
    private final StringBuilder report = new StringBuilder();

    private static void check(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null && p.isAlive(), "Atlas died in " + stage + (p == null ? "" : " at " + p.position()));
        check(!p.isSleeping(), "Slept during a night order");
        var level = p.level();
        ++ticks;
        if (manager == null) {
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                manager = (AgentManager) field.get(null);
                var roster = AgentManager.class.getDeclaredField("roster");
                roster.setAccessible(true);
                atlas = ((Roster) roster.get(manager)).find("Atlas").orElseThrow();
                var work = AgentManager.class.getDeclaredField("tasks");
                work.setAccessible(true);
                tasks = (Tasks) work.get(manager);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("No manager", e);
            }
            server.tickRateManager().setTickRate(60);
            start = Vec3.atBottomCenterOf(p.blockPosition());
            command.accept("stop");
            command.accept("combat Atlas true");
            command.accept("resume");
            check(NightWork.class.isAssignableFrom(GunpowderOrder.class) && NightWork.class.isAssignableFrom(MobDropOrder.class),
                    "Night orders must keep their agent awake");
            return false;
        }
        if (!begun) {
            if (ticks < 15) return false;
            begin(level, p);
            begun = true;
            return false;
        }
        if (ticks < 25) return false;
        if (ticks == 25) {
            check(p.onGround() && !tasks.busy(atlas), "Atlas is not ready for " + stage);
            order(p);
            return false;
        }
        boolean done = switch (stage) {
            case BONES -> hunt(level, p, EntityTypes.SKELETON, Items.BONE, 12, 7000);
            case STRING -> hunt(level, p, EntityTypes.SPIDER, Items.STRING, 10, 6000);
            case EYES -> hunt(level, p, EntityTypes.SPIDER, Items.SPIDER_EYE, 10, 6000);
            case PHANTOM -> phantom(level, p);
            case STOP -> stop(level, p, command);
        };
        if (!done) return false;
        clear(level);
        if (stage == Stage.STOP) {
            command.accept("combat Atlas false");
            LOG.info("DROPS {}", report.toString().trim());
            return true;
        }
        stage = Stage.values()[stage.ordinal() + 1];
        ticks = 15;
        begun = false;
        return false;
    }

    private void begin(ServerLevel level, ServerPlayer p) throws IOException {
        clear(level);
        p.snapTo(start);
        p.connection.resetPosition();
        p.removeAllEffects();
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(5);
        var pack = p.getInventory();
        // The spider-eye order counts what the string hunt already picked up.
        int eyes = stage == Stage.EYES ? pack.countItem(Items.SPIDER_EYE) : 0;
        pack.clearContent();
        pack.setItem(0, new ItemStack(Items.IRON_SWORD));
        pack.setItem(8, new ItemStack(Items.BREAD, 8));
        if (eyes > 0) pack.setItem(6, new ItemStack(Items.SPIDER_EYE, eyes));
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        if (stage == Stage.BONES) pack.setItem(5, new ItemStack(Items.BONE));
        if (stage == Stage.PHANTOM) {
            pack.setItem(1, new ItemStack(Items.BOW));
            pack.setItem(2, new ItemStack(Items.ARROW, 48));
            // Test-only: a fresh sleeper, so the first night must report that phantoms cannot come yet.
            p.getStats().setValue(p, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), 0);
        }
        clock(level, 14_000);
        spawned = kills = waitAt = phase = stoppedAt = 0;
        decided = false;
        quarry = null;
        logMark = Files.readString(Path.of("logs/latest.log")).length();
        if (stage == Stage.BONES) {
            // Someone else's bones, lying on the hunting ground before any kill. They must stay where they are.
            decoy = new ItemEntity(level, start.x - 5, start.y + .1, start.z + 3, new ItemStack(Items.BONE, 3), 0, 0, 0);
            decoy.setTarget(UUID.randomUUID());
            check(level.addFreshEntity(decoy), "Decoy rejected");
            // A calm neutral wolf near the arena must never be attacked.
            bystander = EntityTypes.WOLF.create(level, EntitySpawnReason.EVENT);
            check(bystander != null, "No wolf");
            bystander.setNoAi(true);
            bystander.snapTo(start.add(-9, 0, -9), 0, 0);
            check(level.addFreshEntity(bystander), "Wolf rejected");
        }
    }

    private void order(ServerPlayer p) {
        String text = switch (stage) {
            case BONES -> "@Atlas get 4 bones";
            case STRING -> "@Atlas get 3 string";
            case EYES -> "@Atlas hunt for " + (p.getInventory().countItem(Items.SPIDER_EYE) + 1) + " spider eyes tonight";
            case PHANTOM -> "@Atlas bring 1 phantom membrane";
            case STOP -> "@Atlas get 2 rotten flesh";
        };
        var chat = PlayerChat.parse(text);
        check(chat != null && "Atlas".equals(chat.alias()), "Not addressed: " + text);
        var want = MobDrops.parse(chat.body());
        check(want != null, "Not a drop order: " + text);
        String reply = manager.drops(atlas, want);
        check(reply.startsWith("Atlas accepted · " + want.title()), "Unexpected reply " + reply);
        check(tasks.skill(atlas).equals("drops"), "Wrong task " + tasks.skill(atlas));
        // Every drop order keeps its agent up at night. Only a membrane order also keeps it up by day.
        check(skill() instanceof NightWork work && work.sleepless() == want.source().insomnia(), "Wrong night-work marking");
        LOG.info("DROPS_ORDER stage={} text=\"{}\" reply=\"{}\"", stage, text, reply);
    }

    /** One hostile at a time, placed in sight a short walk away, until the order ends. */
    private boolean hunt(ServerLevel level, ServerPlayer p, EntityType<? extends Mob> type, Item item, int limit, int budget)
            throws IOException {
        check(ticks < budget, stage + " unresolved after " + spawned + " " + type + ": " + tasks.state(atlas));
        if (stage == Stage.BONES) {
            check(decoy.isAlive() && decoy.getItem().getCount() == 3, "Took someone else's bones");
            check(bystander.getHealth() == bystander.getMaxHealth() || bystander.getLastHurtByMob() != p, "Attacked a calm wolf");
        }
        if (quarry != null && !quarry.isAlive()) {
            // A kill after the order has decided is ordinary defense on the walk home, not part of the order.
            if (!decided) decided = log().contains("event=drops_done agent=AI.Atlas");
            if (quarry.getLastHurtByMob() == p && !decided) kills++;
            quarry = null;
            waitAt = ticks;
        }
        if (tasks.busy(atlas)) {
            if (quarry == null && ticks - waitAt >= 40 && ticks > 40 && !decided
                    && !(decided = log().contains("event=drops_done agent=AI.Atlas"))) {
                check(spawned < limit, stage + " needed more than " + limit + " fixtures: " + tasks.state(atlas));
                quarry = place(level, p, type);
                spawned++;
            }
            return false;
        }
        // The order has ended. It must have succeeded and reported the real count.
        var events = log();
        var end = last(events, "event=task_end agent=Atlas id=\\S+ status=(\\w+) detail=(.*)");
        check(end != null && end[0].equals("succeeded"), stage + " did not succeed: " + (end == null ? "no end" : end[1]));
        int held = p.getInventory().countItem(item);
        int goal = Integer.parseInt(end[1].replaceFirst("^\\d+/(\\d+) .*", "$1"));
        check(end[1].startsWith(held + "/" + goal + " ") && held >= goal, "Reported " + end[1] + " but holds " + held);
        check(held == goal || end[1].contains("overshot"), "Silent overshoot: " + end[1]);
        var done = last(events, "event=drops_done agent=AI.Atlas item=\\S+ outcome=(\\w+) .* kills=(\\d+) ");
        int credited = done == null ? -1 : Integer.parseInt(done[1]);
        check(kills > 0 && credited == kills, "Kills " + kills + " but credited " + credited);
        check(p.distanceToSqr(start) <= 4 * 4 || end[1].contains("home"), "Did not come home: " + p.position());
        if (stage == Stage.BONES) {
            check(!events.contains("event=drops_collect agent=AI.Atlas item=bone id=" + decoy.getId() + " "),
                    "Targeted someone else's bones");
            check(bystander.getLastHurtByMob() != p, "Attacked the wolf");
            check(events.contains("event=drops_start agent=AI.Atlas item=bone goal=4 held=1 "), "Did not count the bone already held");
        }
        report.append(' ').append(stage.name().toLowerCase()).append("=").append(held).append('/').append(goal)
                .append(" kills=").append(kills).append(" fixtures=").append(spawned).append(" ticks=").append(ticks - 25)
                .append(" collects=").append(count(events, "event=drops_collect agent=AI.Atlas"))
                .append(" unseenKills=").append(count(events, "unseen="))
                .append(" hunts=").append(count(events, "reason=hunt distance"))
                .append(" leash=").append(count(events, "reason=leash"));
        return true;
    }

    private boolean phantom(ServerLevel level, ServerPlayer p) throws IOException {
        check(ticks < 9000, "Phantom order unresolved: " + tasks.state(atlas));
        var stat = Stats.CUSTOM.get(Stats.TIME_SINCE_REST);
        switch (phase) {
            case 0 -> {
                if (ticks < 125) return false;
                // Night one with a fresh sleeper: awake, under open sky, honest about the wait.
                check(tasks.skill(atlas).equals("drops") && night(level), "Order not running: " + tasks.state(atlas));
                check(skill() instanceof NightWork, "Running order is not night work");
                check(tasks.state(atlas).contains("phantoms only come after 3 days"), tasks.state(atlas));
                check(level.canSeeSky(p.blockPosition()), "Not under open sky");
                check(log().contains("event=drops_insomnia agent=AI.Atlas ready=false"), "No insomnia report");
                clock(level, 23_500);
                phase = 1;
                waitAt = ticks;
            }
            case 1 -> {
                if (ticks - waitAt < 40) return false;
                check(tasks.busy(atlas), "Gave up at dawn: " + tasks.report(atlas));
                check(tasks.state(atlas).contains("staying awake for phantoms") && tasks.state(atlas).contains("1 night waited"),
                        tasks.state(atlas));
                clock(level, 24_000 + 14_000);
                // Test-only: three days without sleep, instead of three real days of waiting.
                p.getStats().setValue(p, stat, 80_000);
                phase = 2;
                waitAt = ticks;
            }
            case 2 -> {
                if (ticks - waitAt < 40) return false;
                check(tasks.busy(atlas) && log().contains("event=drops_insomnia agent=AI.Atlas ready=true"), tasks.state(atlas));
                check(tasks.state(atlas).contains("watching for phantoms"), tasks.state(atlas));
                phase = 3;
                waitAt = ticks - 40;
            }
            default -> {
                if (lookAt > 0 && ticks == lookAt) {
                    // Observation only: what the last kill left on the ground.
                    for (var drop : level.getEntities(EntityTypes.ITEM, new AABB(start, start).inflate(48), e -> e.getItem().is(Items.PHANTOM_MEMBRANE)))
                        LOG.info("DROPS_SEEN membrane id={} at={} age={} held={}", drop.getId(), drop.blockPosition().toShortString(),
                                drop.getAge(), p.getInventory().countItem(Items.PHANTOM_MEMBRANE));
                }
                // Stands in for vanilla's insomnia spawner, which the smoke world turns off with natural spawning.
                if (quarry != null && !quarry.isAlive()) {
                    lookAt = ticks + 30;
                    if (!decided) decided = log().contains("event=drops_done agent=AI.Atlas");
                    if (quarry.getLastHurtByMob() == p && !decided) kills++;
                    quarry = null;
                    waitAt = ticks;
                } else if (quarry != null && ticks - waitAt > 1500) {
                    quarry.discard();
                    quarry = null;
                    waitAt = ticks;
                }
                if (tasks.busy(atlas)) {
                    check(p.getStats().getValue(stat) > 72_000, "Rest timer reset during the order");
                    if (quarry == null && ticks - waitAt >= 40 && !decided
                            && !(decided = log().contains("event=drops_done agent=AI.Atlas"))) {
                        check(spawned < 8, "Needed more than 8 phantoms: " + tasks.state(atlas));
                        quarry = EntityTypes.PHANTOM.spawn(level, BlockPos.containing(p.position().add(6, 12, 2)), EntitySpawnReason.EVENT);
                        check(quarry != null, "Phantom rejected");
                        spawned++;
                        waitAt = ticks;
                    }
                    return false;
                }
                var events = log();
                var end = last(events, "event=task_end agent=Atlas id=\\S+ status=(\\w+) detail=(.*)");
                check(end != null && end[0].equals("succeeded") && end[1].startsWith(p.getInventory().countItem(Items.PHANTOM_MEMBRANE) + "/1 "),
                        "Phantom order did not succeed: " + (end == null ? "no end" : end[1]));
                check(kills > 0 && events.contains("event=drops_kill agent=AI.Atlas target=phantom"), "No credited phantom kill");
                report.append(" phantom=").append(p.getInventory().countItem(Items.PHANTOM_MEMBRANE)).append("/1 phantoms=").append(spawned)
                        .append(" kills=").append(kills).append(" nightsWaited=").append(end[1].replaceFirst(".* (\\d+) nights? waited.*", "$1"))
                        .append(" firstNight=refused-honestly dawn=stayed-awake ticks=").append(ticks - 25);
                return true;
            }
        }
        return false;
    }

    /** The owner's stop ends the hunt and the fight at once and leaves the agent idle. */
    private boolean stop(ServerLevel level, ServerPlayer p, Consumer<String> command) throws IOException {
        check(ticks < 2000, "Stop stage unresolved: " + tasks.state(atlas));
        if (quarry == null) {
            // Calm and still, past the range a busy worker would take on by itself.
            quarry = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
            check(quarry != null, "No zombie");
            quarry.setNoAi(true);
            quarry.snapTo(p.position().add(11, 0, 0), 90, 0);
            check(level.addFreshEntity(quarry) && p.hasLineOfSight(quarry), "Zombie rejected");
            return false;
        }
        if (stoppedAt == 0) {
            if (quarry.getHealth() == quarry.getMaxHealth()) return false;
            command.accept("stop Atlas");
            frozen = quarry.getHealth();
            stoppedAt = ticks;
            return false;
        }
        int since = ticks - stoppedAt;
        check(quarry.getHealth() == frozen, "Kept fighting after stop");
        if (since == 3) {
            check(!p.isUsingItem() && !p.isSprinting() && !tasks.busy(atlas), "Order or inputs survived stop");
            check(!HuntIntent.wants(p, quarry), "Hunting intent survived stop");
        }
        if (since < 100) return false;
        var events = log();
        var engage = Pattern.compile("event=combat_engage agent=Atlas target=zombie id=" + quarry.getId() + " reason=(\\w+) distance=([0-9.]+)")
                .matcher(events);
        check(engage.find() && engage.group(1).equals("hunt") && Double.parseDouble(engage.group(2)) > 6,
                "Expected a hunt beyond the busy defense radius");
        check(events.contains("event=combat_end agent=Atlas target=zombie reason=interrupted"), "Stop did not end the fight");
        var end = last(events, "event=task_end agent=Atlas id=\\S+ status=(\\w+) detail=(.*)");
        check(end != null && end[0].equals("cancelled"), "Order was not cancelled");
        command.accept("resume Atlas");
        report.append(" stop=halted engageDistance=").append(engage.group(2)).append(" frozenTicks=100");
        return true;
    }

    private Mob place(ServerLevel level, ServerPlayer p, EntityType<? extends Mob> type) {
        // In sight, about 13 blocks off, always toward the order's home so the hunt stays near it.
        var away = new Vec3(start.x - p.getX(), 0, start.z - p.getZ());
        double angle = spawned * 1.1;
        var dir = away.lengthSqr() > 25 ? away.normalize() : new Vec3(Math.cos(angle), 0, Math.sin(angle));
        var at = BlockPos.containing(p.getX() + dir.x * 13, start.y, p.getZ() + dir.z * 13);
        for (int attempt = 0; attempt < 4; attempt++) {
            Mob mob = type.spawn(level, at, EntitySpawnReason.EVENT);
            check(mob != null, "Fixture rejected " + type);
            if (!mob.isPassenger() && !mob.isVehicle() && p.hasLineOfSight(mob)) {
                if (type != EntityTypes.PHANTOM) mob.setTarget(p);
                return mob;
            }
            // A rare jockey is not part of this test.
            for (var rider : mob.getPassengers()) rider.discard();
            if (mob.getVehicle() != null) mob.getVehicle().discard();
            mob.discard();
        }
        throw new AssertionError("No clean fixture for " + type);
    }

    private Skill skill() {
        try {
            var field = Tasks.class.getDeclaredField("jobs");
            field.setAccessible(true);
            var job = ((Map<?, ?>) field.get(tasks)).get(atlas);
            var accessor = job.getClass().getDeclaredMethod("skill");
            accessor.setAccessible(true);
            return (Skill) accessor.invoke(job);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("No running job", e);
        }
    }

    private static boolean night(ServerLevel level) { return MobDrops.night(level.getOverworldClockTime()); }

    /** Test-only clock setup. */
    private static void clock(ServerLevel level, long total) {
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), total);
    }

    private String log() throws IOException {
        var all = Files.readString(Path.of("logs/latest.log"));
        return logMark <= all.length() ? all.substring(logMark) : all;
    }

    private static String[] last(String events, String pattern) {
        var m = Pattern.compile(pattern).matcher(events);
        String[] found = null;
        while (m.find()) found = new String[]{m.group(1), m.group(2).strip()};
        return found;
    }

    private static int count(String events, String needle) {
        int n = 0;
        for (int at = events.indexOf(needle); at >= 0; at = events.indexOf(needle, at + 1)) n++;
        return n;
    }

    private void clear(ServerLevel level) {
        if (start == null) return;
        for (Entity entity : level.getEntities((Entity) null, new AABB(start, start).inflate(64),
                e -> !(e instanceof Player))) entity.discard();
        quarry = null;
    }
}
