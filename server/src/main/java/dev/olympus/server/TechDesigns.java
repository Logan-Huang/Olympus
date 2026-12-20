package dev.olympus.server;

import dev.olympus.server.TechBuild.CaneFarm;
import dev.olympus.server.TechBuild.CobbleGenerator;
import dev.olympus.server.TechBuild.CreeperFarm;
import dev.olympus.server.TechBuild.SpawnerFarm;

/**
 * Function-verified layouts. Each is generated in one canonical orientation (facing south) and
 * then turned. See docs/DECISIONS/0027-technical-builds.md for the vanilla 26.4 mechanics each
 * layout depends on, and the smoke phases that measured them.
 */
final class TechDesigns {
    private TechDesigns() {}

    static final String SOLID = "minecraft:cobblestone";
    static final String AIR = "minecraft:air";
    static final String GLASS = "minecraft:glass";
    static final String ROOF = "minecraft:cobblestone_slab[type=bottom,waterlogged=false]";
    static final String CEILING = "minecraft:oak_trapdoor[facing=north,half=top,open=false,powered=false,waterlogged=false]";
    static final String GATE = "minecraft:oak_fence_gate[facing=north,in_wall=false,open=true,powered=false]";
    static final String MUD = "minecraft:mud";
    static final String CANE = "minecraft:sugar_cane[age=0]";
    static final String WIRE = "minecraft:redstone_wire";

    static String water(int level) { return "minecraft:water[level=" + level + "]"; }
    static String lava(int level) { return "minecraft:lava[level=" + level + "]"; }
    static String hopper(String facing) { return "minecraft:hopper[enabled=true,facing=" + facing + "]"; }
    static String chest(String facing) { return "minecraft:chest[facing=" + facing + ",type=single,waterlogged=false]"; }
    static String sign(String facing) { return "minecraft:oak_wall_sign[facing=" + facing + ",waterlogged=false]"; }
    static String drop(String facing) {
        return "minecraft:oak_trapdoor[facing=" + facing + ",half=bottom,open=true,powered=false,waterlogged=false]";
    }

    static TechPlan plan(TechBuild build) {
        return switch (build) {
            case CreeperFarm f -> creeper(f);
            case SpawnerFarm f -> spawner(f);
            case CaneFarm f -> cane(f);
            case CobbleGenerator f -> cobble(f);
        };
    }

    // ---- Creeper farm ----

    /** Spawnable floor lane: one wide, beside a trench and a wall, under a top trapdoor. */
    static boolean creeperFloor(int arm, int u, int v) {
        int a = Math.abs(u), b = Math.abs(v);
        return !creeperTrench(arm, u, v) && !(u == 0 && v == 0)
                && (b == 1 && a >= 1 && a <= arm || a == 1 && b >= 1 && b <= arm);
    }

    static boolean creeperTrench(int arm, int u, int v) {
        int a = Math.abs(u), b = Math.abs(v);
        return v == 0 && a >= 1 && a <= arm || u == 0 && b >= 1 && b <= arm;
    }

    static boolean creeperInside(int arm, int u, int v) {
        return u == 0 && v == 0 || creeperTrench(arm, u, v) || creeperFloor(arm, u, v);
    }

    private static boolean creeperWall(int arm, int u, int v) {
        if (creeperInside(arm, u, v)) return false;
        for (int du = -1; du <= 1; du++) for (int dv = -1; dv <= 1; dv++)
            if (creeperInside(arm, u + du, v + dv)) return true;
        return false;
    }

    /**
     * Collection room at the bottom, a dry chute up the middle and a plus-shaped platform per layer.
     * Floor y of layer k is drop + 3 + 5k. The hopper stands at y 1 under the chute.
     */
    static TechPlan creeper(CreeperFarm f) {
        var b = new TechPlan.Builder(f);
        int arm = f.arm(), first = f.drop() + 3;
        // Collection room. Open entrance to the south of the stand.
        for (int z = 0; z <= 3; z++) b.set(0, 0, z, SOLID, "floor");
        b.set(0, 1, 0, hopper("south"), "hopper");
        b.set(0, 1, 1, chest("south"), "chest");
        b.set(0, 2, 1, GLASS, "window");
        b.set(0, 3, 1, SOLID, "wall");
        for (int z = 2; z <= 3; z++) {
            b.set(0, 1, z, AIR, z == 2 ? "stand" : "entrance");
            b.set(0, 3, z, SOLID, "ceiling");
            for (int y = 1; y <= 2; y++) {
                b.set(-1, y, z, SOLID, "wall");
                b.set(1, y, z, SOLID, "wall");
            }
        }
        b.set(0, 2, 2, AIR, "stand");
        // A torch keeps the stand and entrance from spawning. Its light is gone well before the platform.
        b.set(0, 2, 3, "minecraft:wall_torch[facing=west]", "light");
        for (int y = 1; y <= 2; y++) {
            b.set(-1, y, 1, SOLID, "wall");
            b.set(1, y, 1, SOLID, "wall");
            b.set(-1, y, 0, SOLID, "wall");
            b.set(1, y, 0, SOLID, "wall");
            b.set(0, y, -1, SOLID, "wall");
        }
        for (int y = 2; y <= first - 3; y++) {
            b.set(0, y, 0, AIR, "chute");
            if (y < 3) continue;
            b.set(-1, y, 0, SOLID, "chute wall");
            b.set(1, y, 0, SOLID, "chute wall");
            b.set(0, y, -1, SOLID, "chute wall");
            b.set(0, y, 1, SOLID, "chute wall");
        }
        for (int k = 0; k < f.layers(); k++) {
            int floor = first + 5 * k;
            boolean top = k == f.layers() - 1;
            for (int u = -arm - 1; u <= arm + 1; u++) for (int v = -arm - 1; v <= arm + 1; v++) {
                boolean center = u == 0 && v == 0, trench = creeperTrench(arm, u, v), lane = creeperFloor(arm, u, v);
                boolean inside = center || trench || lane;
                if (!inside && !creeperWall(arm, u, v)) continue;
                b.set(u, floor - 2, v, center ? AIR : SOLID, center ? "chute" : trench ? "channel bed" : "base");
                if (center) b.set(u, floor - 1, v, GATE, "water stop");
                else if (trench) {
                    int dist = Math.abs(u) + Math.abs(v);
                    b.set(u, floor - 1, v, water(arm - dist), "water");
                } else b.set(u, floor - 1, v, SOLID, inside ? "channel side" : "wall");
                if (center) b.set(u, floor, v, AIR, "chute");
                else if (trench) b.set(u, floor, v, drop(v == 0 ? "north" : "east"), "drop trapdoor");
                else b.set(u, floor, v, SOLID, lane ? "spawn floor" : "wall");
                b.set(u, floor + 1, v, inside ? AIR : SOLID, inside ? "spawn space" : "wall");
                b.set(u, floor + 2, v, lane ? CEILING : inside ? AIR : SOLID,
                        lane ? "height limit" : inside ? "spawn space" : "wall");
                if (top) b.set(u, floor + 3, v, ROOF, "roof");
            }
        }
        b.mark("stand", 0, 1, 2).mark("chest", 0, 1, 1).mark("collect", 0, 1, 0).mark("entrance", 0, 1, 3);
        b.mark("platform", 0, first, 0);
        b.note("Clearance under each top trapdoor is 1.8125 blocks. Creepers (1.7) fit. Zombies, skeletons, witches and endermen do not.");
        b.note("Every spawn lane touches a wall, so a 1.4-wide spider never fits.");
        b.note("Creepers walk onto the open trapdoors, which pathfinding treats as floor, and fall into the channels.");
        b.note("Channels flow to an open fence gate, which stops water but not mobs. The chute is " + f.drop()
                + " blocks, enough to kill a 20-health creeper on the hopper.");
        b.note("Stand in the collection room. Spawns need more than 24 blocks from every player, so stay below the platform.");
        b.note("Build in the sky or over ocean. Light or slab the ground within 128 blocks for the best rate.");
        b.note("Open each drop trapdoor after placing it. The bottom-half roof slabs keep mobs from spawning on top.");
        return b.turn(f.collect().turnsFromSouth()).build();
    }

    // ---- Spawner XP farm ----

    /** The stand is 2 blocks off the spawner column. Its feet must stay within 16 blocks of the spawner centre. */
    static double activation(int fall) {
        int kill = -2 - fall;
        double dy = 0.5 - (kill - 2);
        return Math.sqrt(dy * dy + 4);
    }

    /**
     * Relative to the spawner at (0, 0, 0). Water flows south across a 9 by 9 room on the old floor,
     * past wall signs into a trench that flows to a dry shaft at (0, 4). Mobs land on a bottom slab
     * over a hopper. The player stands 2 blocks north with eyes level with a half-block window at the
     * mobs' feet: a sword reaches through, experience orbs slide out, baby zombies and arrows do not.
     */
    static TechPlan spawner(SpawnerFarm f) {
        var b = new TechPlan.Builder(f);
        int kill = -2 - f.fall();
        if (activation(f.fall()) >= 15.75) throw new IllegalArgumentException("Kill spot outside spawner range");
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -3; y <= 3; y++) {
            if (Math.abs(x) == 5 || Math.abs(z) == 5) {
                b.set(x, y, z, SOLID, "wall");
                continue;
            }
            switch (y) {
                case -3 -> {
                    if (z == 4) b.set(x, y, z, x == 0 ? AIR : SOLID, x == 0 ? "shaft" : "trench bed");
                    else if (z == 3 && x == 0) b.set(x, y, z, SOLID, "shaft wall");
                }
                case -2 -> {
                    if (z <= 3) b.set(x, y, z, SOLID, "floor");
                    else if (x == 0) b.set(x, y, z, sign("north"), "water stop");
                    else b.set(x, y, z, water(Math.abs(x) == 4 ? 0 : 4 - Math.abs(x)), "trench water");
                }
                case -1 -> {
                    if (z == 4) b.set(x, y, z, sign("north"), "water stop");
                    else b.set(x, y, z, water(z == -4 ? 0 : z + 4), "water");
                }
                case 3 -> b.set(x, y, z, SOLID, "ceiling");
                default -> {
                    if (x != 0 || y != 0 || z != 0) b.set(x, y, z, AIR, "spawn space");
                }
            }
        }
        for (int y = kill - 2; y <= -4; y++) {
            if (y >= kill) b.set(0, y, 4, AIR, y <= kill + 1 ? "kill cell" : "shaft");
            b.set(-1, y, 4, SOLID, "shaft wall");
            b.set(1, y, 4, SOLID, "shaft wall");
            b.set(0, y, 5, SOLID, "shaft wall");
            if (y > kill + 1) b.set(0, y, 3, SOLID, "shaft wall");
        }
        b.set(0, kill - 1, 4, ROOF, "kill floor");
        b.set(0, kill - 2, 4, hopper("north"), "hopper");
        b.set(0, kill - 2, 3, chest("north"), "chest");
        // Two bottom slabs leave a half-block gap level with the mobs' feet and the player's eyes.
        b.set(0, kill - 1, 3, ROOF, "window sill");
        b.set(0, kill, 3, ROOF, "window head");
        b.set(0, kill + 1, 3, SOLID, "wall");
        for (int y = kill - 2; y <= kill + 1; y++) {
            b.set(-1, y, 3, SOLID, "wall");
            b.set(1, y, 3, SOLID, "wall");
        }
        for (int z = 1; z <= 4; z++) b.set(0, kill - 3, z, SOLID, "floor");
        for (int z = 1; z <= 2; z++) {
            b.set(0, kill, z, SOLID, "ceiling");
            for (int y = kill - 2; y <= kill - 1; y++) {
                b.set(0, y, z, AIR, z == 2 ? "stand" : "entrance");
                b.set(-1, y, z, SOLID, "wall");
                b.set(1, y, z, SOLID, "wall");
            }
        }
        b.mark("spawner", 0, 0, 0).mark("stand", 0, kill - 2, 2).mark("chest", 0, kill - 2, 3)
                .mark("kill", 0, kill, 4).mark("entrance", 0, kill - 2, 1);
        b.note("The spawner stays where it is. Its 9 by 9 spawn area becomes a dark, water-swept room with no light source.");
        b.note("Sources along the back wall flow 8 blocks to wall signs, which stop water but let mobs fall.");
        b.note("Mobs drop about " + (f.fall() + 0.5) + " blocks and land hurt. Finish them with a sword through the window for experience.");
        b.note("The stand is " + String.format(java.util.Locale.ROOT, "%.2f", activation(f.fall()))
                + " blocks from the spawner, inside its 16-block activation range. A longer drop would switch it off.");
        b.note("The window is half a block tall: orbs slide out to you, baby zombies cannot, and skeletons cannot see you.");
        b.note("Keep torches at least 15 blocks of walking from the spawner. Dig a lit tunnel from the entrance to your base.");
        return b.turn(f.facing().turnsFromSouth()).build();
    }

    // ---- Sugar cane farm ----

    /**
     * Cane on mud over hoppers, watered from a channel that also carries pushed drops to a corner hopper.
     * One observer watches the third block of the first cane and fires every piston through a dust line.
     */
    static TechPlan cane(CaneFarm f) {
        var b = new TechPlan.Builder(f);
        int n = f.length();
        for (int x = 0; x < n; x++) {
            b.set(x, -1, 0, hopper("west"), "hopper");
            b.set(x, 0, 0, MUD, "soil");
            b.set(x, 1, 0, CANE, "crop");
            b.set(x, 2, 0, AIR, "harvest");
            b.set(x, 3, 0, AIR, "growth");
            b.set(x, 0, 1, water(x == n - 1 ? 0 : n - 1 - x), "water");
            b.set(x, -1, 1, SOLID, "channel bed");
            b.set(x, 0, 2, SOLID, "channel wall");
            b.set(x, 1, 2, SOLID, "drop wall");
            b.set(x, 2, 2, SOLID, "drop wall");
            b.set(x, 1, -1, SOLID, "support");
            b.set(x, 2, -1, "minecraft:piston[extended=false,facing=south]", "piston");
            b.set(x, 3, -1, SOLID, "powered block");
            b.set(x, 4, -1, WIRE, "redstone");
        }
        b.set(n, 0, 1, SOLID, "channel wall");
        for (int y = 0; y <= 3; y++) b.set(n, y, 0, SOLID, "drop wall");
        for (int y = 1; y <= 2; y++) {
            b.set(n, y, 1, SOLID, "drop wall");
            b.set(-1, y, 2, SOLID, "drop wall");
        }
        b.set(-1, -1, 0, chest("west"), "chest");
        b.set(-1, 0, 0, hopper("down"), "hopper");
        b.set(-1, 1, 0, AIR, "clear");
        b.set(-1, 2, 0, AIR, "clear");
        b.set(-1, 3, 0, "minecraft:observer[facing=east,powered=false]", "observer");
        b.set(-1, -1, 1, hopper("north"), "hopper");
        b.set(-1, 0, 1, water(n), "water");
        b.set(-1, 0, 2, SOLID, "channel wall");
        b.set(-2, 0, 1, SOLID, "channel wall");
        b.set(-2, 2, 0, SOLID, "support");
        b.set(-2, 3, 0, WIRE, "redstone");
        b.set(-2, 4, 0, AIR, "clear");
        b.set(-2, 3, -1, SOLID, "support");
        b.set(-2, 4, -1, WIRE, "redstone");
        b.set(-1, 3, -1, SOLID, "support");
        b.set(-1, 4, -1, WIRE, "redstone");
        b.set(-2, -1, 0, AIR, "stand");
        b.set(-2, 0, 0, AIR, "stand");
        b.set(-2, 1, 0, SOLID, "ceiling");
        b.set(-2, -2, 0, SOLID, "floor");
        b.mark("chest", -1, -1, 0).mark("stand", -2, -1, 0).mark("observer", -1, 3, 0);
        b.note("Sugar cane needs the water first. Place mud, water, then cane.");
        b.note("Mud lets the hopper below reach drops that land on it. Make mud with a water bottle on dirt.");
        b.note("A hopper over the chest catches drops thrown past the first cane, and the chest still opens under it.");
        b.note("The observer watches the third block of the first cane, so a piston never retriggers it.");
        b.note("Every piston fires when the first cane reaches three blocks. Pushed drops float along the channel to the corner hopper.");
        return b.turn(f.facing().turnsFromSouth()).build();
    }

    // ---- Cobblestone generator ----

    /** Lava from the west and water from the east meet in the generator cell. The water first drops into a hole.
     * A hopper is the generator cell's floor: a fresh drop can otherwise fly into the lava beside it. */
    static TechPlan cobble(CobbleGenerator f) {
        var b = new TechPlan.Builder(f);
        b.set(0, 0, 0, SOLID, "base");
        b.set(1, 0, 0, hopper("north"), "collector");
        b.set(1, 0, -1, chest("north"), "storage");
        b.set(1, 0, -2, SOLID, "floor");
        b.set(2, 0, 0, water(8), "water hole");
        b.set(3, 0, 0, SOLID, "base");
        b.set(2, -1, 0, SOLID, "base");
        b.set(2, 0, -1, SOLID, "base");
        b.set(2, 0, 1, SOLID, "base");
        b.set(-1, 1, 0, SOLID, "wall");
        b.set(0, 1, 0, lava(0), "lava");
        b.set(1, 1, 0, AIR, "generator");
        b.set(2, 1, 0, water(1), "water");
        b.set(3, 1, 0, water(0), "water");
        b.set(4, 1, 0, SOLID, "wall");
        for (int x = 0; x <= 3; x++) {
            b.set(x, 1, 1, SOLID, "wall");
            if (x != 1) b.set(x, 1, -1, SOLID, "wall");
        }
        b.set(1, 1, -1, AIR, "chest clearance");
        b.set(1, 2, -1, AIR, "sight line");
        b.set(1, 1, -2, AIR, "stand");
        b.set(1, 2, -2, AIR, "stand");
        b.set(0, 2, 0, AIR, "pour");
        b.set(1, 2, 0, AIR, "sight line");
        b.set(2, 2, 0, AIR, "clear");
        b.set(3, 2, 0, AIR, "pour");
        b.mark("stand", 1, 1, -2).mark("generator", 1, 1, 0).mark("chest", 1, 0, -1).mark("collect", 1, 0, 0);
        b.note("Pour the lava and water last. Flowing lava touching water becomes cobblestone in the generator cell.");
        b.note("The water falls into the hole first, so it never spreads into the generator cell.");
        b.note("Mine from the stand, two blocks back. The lava source stays a source because no water ever touches it.");
        b.note("The hopper under the generator cell takes each drop on the next tick and fills the chest the miner stands behind.");
        return b.turn(f.facing().turnsFromSouth()).build();
    }
}
