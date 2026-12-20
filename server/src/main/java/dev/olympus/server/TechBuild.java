package dev.olympus.server;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A closed, parametric technical design. A model, the owner or a planner can only choose one of
 * these kinds and a few bounded numbers. {@link TechDesigns} turns the choice into exact blocks.
 * No text from the request ever becomes a block state, command or file name.
 */
sealed interface TechBuild permits TechBuild.CreeperFarm, TechBuild.SpawnerFarm, TechBuild.CaneFarm,
        TechBuild.CobbleGenerator {

    enum Facing {
        NORTH, EAST, SOUTH, WEST;

        String id() { return name().toLowerCase(Locale.ROOT); }

        /** Clockwise quarter turns from the canonical south-facing layout. */
        int turnsFromSouth() {
            return switch (this) { case SOUTH -> 0; case WEST -> 1; case NORTH -> 2; case EAST -> 3; };
        }

        static Facing of(String value) {
            return switch (value) {
                case "north" -> NORTH;
                case "east" -> EAST;
                case "south" -> SOUTH;
                case "west" -> WEST;
                default -> throw new IllegalArgumentException("Unknown facing");
            };
        }
    }

    /** Dungeon spawners only. Spiders are 1.4 wide and climb a 1-wide drop shaft, so they are refused. */
    enum Mob {
        SKELETON, ZOMBIE;

        String id() { return name().toLowerCase(Locale.ROOT); }

        static Mob of(String value) {
            return switch (value) {
                case "skeleton" -> SKELETON;
                case "zombie" -> ZOMBIE;
                default -> throw new IllegalArgumentException("Unsupported spawner mob");
            };
        }
    }

    /** A spawner position the crew witnessed. Null in a {@link SpawnerFarm} means the latest sighting. */
    record Anchor(int x, int y, int z) {
        public Anchor {
            if (Math.abs((long) x) > 29_999_984 || Math.abs((long) z) > 29_999_984 || y < -64 || y > 319)
                throw new IllegalArgumentException("Spawner outside the world");
        }
    }

    String code();
    String title();

    /** Plus-shaped dark spawning floor with trapdoor drops, water channels and a fall-kill chute. */
    record CreeperFarm(int arm, int layers, int drop, Facing collect) implements TechBuild {
        static final int MIN_ARM = 3, MAX_ARM = 7, MAX_LAYERS = 3, MIN_DROP = 23, MAX_DROP = 40;
        public CreeperFarm {
            if (arm < MIN_ARM || arm > MAX_ARM || layers < 1 || layers > MAX_LAYERS || drop < MIN_DROP || drop > MAX_DROP
                    || collect == null) throw new IllegalArgumentException("Creeper farm outside the verified range");
        }
        static CreeperFarm clamped(int arm, int layers, int drop, Facing collect) {
            return new CreeperFarm(clamp(arm, MIN_ARM, MAX_ARM), clamp(layers, 1, MAX_LAYERS),
                    clamp(drop, MIN_DROP, MAX_DROP), collect == null ? Facing.SOUTH : collect);
        }
        public String code() { return "creeper_farm/" + arm + "/" + layers + "/" + drop + "/" + collect.id(); }
        public String title() {
            return "Creeper farm · " + (2 * arm + 3) + " × " + (2 * arm + 3) + " · " + layers
                    + (layers == 1 ? " layer" : " layers") + " · " + drop + "-block drop";
        }
    }

    /**
     * Water-swept dungeon room and a dry drop shaft to a player kill window. The fall is limited
     * so the player stays within the spawner's 16-block activation range.
     */
    record SpawnerFarm(Mob mob, Facing facing, int fall, Anchor spawner) implements TechBuild {
        static final int MIN_FALL = 6, MAX_FALL = 11;
        public SpawnerFarm {
            if (mob == null || facing == null || fall < MIN_FALL || fall > MAX_FALL)
                throw new IllegalArgumentException("Spawner farm outside the verified range");
        }
        static SpawnerFarm clamped(Mob mob, Facing facing, int fall, Anchor spawner) {
            return new SpawnerFarm(mob, facing == null ? Facing.SOUTH : facing, clamp(fall, MIN_FALL, MAX_FALL), spawner);
        }
        SpawnerFarm at(Anchor anchor) { return new SpawnerFarm(mob, facing, fall, anchor); }
        public String code() {
            return "spawner_xp/" + mob.id() + "/" + facing.id() + "/" + fall + "/"
                    + (spawner == null ? "latest" : spawner.x() + "," + spawner.y() + "," + spawner.z());
        }
        public String title() {
            return (mob == Mob.SKELETON ? "Skeleton" : "Zombie") + " spawner XP farm · " + fall + "-block drop";
        }
    }

    /** Observer-triggered piston row over mud and hoppers, with a water channel for pushed drops. */
    record CaneFarm(int length, Facing facing) implements TechBuild {
        static final int MIN_LENGTH = 3, MAX_LENGTH = 7;
        public CaneFarm {
            if (length < MIN_LENGTH || length > MAX_LENGTH || facing == null)
                throw new IllegalArgumentException("Cane farm outside the verified range");
        }
        static CaneFarm clamped(int length, Facing facing) {
            return new CaneFarm(clamp(length, MIN_LENGTH, MAX_LENGTH), facing == null ? Facing.SOUTH : facing);
        }
        public String code() { return "cane_farm/" + length + "/" + facing.id(); }
        public String title() { return "Sugar cane farm · " + length + " canes"; }
    }

    /** Lava and water meeting in one cell. The player mines from a fixed stand. */
    record CobbleGenerator(Facing facing) implements TechBuild {
        public CobbleGenerator {
            if (facing == null) throw new IllegalArgumentException("Choose a facing");
        }
        public String code() { return "cobble_generator/" + facing.id(); }
        public String title() { return "Cobblestone generator"; }
    }

    String FACING = "(north|east|south|west)";
    Pattern CODE = Pattern.compile(
            "creeper_farm/([3-7])/([1-3])/(2[3-9]|3[0-9]|40)/" + FACING
                    + "|spawner_xp/(skeleton|zombie)/" + FACING + "/([6-9]|1[01])/(latest|(-?[0-9]{1,8}),(-?[0-9]{1,3}),(-?[0-9]{1,8}))"
                    + "|cane_farm/([3-7])/" + FACING
                    + "|cobble_generator/" + FACING);

    /** Strict decoding for model and desktop input. Only canonical codes round-trip. */
    static TechBuild parse(String code) {
        if (code == null || code.length() > 80) throw new IllegalArgumentException("Unknown technical build");
        var m = CODE.matcher(code);
        if (!m.matches()) throw new IllegalArgumentException("Unknown technical build");
        TechBuild build;
        if (m.group(1) != null) {
            build = new CreeperFarm(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), Facing.of(m.group(4)));
        } else if (m.group(5) != null) {
            Anchor anchor = m.group(8).equals("latest") ? null : new Anchor(Integer.parseInt(m.group(9)),
                    Integer.parseInt(m.group(10)), Integer.parseInt(m.group(11)));
            build = new SpawnerFarm(Mob.of(m.group(5)), Facing.of(m.group(6)), Integer.parseInt(m.group(7)), anchor);
        } else if (m.group(12) != null) {
            build = new CaneFarm(Integer.parseInt(m.group(12)), Facing.of(m.group(13)));
        } else {
            build = new CobbleGenerator(Facing.of(m.group(14)));
        }
        if (!build.code().equals(code)) throw new IllegalArgumentException("Non-canonical technical build");
        return build;
    }

    static boolean valid(String code) {
        try {
            parse(code);
            return true;
        } catch (IllegalArgumentException | ArithmeticException rejected) {
            return false;
        }
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
