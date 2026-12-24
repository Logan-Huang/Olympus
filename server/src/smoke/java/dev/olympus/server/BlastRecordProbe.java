package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Seven finished schematic buildings on a flat world, and nobody to repair them. Six are hit, each by another real explosion:
 * creeper, TNT, ghast fireball, wither skull, end crystal and a bed's blast with fire. The seventh was damaged before the record
 * began, and a resident stands beside it. The first start compares the record with the blocks of the world, the server saves and
 * stops, and the second start compares both again. Runs as {@code smokeTwinRestart -PtwinScene=BlastRecordProbe}.
 */
public final class BlastRecordProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean SAVE = "save".equals(System.getProperty("olympus.test.twinBoot"));
    private static final Path HANDOVER = Path.of("blast-record.json");
    private static final int W = 9, H = 7, L = 7, FLOOR = SiteStage.FLOOR;
    private static final List<String> CAUSES = List.of("creeper", "tnt", "fireball", "skull", "crystal", "bed");
    private static final Agent WITNESS = new Agent("Atlas", "Atlas");
    /** Alone in the west, where no other building is within sight. */
    private static final BlockPos OLD = new BlockPos(-60, FLOOR - 1, 0);

    /** What the second start has to find: a building's cells with the state that is due there. */
    private record Handover(Map<String, Map<String, String>> lost, List<String> kept) {}

    private final Map<String, BlockPos> places = new LinkedHashMap<>();
    private Map<BlockPos, BlockState> plan;
    private final List<BlockPos> kept = new ArrayList<>();
    private Handover before;
    private boolean called;
    private int ticks, moved;

    public BlastRecordProbe() {
        for (int i = 0; i < CAUSES.size(); i++) places.put(CAUSES.get(i), new BlockPos(i % 3 * 26, FLOOR - 1, i / 3 * 26));
    }

    @Override public int limit() { return 12_000; }

    /** The floor lies in the ground. A bit of everything that falls, hangs, stands on something or burns. */
    static SchematicProbe.Spec watch() {
        var b = new HashMap<BlockPos, String>();
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            b.put(new BlockPos(x, 0, z), "minecraft:sandstone");
            b.put(new BlockPos(x, 5, z), "minecraft:spruce_planks");
            // Sand lies on the edge of the roof and comes down with it.
            if (z == 0) b.put(new BlockPos(x, 6, z), "minecraft:sand");
            if (x > 0 && x < W - 1 && z > 0 && z < L - 1) continue;
            for (int y = 1; y < 5; y++) b.put(new BlockPos(x, y, z), "minecraft:" + (y == 3 && (x == 2 || x == 6)
                    ? "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]" : y == 1 ? "stone_bricks" : "spruce_planks"));
        }
        // A pillar of sand in the wall. A blast takes its foot, and the rest comes down afterwards.
        for (int y = 2; y < 6; y++) b.put(new BlockPos(4, y, 0), "minecraft:sand");
        b.put(new BlockPos(4, 1, L - 1), "minecraft:spruce_door[facing=north,half=lower,hinge=left,open=false,powered=false]");
        b.put(new BlockPos(4, 2, L - 1), "minecraft:spruce_door[facing=north,half=upper,hinge=left,open=false,powered=false]");
        for (int y = 1; y < 5; y++) b.put(new BlockPos(1, y, 1), "minecraft:ladder[facing=south,waterlogged=false]");
        b.put(new BlockPos(3, 3, 1), "minecraft:wall_torch[facing=south]");
        for (int x = 3; x < 7; x++) b.put(new BlockPos(x, 1, 2), "minecraft:red_carpet");
        b.put(new BlockPos(5, 4, 2), "minecraft:lantern[hanging=true,waterlogged=false]");
        b.put(new BlockPos(7, 1, 1), "minecraft:chest[facing=south,type=single,waterlogged=false]");
        // Three thick, so that the middle is in nobody's sight.
        for (int x = 5; x < 8; x++) for (int y = 1; y < 4; y++) for (int z = 3; z < 6; z++) b.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        return new SchematicProbe.Spec("Watch", W, H, L, b);
    }

    private static final BlockPos HIDDEN = OLD.offset(6, 2, 4);

    /** A wall and a piece of floor that were gone long ago. */
    private static List<BlockPos> hole() {
        var hole = new ArrayList<BlockPos>();
        for (int x = 2; x < 4; x++) for (int y = 1; y < 4; y++) hole.add(OLD.offset(x, y, 0));
        for (int x = 2; x < 4; x++) hole.add(OLD.offset(x, 0, 1));
        return hole;
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            plan = new HashMap<>();
            watch().blocks().forEach((at, text) -> plan.put(at, SiteStage.state(text)));
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            if (SAVE) {
                level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
                level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(26, FLOOR, 13), 0, 0));
            }
            command.accept("spawn " + WITNESS.alias());
            return false;
        }
        if (!SiteStage.here(server, List.of(WITNESS))) return false;
        if (++ticks == 1) {
            // It only looks. Nobody fills, fights or repairs anything in this scene.
            command.accept("mode " + WITNESS.alias() + " manual");
            command.accept("combat " + WITNESS.alias() + " false");
        }
        return SAVE ? first(server, level) : second(server, level);
    }

    // ---- First start ----

    private boolean first(MinecraftServer server, ServerLevel level) {
        if (ticks == 1) {
            stage(server, level);
            return false;
        }
        // The drawing has to be found and read, as after any start. Then all six at once.
        if (ticks == 40) blow(level);
        if (ticks < 1200) return false;
        if (moved == 0) {
            // Sand has come down. The fire burns until it has taken a part of the wall, and is put out then.
            if (burnt(level) == 0) {
                SiteStage.check(ticks < 7000, "The fire burnt nothing");
                return false;
            }
            boolean fire = false;
            for (var place : places.values()) fire |= quench(level, place);
            if (fire) return false;
            for (var place : places.values()) {
                // Somebody takes out a plank with their own hands, of the south wall that no blast reached.
                var pos = plan.keySet().stream().filter(c -> c.getZ() == L - 1 && c.getY() == 4).map(place::offset)
                        .filter(at -> level.getBlockState(at).is(Blocks.SPRUCE_PLANKS)).findFirst().orElse(null);
                if (pos == null) continue;
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                kept.add(pos);
            }
            SiteStage.check(kept.size() >= 3, "Hardly a south wall is left: " + kept);
            SiteStage.put(SiteStage.player(server, WITNESS), OLD.offset(3, 1, -5));
            moved = ticks;
            LOG.info("BLAST_RECORD settled tick={} altered={}", ticks, kept.size());
            return false;
        }
        // From outside the wall is in sight, from the gap the floor behind it.
        if (ticks == moved + 1400) SiteStage.put(SiteStage.player(server, WITNESS), OLD.offset(3, 1, 0));
        if (ticks < moved + 3000) return false;
        var unseen = hole().stream().filter(pos -> SiteDamage.target(level, pos) == null).toList();
        SiteStage.check(unseen.isEmpty(), "The old hole was not seen: " + unseen);
        compare(level, "before");
        write(level);
        return true;
    }

    /** Netherrack beside the west wall of the last building keeps burning, as a fire in the Nether or a fireplace does. */
    private static List<BlockPos> hearth(BlockPos corner) { return List.of(corner.offset(-1, 1, 2), corner.offset(-1, 1, 3), corner.offset(-1, 1, 4)); }

    /** Planks of the west wall that went after the blast. Sand counts elsewhere. */
    private int burnt(ServerLevel level) {
        int burnt = 0;
        for (var site : SiteDamage.ledger(level).sites()) if (site.corner.equals(places.get("bed")))
            for (var loss : site.lost.values()) if (loss.cause() == DamageLedger.Cause.AFTER && loss.state().is(Blocks.SPRUCE_PLANKS)) burnt++;
        return burnt;
    }

    /** Whether something still burnt there. */
    private static boolean quench(ServerLevel level, BlockPos corner) {
        boolean fire = false;
        for (var pos : BlockPos.betweenClosed(corner.offset(-3, 0, -4), corner.offset(W + 2, H + 3, L + 2)))
            if (level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                fire = true;
            }
        for (var pos : hearth(corner)) if (level.getBlockState(pos).is(Blocks.NETHERRACK)) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        return fire;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        var spec = watch();
        // The drawing goes through the owner's folder. The record has to find it there by its receipt.
        var drawing = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve("Watch.schem");
        SchematicPlan file;
        try {
            SchematicProbe.write(drawing, spec);
            file = SchematicPlan.analyze("Watch.schem", SchematicFile.read(drawing), SchematicRecipes.capture(server), Map.of());
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        var all = new ArrayList<>(places.values());
        all.add(OLD);
        for (var at : all) SiteStage.stand(level, at, spec.blocks());
        for (var pos : hole()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16);
        level.setBlock(HIDDEN, Blocks.AIR.defaultBlockState(), 2 | 16);
        // Not in the drawing: glass in the wall instead of planks, with a small gap beside it.
        level.setBlock(OLD.offset(7, 4, 0), Blocks.GLASS.defaultBlockState(), 2 | 16);
        level.setBlock(OLD.offset(7, 3, 0), Blocks.AIR.defaultBlockState(), 2 | 16);
        var done = new BitSet();
        done.set(0, file.targets.size());
        for (var at : all) archive().record(new SchematicArchive.Site(file.fingerprint, file.name, at.getX(), at.getY(), at.getZ(), W, H, L,
                file.targets.size(), SchematicArchive.encode(done), List.of(), true));
        // Homes make the land around them the craters' business. This one is out of everybody's sight and is left alone.
        var home = Blueprint.starter("oak");
        journal().record(new ProjectJournal.Entry(1, "Starter base", "built", 48, FLOOR, 14, 3, 4, List.of("Atlas", "Hermes", "Athena"),
                home.blocks(), java.util.stream.IntStream.range(0, home.blocks().size()).boxed().toList()));
        int known = 0;
        for (var at : all) for (var cell : plan.keySet()) if (journal().reserved(at.getX() + cell.getX(), at.getY() + cell.getY(), at.getZ() + cell.getZ())) known++;
        LOG.info("BLAST_RECORD stage buildings={} cells={} knownToTheOldCheck={}", all.size(), plan.size(), known);
        SiteStage.check(known == 0, "The older receipts already cover schematic buildings");
    }

    /** Real entities and the vanilla blast of a bed, in front of the north wall. */
    private void blow(ServerLevel level) {
        for (var place : places.entrySet()) {
            var at = Vec3.atBottomCenterOf(place.getValue().offset(4, 1, -1));
            Entity bomb = switch (place.getKey()) {
                case "creeper" -> {
                    var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
                    creeper.snapTo(at);
                    creeper.setNoAi(true);
                    creeper.ignite();
                    yield creeper;
                }
                case "tnt" -> new PrimedTnt(level, at.x, at.y, at.z, null);
                case "crystal" -> new EndCrystal(level, at.x, at.y, at.z);
                case "fireball", "skull" -> {
                    // The shooter stands well away and does nothing else.
                    var ghast = EntityTypes.GHAST.create(level, EntitySpawnReason.EVENT);
                    ghast.setNoAi(true);
                    ghast.snapTo(at.add(0, 2, -8));
                    var south = new Vec3(0, 0, 1);
                    var shot = place.getKey().equals("skull") ? new WitherSkull(level, ghast, south) : new LargeFireball(level, ghast, south, 1);
                    shot.snapTo(at.add(0, 1.2, -3));
                    yield shot;
                }
                default -> null;
            };
            if (bomb == null) {
                level.explode(null, level.damageSources().badRespawnPointExplosion(at), null, at, 5, true, Level.ExplosionInteraction.BLOCK);
                for (var pos : hearth(place.getValue())) {
                    level.setBlockAndUpdate(pos, Blocks.NETHERRACK.defaultBlockState());
                    level.setBlockAndUpdate(pos.above(), Blocks.FIRE.defaultBlockState());
                }
            }
            else SiteStage.check(level.addFreshEntity(bomb), "No room for " + place.getKey());
            if (bomb instanceof EndCrystal crystal) crystal.hurtServer(level, level.damageSources().generic(), 1);
        }
    }

    // ---- Second start ----

    private boolean second(MinecraftServer server, ServerLevel level) {
        if (before == null) {
            try {
                before = new Gson().fromJson(Files.readString(HANDOVER), Handover.class);
            } catch (IOException error) {
                throw new AssertionError(error);
            }
            for (var text : before.kept) kept.add(parse(text));
            SiteStage.check(before.lost.equals(record(level)), "The restart changed the record");
        }
        // Chunks load, recorded cells are compared with the world, and the resident looks round again.
        if (ticks < 600) return false;
        compare(level, "after");
        SiteStage.check(before.lost.equals(record(level)), "The record changed after the restart without a change of the world");
        LOG.info("BLAST_RECORD_OK realCreeper=true restart=true buildings={} cells={}", before.lost.size(),
                before.lost.values().stream().mapToInt(Map::size).sum());
        return true;
    }

    // ---- Both ----

    /** The world against the record, cell by cell. The drawing here is the scene's own and not the one the record uses. */
    private void compare(ServerLevel level, String when) {
        var wrong = new ArrayList<String>();
        int ground = 0, fallen = 0;
        for (var place : places.entrySet()) {
            var site = SiteDamage.open(level).stream().filter(s -> s.corner().equals(place.getValue())).findFirst().orElse(null);
            SiteStage.check(site != null, "Nothing on record for " + place.getKey());
            var missing = missing(level, place.getValue());
            missing.removeAll(kept);
            var extra = new HashSet<>(site.lost().keySet());
            extra.removeAll(missing);
            var forgotten = new HashSet<>(missing);
            forgotten.removeAll(site.lost().keySet());
            int after = 0, seen = 0, crater = 0;
            for (var loss : SiteDamage.ledger(level).site(site.id()).lost.values()) {
                if (loss.cause() == DamageLedger.Cause.AFTER) after++;
                if (loss.cause() == DamageLedger.Cause.AFTER && loss.state().is(Blocks.SAND)) fallen++;
                if (loss.cause() == DamageLedger.Cause.SEEN) seen++;
            }
            for (var pos : site.lost().keySet()) if (Craters.recorded(level, pos)) crater++;
            ground += site.ground().size();
            LOG.info("LAB_RESULT scene=blastRecord when={} cause={} missing={} recorded={} aftermath={} forgotten={} extra={} ground={}", when,
                    place.getKey(), missing.size(), site.lost().size(), after, forgotten.size(), extra.size(), site.ground().size());
            if (missing.isEmpty()) wrong.add(place.getKey() + " did no damage");
            if (!forgotten.isEmpty()) wrong.add(place.getKey() + " forgotten " + forgotten);
            if (!extra.isEmpty()) wrong.add(place.getKey() + " still there " + extra);
            if (seen > 0) wrong.add(place.getKey() + " was found by looking only: " + seen);
            if (crater > 0) wrong.add(place.getKey() + " building cells taken for ground: " + crater);
            site.lost().forEach((pos, state) -> {
                var drawn = plan.get(pos.subtract(place.getValue()));
                if (!CellMatch.holds(drawn, state, true)) wrong.add(place.getKey() + " wants " + state + " at " + pos.toShortString());
            });
        }
        LOG.info("LAB_RESULT scene=blastRecord when={} sandFallenAfterwards={} planksBurntAfterwards={}", when, fallen, burnt(level));
        if (fallen == 0) wrong.add("no sand came down");
        if (ground == 0) wrong.add("no crater beside a foundation");
        var old = SiteDamage.open(level).stream().filter(s -> s.corner().equals(OLD)).findFirst().orElse(null);
        SiteStage.check(old != null, "Nothing on record for the old damage");
        var found = new HashSet<>(old.lost().keySet());
        LOG.info("LAB_RESULT scene=blastRecord when={} cause=before-the-record missing={} recorded={} hiddenCellRecorded={} windowRecorded={}", when,
                hole().size(), found.size(), found.contains(HIDDEN), found.contains(OLD.offset(7, 3, 0)));
        if (!found.equals(new HashSet<>(hole()))) wrong.add("old damage: " + found);
        SiteStage.check(wrong.isEmpty(), String.join("; ", wrong));
    }

    private HashSet<BlockPos> missing(ServerLevel level, BlockPos corner) {
        var missing = new HashSet<BlockPos>();
        plan.forEach((cell, state) -> {
            if (!level.getBlockState(corner.offset(cell)).is(state.getBlock())) missing.add(corner.offset(cell));
        });
        return missing;
    }

    private static Map<String, Map<String, String>> record(ServerLevel level) {
        var all = new TreeMap<String, Map<String, String>>();
        for (var site : SiteDamage.open(level)) {
            var cells = new TreeMap<String, String>();
            site.lost().forEach((pos, state) -> cells.put(pos.getX() + "," + pos.getY() + "," + pos.getZ(), BlockStateParser.serialize(state)));
            all.put(site.id(), cells);
        }
        return all;
    }

    private void write(ServerLevel level) {
        try {
            Files.writeString(HANDOVER, new Gson().toJson(new Handover(record(level),
                    kept.stream().map(p -> p.getX() + "," + p.getY() + "," + p.getZ()).toList())));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private static BlockPos parse(String text) {
        var part = text.split(",");
        return new BlockPos(Integer.parseInt(part[0]), Integer.parseInt(part[1]), Integer.parseInt(part[2]));
    }

    private static Object manager(String field) {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var found = AgentManager.class.getDeclaredField(field);
            found.setAccessible(true);
            return found.get(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static ProjectJournal journal() { return (ProjectJournal) manager("journal"); }

    private static SchematicArchive archive() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
