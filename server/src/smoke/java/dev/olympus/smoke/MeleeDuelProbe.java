package dev.olympus.smoke;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Phase 272. Many independent close fights against live mobs with their normal AI, several arenas at a
 * time, always at midnight on a flat disposable world. Placement and entity randomness come from the case,
 * the round and one seed, so two builds meet the same fights. The fixture supplies gear, blocks and mobs,
 * and takes a fallen worker off the field instead of letting it respawn. Every input, hit, block and
 * blast is the server's own. It measures; it never fails on a lost fight.
 *
 * <p>A fight ends as a win (every mob dead), a death (nobody left), an escape (no mob after anyone for five
 * seconds), fled (still hunted 48 blocks from the start), blasted (the last creeper blew itself up) or open
 * (out of time).
 *
 * <p>Ground is open and flat, a passage one block wide with a dead end behind the worker, a platform with a nine-block
 * drop on every side, or low hills with a few trunks.
 *
 * <p>Food is held at 17 with no saturation: enough to sprint and to meet a creeper, too little to heal, so a
 * fight is decided by play and not by regeneration.
 */
final class MeleeDuelProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> ROSTER = List.of("Atlas", "Athena", "Apollo", "Hephaestus", "Hades",
            "Demeter", "Artemis", "Ares", "Hermes", "Poseidon", "Iris", "Daedalus", "Persephone", "Orion", "Hestia");
    private static final int GROUND = -60;
    private static final int SPACING = 128;
    private static final int REACH = 26;
    private static final int TOP = 15;
    /** A worker this far from its start still hunted has fled, and must not run into the next arena. */
    private static final int FLED = 48;
    /** Ticks for gear, charge and landing before the mobs appear. */
    private static final int READY = 30;

    private static final List<String> SOLO = List.of("zombie", "zombies2", "zombies3", "zombies5", "baby", "armored",
            "spider", "spiders2", "vindicator");
    private static final List<String> FUSES = List.of("creeper", "creeperCorner", "creeperBehind", "creeperZombie");
    private static final List<String> EXTRA = List.of("husks2", "cavespider", "silverfish3", "slime", "enderman", "brute", "creepers2");
    private static final List<String> MIXED = List.of("zombieArcher", "zombies2Archer", "zombies2Archers2", "creeperArcher");
    private static final List<String> TEAMS = List.of("team2x6", "team3x6", "team4x6", "team2x12", "team3x12", "team4x12");

    private final long seed = Long.getLong("olympus.test.duelSeed", 1L);
    private final int rounds = Integer.getInteger("olympus.test.duelRounds", 3);
    private final int rate = Integer.getInteger("olympus.test.duelRate", 100);
    private final boolean trace = Boolean.getBoolean("olympus.test.duelTrace");
    private final Map<Integer, ArrayDeque<Fight>> waiting = new java.util.TreeMap<>();
    private final Map<String, Tally> tallies = new LinkedHashMap<>();
    private final Map<Entity, Fighter> fighters = new HashMap<>();
    private final List<Lane> lanes = new ArrayList<>();
    private int ticks;
    private int hands;
    private long started;
    private int fights;

    private record Case(String foes, String kit, int health, String ground, int hands) {
        /** Rows of the summary pool the two health levels and the three grounds. */
        String row() { return foes + "/" + kit; }
    }

    private record Fight(Case kind, int round) {}

    private static final class Fighter {
        final String name;
        ServerPlayer player;
        float health;
        /** Lost its fight, or ran out of the arena. {@code out} once it has also been taken off the field. */
        boolean dead, fled, out;
        double lost, blast, friendly;
        int swings, landed, full, crits, sprints, sweeps;
        /** What the server saw of the swing it is resolving. */
        boolean charged, critical, sprinting;
        Entity aimed;
        String killer = "";
        int blastTick = -1;

        Fighter(String name) { this.name = name; }

        void clear() {
            dead = fled = out = false;
            lost = blast = friendly = 0;
            swings = landed = full = crits = sprints = sweeps = 0;
            aimed = null;
            killer = "";
            blastTick = -1;
        }
    }

    private static final class Lane {
        final int number;
        final BlockPos plot;
        final List<Fighter> crew = new ArrayList<>();
        final List<Mob> foes = new ArrayList<>();
        final Set<Mob> spent = new HashSet<>();
        Fight fight;
        Vec3 start;
        /** Blocks above the flat ground, by column, on rough ground. Null elsewhere. */
        int[][] relief;
        int age, quiet;
        double farthest;

        Lane(int number) {
            this.number = number;
            plot = new BlockPos(160 + number * SPACING, GROUND, 0);
        }
    }

    private static final class Tally {
        int fights, wins, deaths, escapes, fled, blasted, open, foes, killed, swings, landed, full, crits, sprints, sweeps, blasts, hands, down, gone;
        double lost, blast, friendly;
        long ticks;
    }

    /** A ceiling for the whole run in ticks. The Gradle task has its own in minutes. */
    static int limit() { return 2_000_000; }

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        if (++ticks == 1) {
            begin(server, level, command);
            return false;
        }
        // Stopping a worker cancels its login, so everyone joins before the first arena opens.
        if (lanes.isEmpty()) {
            if (!joined(server)) return false;
            group(command);
        }
        if (!join(server)) return false;
        for (var lane : lanes) if (lane.fight != null) watch(server, level, lane, command);
        boolean busy = false;
        for (var lane : lanes) busy |= lane.fight != null;
        for (var lane : lanes) {
            if (lane.fight != null || lane.crew.size() != hands) continue;
            var queue = waiting.get(hands);
            if (queue != null && !queue.isEmpty()) {
                lane.fight = queue.removeFirst();
                prepare(level, lane, command);
                busy = true;
            }
        }
        if (ticks % 2000 == 0) LOG.info("DUEL_PROGRESS ticks={} fights={} waiting={} tps={}", ticks, fights,
                waiting.values().stream().mapToInt(ArrayDeque::size).sum(),
                Math.round(ticks / Math.max(1e-3, (System.nanoTime() - started) / 1e9)));
        if (busy) return false;
        waiting.remove(hands);
        if (!waiting.isEmpty()) {
            group(command);
            return false;
        }
        report();
        return true;
    }

    // ---- Setting up ----

    private void begin(MinecraftServer server, ServerLevel level, Consumer<String> command) throws IOException {
        started = System.nanoTime();
        server.tickRateManager().setTickRate(rate);
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), 18000L);
        listen();
        for (int i = 1; i < ROSTER.size(); i++) command.accept("spawn " + ROSTER.get(i));
        var kits = wanted("duelKits", List.of("hand", "wood", "axe", "iron"));
        var healths = wanted("duelHealth", List.of("20", "10"));
        var grounds = wanted("duelGround", List.of("open", "tunnel", "drop"));
        for (var foes : scenarios()) {
            boolean team = foes.startsWith("team");
            for (var ground : grounds) {
                // A wall is the corner. A team needs room for its crowd.
                if (!ground.equals("open") && (foes.equals("creeperCorner") || team)) continue;
                for (var kit : kits) {
                    // By default a crew has swords. Any kit can still be named.
                    if (team && System.getProperty("olympus.test.duelKits", "").isEmpty()
                            && !kit.equals("iron") && !kit.equals("wood")) continue;
                    for (var health : healths) {
                        if (team && health.equals("10") && healths.size() > 1) continue;
                        var kind = new Case(foes, kit, Integer.parseInt(health), ground,
                                team ? foes.charAt(4) - '0' : 1);
                        for (int round = 0; round < rounds; round++)
                            waiting.computeIfAbsent(kind.hands(), key -> new ArrayDeque<>()).add(new Fight(kind, round));
                    }
                }
            }
        }
        Files.writeString(Path.of("duels.csv"), "foes,kit,health,ground,round,result,ticks,lost,blastLost,blasts,foesStart,killed,"
                + "swings,landed,full,crits,sprints,sweeps,friendly,down,gone,farthest,killer\n");
        LOG.info("DUEL_START fights={} seed={} rounds={} file={}", waiting.values().stream().mapToInt(ArrayDeque::size).sum(),
                seed, rounds, Path.of("duels.csv").toAbsolutePath());
        check(!waiting.isEmpty(), "No duels chosen");
    }

    private static List<String> wanted(String key, List<String> all) {
        var text = System.getProperty("olympus.test." + key, "");
        return text.isEmpty() || text.equals("all") ? all : List.of(text.split(","));
    }

    private static List<String> scenarios() {
        var chosen = new ArrayList<String>();
        for (var name : System.getProperty("olympus.test.duelFoes", "solo,creepers").split(",")) switch (name) {
            case "solo" -> chosen.addAll(SOLO);
            case "creepers" -> chosen.addAll(FUSES);
            case "extra" -> chosen.addAll(EXTRA);
            case "teams" -> chosen.addAll(TEAMS);
            case "mixed" -> chosen.addAll(MIXED);
            default -> {
                check(SOLO.contains(name) || FUSES.contains(name) || EXTRA.contains(name) || TEAMS.contains(name)
                                || MIXED.contains(name),
                        "Unknown duel " + name);
                chosen.add(name);
            }
        }
        return chosen;
    }

    /** Deal the crew out for the next team size. Everyone else waits far from every arena. */
    private void group(Consumer<String> command) {
        hands = waiting.keySet().iterator().next();
        for (var name : ROSTER) command.accept("stop " + name);
        lanes.clear();
        fighters.clear();
        int count = Math.min(ROSTER.size() / hands, waiting.get(hands).size());
        for (int i = 0; i < count; i++) {
            var lane = new Lane(i);
            for (int j = 0; j < hands; j++) lane.crew.add(new Fighter(ROSTER.get(i * hands + j)));
            lanes.add(lane);
        }
    }

    private boolean joined(MinecraftServer server) {
        for (var name : ROSTER) if (server.getPlayerList().getPlayerByName("AI." + name) == null) {
            check(ticks < 40_000, name + " did not join");
            return false;
        }
        return true;
    }

    /** True once every fighter of this group stands on its plot. */
    private boolean join(MinecraftServer server) {
        boolean ready = true;
        for (var lane : lanes) for (var fighter : lane.crew) {
            var p = server.getPlayerList().getPlayerByName("AI." + fighter.name);
            check(p != null, fighter.name + " left");
            if (fighter.player == p) continue;
            fighter.player = p;
            fighter.health = p.getHealth();
            fighters.put(p, fighter);
            place(p, Vec3.atBottomCenterOf(lane.plot));
            ready = false;
        }
        return ready;
    }

    private void prepare(ServerLevel level, Lane lane, Consumer<String> command) {
        var kind = lane.fight.kind();
        lane.age = lane.quiet = 0;
        lane.farthest = 0;
        lane.foes.clear();
        lane.spent.clear();
        for (var fighter : lane.crew) command.accept("stop " + fighter.name);
        sweep(level, lane);
        lane.relief = kind.ground().equals("rough") ? relief(random(lane.fight, 2)) : null;
        var feet = lane.plot.above(kind.ground().equals("drop") ? 9 : lane.relief == null ? 0 : lane.relief[REACH][REACH]);
        build(level, lane, kind, feet);
        lane.start = Vec3.atBottomCenterOf(feet);
        var random = random(lane.fight, 0);
        for (int i = 0; i < lane.crew.size(); i++) {
            var fighter = lane.crew.get(i);
            var p = fighter.player;
            fighter.clear();
            double angle = 2 * Math.PI * i / lane.crew.size();
            place(p, lane.crew.size() == 1 ? lane.start : lane.start.add(3 * Math.sin(angle), 0, 3 * Math.cos(angle)));
            p.getRandom().setSeed(random.nextLong());
            p.removeAllEffects();
            p.clearFire();
            p.setDeltaMovement(Vec3.ZERO);
            p.fallDistance = 0;
            p.setHealth(kind.health());
            fighter.health = kind.health();
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            equip(p, kind.kit());
        }
    }

    private static void place(ServerPlayer p, Vec3 at) {
        p.snapTo(at.x, at.y, at.z, 0, 0);
        p.connection.resetPosition();
    }

    private static void equip(ServerPlayer p, String kit) {
        p.getInventory().clearContent();
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND))
            p.setItemSlot(slot, ItemStack.EMPTY);
        p.getInventory().setSelectedSlot(0);
        switch (kit) {
            case "hand" -> { }
            case "wood" -> p.getInventory().setItem(0, new ItemStack(Items.WOODEN_SWORD));
            case "woodaxe" -> p.getInventory().setItem(0, new ItemStack(Items.WOODEN_AXE));
            case "axe" -> p.getInventory().setItem(0, new ItemStack(Items.STONE_AXE));
            case "stone" -> p.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
            case "iron" -> {
                p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            }
            default -> check(false, "Unknown kit " + kit);
        }
    }

    /** Low hills in one-block steps, as in a natural field. The worker starts on a level patch. */
    private static int[][] relief(Random random) {
        int cell = 5, size = 2 * REACH / cell + 2;
        var corner = new double[size][size];
        for (var row : corner) for (int i = 0; i < size; i++) row[i] = random.nextDouble();
        var height = new int[2 * REACH + 1][2 * REACH + 1];
        for (int x = 0; x <= 2 * REACH; x++) for (int z = 0; z <= 2 * REACH; z++) {
            double fx = x % cell / (double) cell, fz = z % cell / (double) cell;
            int cx = x / cell, cz = z / cell;
            double value = (corner[cx][cz] * (1 - fx) + corner[cx + 1][cz] * fx) * (1 - fz)
                    + (corner[cx][cz + 1] * (1 - fx) + corner[cx + 1][cz + 1] * fx) * fz;
            int edge = REACH - Math.max(Math.abs(x - REACH), Math.abs(z - REACH));
            height[x][z] = Math.min(edge, (int) (value * 6));
        }
        int level = height[REACH][REACH];
        for (int x = -2; x <= 2; x++) for (int z = -6; z <= 2; z++) height[REACH + x][REACH + z] = level;
        return height;
    }

    private static void sweep(ServerLevel level, Lane lane) {
        var box = new AABB(Vec3.atBottomCenterOf(lane.plot), Vec3.atBottomCenterOf(lane.plot)).inflate(60);
        for (Entity entity : level.getEntities((Entity) null, box, e -> !(e instanceof Player))) entity.discard();
    }

    /** Restore the flat ground, whatever the last fight blew up or built, and lay out this one. */
    private static void build(ServerLevel level, Lane lane, Case kind, BlockPos feet) {
        var wanted = new HashMap<BlockPos, BlockState>();
        var stone = Blocks.STONE.defaultBlockState();
        switch (kind.ground()) {
            // One wide and two high, open at both ends. The mobs come from the south.
            case "tunnel" -> {
                for (int z = -14; z <= 16; z++) for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++)
                    if (x != 0 || y == 2) wanted.put(feet.offset(x, y, z), stone);
            }
            // The worker stands two blocks from the edge of a nine-block fall. The mobs come along the rim.
            case "drop" -> {
                for (int z = -REACH; z <= REACH; z++) for (int x = -REACH; x <= 1; x++) wanted.put(feet.offset(x, -1, z), stone);
            }
            // Hills with a trunk on about one column in thirty.
            case "rough" -> {
                var trunks = new Random(java.util.Arrays.deepHashCode(lane.relief));
                for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++) {
                    int high = lane.relief[x + REACH][z + REACH];
                    boolean trunk = trunks.nextInt(30) == 0 && Math.max(Math.abs(x), Math.abs(z)) > 3;
                    for (int y = 0; y < high; y++) wanted.put(lane.plot.offset(x, y, z), y == high - 1
                            ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState());
                    if (trunk) for (int y = high; y < high + 4; y++)
                        wanted.put(lane.plot.offset(x, y, z), Blocks.SPRUCE_LOG.defaultBlockState());
                }
            }
            default -> { }
        }
        if (kind.foes().equals("creeperCorner"))
            for (int x = -1; x <= 8; x++) for (int y = 0; y <= 2; y++) wanted.put(feet.offset(x, y, 3), stone);
        if (kind.foes().equals("creeperBehind")) for (int column = 0; column < 2; column++) {
            var base = feet.north(3 + 2 * column);
            for (int y = 0; y < (kind.ground().equals("tunnel") ? 2 : 3); y++)
                wanted.put(base.above(y), Blocks.OAK_LOG.defaultBlockState());
            wanted.put(base.above(kind.ground().equals("tunnel") ? 2 : 3),
                    Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
        }
        var at = new BlockPos.MutableBlockPos();
        for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++) for (int y = -3; y <= TOP; y++) {
            at.set(lane.plot.getX() + x, lane.plot.getY() + y, lane.plot.getZ() + z);
            var target = wanted.get(at);
            if (target == null) target = y >= 0 ? Blocks.AIR.defaultBlockState() : y == -1 ? Blocks.GRASS_BLOCK.defaultBlockState()
                    : Blocks.DIRT.defaultBlockState();
            if (level.getBlockState(at) != target)
                level.setBlock(at.immutable(), target, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    private Random random(Fight fight, int salt) {
        return new Random(seed * 1_000_003L + fight.kind().hashCode() * 31L + fight.round() * 7919L + salt);
    }

    // ---- The fight ----

    private void watch(MinecraftServer server, ServerLevel level, Lane lane, Consumer<String> command) throws IOException {
        var kind = lane.fight.kind();
        lane.age++;
        if (lane.age < READY) {
            if (lane.age == 5) for (var fighter : lane.crew) {
                command.accept("combat " + fighter.name + " true");
                command.accept("resume " + fighter.name);
                if (kind.foes().equals("creeperBehind")) command.accept("gather " + fighter.name + " 4");
            }
            return;
        }
        if (lane.age == READY) {
            LOG.info("DUEL start agent={} {} {} hp={} {} round={}", lane.crew.getFirst().name, kind.foes(), kind.kit(),
                    kind.health(), kind.ground(), lane.fight.round());
            summon(level, lane);
            return;
        }
        int now = lane.age - READY;
        boolean standing = false, fled = false;
        for (var fighter : lane.crew) {
            fled |= fighter.fled;
            if (fighter.dead || fighter.fled) {
                if (!fighter.out) leave(lane, fighter, command);
                continue;
            }
            var p = fighter.player;
            double drop = fighter.health - p.getHealth();
            if (drop > 0) {
                fighter.lost += drop;
                if (fighter.blastTick >= ticks - 1) fighter.blast += drop;
            }
            fighter.health = p.getHealth();
            double far = p.position().subtract(lane.start).horizontalDistance();
            lane.farthest = Math.max(lane.farthest, far);
            // The rest of a team fights on without it.
            if (far > FLED) {
                fighter.fled = fled = true;
                continue;
            }
            standing = true;
            // Regeneration, starvation and exhaustion are not part of this measurement.
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
        }
        if (kind.foes().equals("slime") && now % 5 == 0)
            for (var part : level.getEntitiesOfClass(Slime.class, new AABB(lane.start, lane.start).inflate(50)))
                if (!lane.foes.contains(part)) lane.foes.add(part);
        int alive = 0, hunting = 0;
        for (var foe : lane.foes) {
            // A blast marks the creeper dead and discards it with its health left. A killed one has none.
            if (foe instanceof Creeper && foe.isRemoved() && foe.getHealth() > 0) lane.spent.add(foe);
            if (!foe.isAlive()) continue;
            alive++;
            if (foe.getTarget() instanceof Player || foe instanceof Slime) hunting++;
        }
        if (trace && now % 2 == 0) trace(lane, now);
        lane.quiet = hunting == 0 ? lane.quiet + 1 : 0;
        int limit = lane.crew.size() > 1 ? 2400 : 1200;
        String result = !standing ? fled ? "fled" : "death" : alive == 0 ? lane.spent.size() > 0 ? "blasted" : "win"
                : lane.quiet >= 100 ? "escape" : now >= limit ? "open" : null;
        if (result == null) return;
        finish(lane, result, now, alive);
        for (var fighter : lane.crew) command.accept("stop " + fighter.name);
        sweep(level, lane);
        lane.foes.clear();
        lane.fight = null;
    }

    private void trace(Lane lane, int now) {
        var line = new StringBuilder();
        for (var fighter : lane.crew) line.append(String.format(Locale.ROOT, " %s(%.2f,%.2f,%.2f hp=%.1f yaw=%.0f%s%s)", fighter.name,
                fighter.player.getX() - lane.start.x, fighter.player.getY() - lane.start.y, fighter.player.getZ() - lane.start.z,
                fighter.player.getHealth(), fighter.player.getYRot(), fighter.player.isBlocking() ? " block" : "",
                fighter.player.isSprinting() ? " sprint" : ""));
        for (var foe : lane.foes) if (foe.isAlive()) line.append(String.format(Locale.ROOT, " %s(%.2f,%.2f,%.2f hp=%.1f d=%.2f%s)", label(foe),
                foe.getX() - lane.start.x, foe.getY() - lane.start.y, foe.getZ() - lane.start.z, foe.getHealth(),
                foe.distanceTo(lane.crew.getFirst().player), foe instanceof Creeper c ? " fuse=" + c.getSwelling(1)
                + (c.getTarget() == null ? "" : " after=" + c.getTarget().getScoreboardName()) : ""));
        LOG.info("DUEL_TRACE lane={} t={}{}", lane.number, now, line);
    }

    private void summon(ServerLevel level, Lane lane) {
        var kind = lane.fight.kind();
        var random = random(lane.fight, 1);
        boolean tunnel = kind.ground().equals("tunnel"), drop = kind.ground().equals("drop");
        switch (kind.foes()) {
            case "zombie" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 1);
            case "zombies2" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 2);
            case "zombies3" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 3);
            case "zombies5" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 5);
            case "husks2" -> front(level, lane, random, tunnel, drop, EntityTypes.HUSK, 2);
            case "baby" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 1)
                    .forEach(mob -> ((Zombie) mob).setBaby(true));
            case "armored" -> front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 1).forEach(mob -> {
                wear(mob, EquipmentSlot.HEAD, Items.IRON_HELMET);
                wear(mob, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE);
                wear(mob, EquipmentSlot.LEGS, Items.IRON_LEGGINGS);
                wear(mob, EquipmentSlot.MAINHAND, Items.IRON_SWORD);
            });
            case "spider" -> front(level, lane, random, tunnel, drop, EntityTypes.SPIDER, 1);
            case "spiders2" -> front(level, lane, random, tunnel, drop, EntityTypes.SPIDER, 2);
            case "cavespider" -> front(level, lane, random, tunnel, drop, EntityTypes.CAVE_SPIDER, 1);
            case "silverfish3" -> front(level, lane, random, tunnel, drop, EntityTypes.SILVERFISH, 3);
            case "slime" -> front(level, lane, random, tunnel, drop, EntityTypes.SLIME, 1)
                    .forEach(mob -> ((Slime) mob).setSize(tunnel ? 1 : 2, true));
            case "vindicator" -> front(level, lane, random, tunnel, drop, EntityTypes.VINDICATOR, 1)
                    .forEach(mob -> wear(mob, EquipmentSlot.MAINHAND, Items.IRON_AXE));
            case "brute" -> front(level, lane, random, tunnel, drop, EntityTypes.PIGLIN_BRUTE, 1).forEach(mob -> {
                ((net.minecraft.world.entity.monster.piglin.PiglinBrute) mob).setImmuneToZombification(true);
                wear(mob, EquipmentSlot.MAINHAND, Items.GOLDEN_AXE);
            });
            // A real blow provokes it, as in CombatProbe. It hunts by itself from there.
            case "enderman" -> front(level, lane, random, tunnel, drop, EntityTypes.ENDERMAN, 1)
                    .forEach(mob -> mob.hurtServer(level, level.damageSources().playerAttack(lane.crew.getFirst().player), 0.5f));
            case "creeper" -> front(level, lane, random, tunnel, drop, EntityTypes.CREEPER, 1);
            case "creepers2" -> front(level, lane, random, tunnel, drop, EntityTypes.CREEPER, 2);
            // Behind the wall, so the first sight of it is about three blocks away.
            case "creeperCorner" -> add(level, lane, random, EntityTypes.CREEPER, new Vec3(1 + 3 * random.nextDouble(), 0, 6));
            case "creeperBehind" -> front(level, lane, random, tunnel, drop, EntityTypes.CREEPER, 1);
            case "creeperZombie" -> {
                front(level, lane, random, tunnel, drop, EntityTypes.CREEPER, 1);
                front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, 1);
            }
            case "zombieArcher", "zombies2Archer", "zombies2Archers2" -> {
                front(level, lane, random, tunnel, drop, EntityTypes.ZOMBIE, kind.foes().startsWith("zombies2") ? 2 : 1);
                archers(level, lane, random, tunnel, drop, kind.foes().endsWith("2") ? 2 : 1);
            }
            case "creeperArcher" -> {
                front(level, lane, random, tunnel, drop, EntityTypes.CREEPER, 1);
                archers(level, lane, random, tunnel, drop, 1);
            }
            default -> {
                // Zombies, spiders and a creeper or two from every side at 12 to 18 blocks.
                int count = Integer.parseInt(kind.foes().substring(6));
                double turn = random.nextDouble() * 2 * Math.PI;
                for (int i = 0; i < count; i++) {
                    double angle = turn + 2 * Math.PI * (i + 0.6 * random.nextDouble()) / count, far = 12 + 6 * random.nextDouble();
                    var type = i % 6 == 5 ? EntityTypes.CREEPER : i % 6 == 2 ? EntityTypes.SPIDER : i % 6 == 4 ? EntityTypes.HUSK : EntityTypes.ZOMBIE;
                    add(level, lane, random, type, new Vec3(far * Math.sin(angle), 0, far * Math.cos(angle)));
                }
            }
        }
    }

    /** Mobs in a loose bunch in front of the worker, in single file in the tunnel and inland beside the drop. */
    private List<Mob> front(ServerLevel level, Lane lane, Random random, boolean tunnel, boolean drop, EntityType<? extends Mob> type, int count) {
        var made = new ArrayList<Mob>();
        for (int i = 0; i < count; i++) {
            int place = lane.foes.size();
            double far = 7.5 + 2.5 * random.nextDouble();
            Vec3 at;
            if (tunnel) at = new Vec3(0, 0, 7 + 1.3 * place + random.nextDouble() * 0.5);
            else {
                double span = Math.toRadians(drop ? 40 : 100), base = drop ? -span : -span / 2;
                double angle = count + place == 1 ? base + span * random.nextDouble()
                        : base + span * (place + 0.2 + 0.6 * random.nextDouble()) / Math.max(count, place + 1);
                at = new Vec3(far * Math.sin(angle), 0, far * Math.cos(angle));
            }
            made.add(add(level, lane, random, type, at));
        }
        return made;
    }

    private void archers(ServerLevel level, Lane lane, Random random, boolean tunnel, boolean drop, int count) {
        for (var mob : front(level, lane, random, tunnel, drop, EntityTypes.SKELETON, count)) wear(mob, EquipmentSlot.MAINHAND, Items.BOW);
    }

    private Mob add(ServerLevel level, Lane lane, Random random, EntityType<? extends Mob> type, Vec3 offset) {
        Mob mob = type.create(level, EntitySpawnReason.EVENT);
        check(mob != null, "Missing fixture " + type);
        mob.getRandom().setSeed(random.nextLong());
        var at = lane.start.add(offset);
        if (lane.relief != null) {
            // Stand it on its own column, or on the trunkless one beside it.
            int x = (int) Math.floor(offset.x + 0.5), z = (int) Math.floor(offset.z + 0.5);
            while (!level.getBlockState(lane.plot.offset(x, lane.relief[x + REACH][z + REACH], z)).isAir()) z++;
            at = Vec3.atBottomCenterOf(lane.plot.offset(x, lane.relief[x + REACH][z + REACH], z));
        }
        mob.snapTo(at, 180, 0);
        check(level.addFreshEntity(mob), "Fixture rejected " + type);
        ServerPlayer nearest = null;
        for (var fighter : lane.crew)
            if (nearest == null || fighter.player.distanceToSqr(mob) < nearest.distanceToSqr(mob)) nearest = fighter.player;
        if (type != EntityTypes.PIGLIN_BRUTE && type != EntityTypes.ENDERMAN) mob.setTarget(nearest);
        lane.foes.add(mob);
        return mob;
    }

    private static void wear(Mob mob, EquipmentSlot slot, Item item) {
        mob.setItemSlot(slot, new ItemStack(item));
        mob.setDropChance(slot, 0);
    }

    // ---- What the server reports ----

    private void listen() {
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            var fighter = fighters.get(player);
            if (fighter == null) return InteractionResult.PASS;
            fighter.swings++;
            float strength = player.getAttackStrengthScale(0.5f);
            fighter.charged = strength >= 1;
            fighter.sprinting = player.isSprinting() && strength > 0.9f;
            fighter.critical = strength > 0.9f && player.fallDistance > 0 && !player.onGround() && !player.isSprinting()
                    && !player.onClimbable() && !player.isInWater();
            fighter.aimed = entity;
            return InteractionResult.PASS;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> hurt(entity, source, taken));
        // A killing blow reports the death instead of the damage.
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> hurt(entity, source, 1));
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            var fighter = fighters.get(entity);
            if (fighter == null || !(entity instanceof ServerPlayer p)) return true;
            // The fight is lost. Keep the body out of the respawn screen so the next one can start.
            if (!fighter.dead) {
                fighter.dead = true;
                fighter.lost += fighter.health;
                if (source.is(DamageTypeTags.IS_EXPLOSION)) fighter.blast += fighter.health;
                fighter.killer = source.getEntity() == null ? source.getMsgId() : label(source.getEntity());
            }
            p.setHealth(p.getMaxHealth());
            return false;
        });
    }

    private void hurt(LivingEntity entity, DamageSource source, float taken) {
        var victim = fighters.get(entity);
        if (victim != null && entity instanceof Player) {
            if (source.is(DamageTypeTags.IS_EXPLOSION)) victim.blastTick = ticks;
            if (source.getEntity() instanceof Player) victim.friendly += taken;
            return;
        }
        if (!(source.getDirectEntity() instanceof ServerPlayer p) || taken <= 0) return;
        var fighter = fighters.get(p);
        if (fighter == null) return;
        if (entity != fighter.aimed) {
            fighter.sweeps++;
            return;
        }
        fighter.landed++;
        if (fighter.charged) fighter.full++;
        if (fighter.critical) fighter.crits++;
        if (fighter.sprinting) fighter.sprints++;
    }

    /** Out of the arena, out of the crew's board and out of every mob's follow range. */
    private static void leave(Lane lane, Fighter fighter, Consumer<String> command) {
        fighter.out = true;
        var body = fighter.player;
        command.accept("stop " + fighter.name);
        body.getInventory().clearContent();
        place(body, Vec3.atBottomCenterOf(lane.plot.offset(0, 0, 70)));
        for (var foe : lane.foes) if (foe.getTarget() == body) foe.setTarget(null);
    }

    // ---- Reporting ----

    private void finish(Lane lane, String result, int now, int alive) throws IOException {
        var kind = lane.fight.kind();
        fights++;
        double lost = 0, blast = 0, friendly = 0;
        int swings = 0, landed = 0, full = 0, crits = 0, sprints = 0, sweeps = 0, down = 0, gone = 0;
        var killer = new StringBuilder();
        for (var fighter : lane.crew) {
            lost += fighter.lost;
            blast += fighter.blast;
            friendly += fighter.friendly;
            swings += fighter.swings;
            landed += fighter.landed;
            full += fighter.full;
            crits += fighter.crits;
            sprints += fighter.sprints;
            sweeps += fighter.sweeps;
            if (fighter.fled) gone++;
            if (fighter.dead) {
                down++;
                killer.append(killer.isEmpty() ? "" : " ").append(fighter.killer);
            }
        }
        int killed = lane.foes.size() - alive - lane.spent.size();
        Files.writeString(Path.of("duels.csv"), String.format(Locale.ROOT, "%s,%s,%d,%s,%d,%s,%d,%.2f,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.2f,%d,%d,%.1f,%s%n",
                kind.foes(), kind.kit(), kind.health(), kind.ground(), lane.fight.round(), result, now, lost, blast, lane.spent.size(),
                lane.foes.size(), killed, swings, landed, full, crits, sprints, sweeps, friendly, down, gone, lane.farthest, killer),
                StandardOpenOption.APPEND);
        LOG.info("DUEL end agent={} {} {} hp={} {} round={} result={} ticks={} lost={} blasts={} killer={}", lane.crew.getFirst().name, kind.foes(),
                kind.kit(), kind.health(), kind.ground(), lane.fight.round(), result, now, round(lost), lane.spent.size(), killer);
        for (var key : List.of(kind.row(), kind.foes().startsWith("team") ? "TEAMS" : "ALL SOLO")) {
            var tally = tallies.computeIfAbsent(key, ignored -> new Tally());
            tally.fights++;
            switch (result) {
                case "win" -> tally.wins++;
                case "death" -> tally.deaths++;
                case "escape" -> tally.escapes++;
                case "fled" -> tally.fled++;
                case "blasted" -> tally.blasted++;
                default -> tally.open++;
            }
            tally.ticks += now;
            tally.foes += lane.foes.size();
            tally.killed += killed;
            tally.lost += lost;
            tally.blast += blast;
            tally.friendly += friendly;
            tally.swings += swings;
            tally.landed += landed;
            tally.full += full;
            tally.crits += crits;
            tally.sprints += sprints;
            tally.sweeps += sweeps;
            tally.blasts += lane.spent.size();
            tally.hands += lane.crew.size();
            tally.down += down;
            tally.gone += gone;
        }
    }

    private void report() {
        LOG.info("DUELS seed={} rounds={} fights={} ticks={} seconds={}", seed, rounds, fights, ticks,
                Math.round((System.nanoTime() - started) / 1e9));
        var all = tallies.remove("ALL SOLO");
        var teams = tallies.remove("TEAMS");
        tallies.forEach(this::line);
        if (all != null) line("ALL SOLO", all);
        if (teams != null) line("TEAMS", teams);
    }

    private void line(String name, Tally t) {
        LOG.info(String.format(Locale.ROOT, "DUEL_ROW %-20s fights=%d win=%d death=%d escape=%d fled=%d blasted=%d open=%d down=%d/%d gone=%d killed=%d/%d lost=%.1f blastLost=%.1f blasts=%d "
                        + "ticks=%d swings=%d landed=%d full=%d crits=%d sprint=%d sweep=%d friendly=%.1f", name, t.fights, t.wins, t.deaths, t.escapes,
                t.fled, t.blasted, t.open, t.down, t.hands, t.gone, t.killed, t.foes, t.lost / t.fights, t.blast / t.fights, t.blasts, t.ticks / t.fights, t.swings, t.landed, t.full,
                t.crits, t.sprints, t.sweeps, t.friendly));
    }

    private static String label(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
    }

    private static double round(double value) { return Math.round(value * 100) / 100.0; }
}
