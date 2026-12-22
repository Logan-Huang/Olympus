package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Plan one requested milestone from ordinary carried items and nearby, visible opportunities. */
final class Progression extends JobSteps {
    private final String id;
    private final Tasks tasks;
    private int ticks;
    private Skill launched;
    private int stage;
    private boolean equipped;
    private String progress;
    private BlockPos lastFurnace;
    private Item material;
    private int before;
    private int wait;
    private BlockPos harvested;

    private Progression(String id, Tasks tasks) {
        this.id = id;
        this.tasks = tasks;
        progress = id.replace('_', ' ');
    }

    static Skill plan(String id, Tasks tasks, EntityPlayerMPFake p) {
        return switch (id) {
            case "barter", "netherite", "mending", "trading_hall", "beacon" -> new Progression(id, tasks);
            default -> throw new IllegalArgumentException("Unknown progression order");
        };
    }

    static int count(EntityPlayerMPFake p, Item item) {
        return p.getInventory().getNonEquipmentItems().stream()
                .filter(s -> s.is(item) && s.getComponentsPatch().isEmpty()).mapToInt(s -> s.getCount()).sum();
    }

    static int score(String id, EntityPlayerMPFake p) {
        int gold = count(p, Items.GOLD_INGOT) + count(p, Items.GOLD_NUGGET) / 9 + count(p, Items.RAW_GOLD);
        return switch (id) {
            case "barter" -> (PiglinAi.isWearingSafeArmor(p) ? 60 : 0) + (gold > 0 ? 40 : 0);
            case "netherite" -> count(p, Items.NETHERITE_INGOT) > 0 ? 100 :
                    15 * Math.min(4, count(p, Items.NETHERITE_SCRAP) + count(p, Items.ANCIENT_DEBRIS))
                            + 10 * Math.min(4, gold);
            case "beacon" -> count(p, Items.BEACON) > 0 ? 100 : Math.min(1, count(p, Items.NETHER_STAR)) * 60
                    + Math.min(3, count(p, Items.OBSIDIAN)) * 10 + Math.min(5, count(p, Items.GLASS)) * 2;
            case "mending" -> Math.min(64, count(p, Items.EMERALD)) + Math.min(1, count(p, Items.BOOK)) * 21
                    + Math.min(1, count(p, Items.LECTERN)) * 15;
            case "trading_hall" -> Math.min(2, count(p, Items.LECTERN)) * 30 + Math.min(2, count(p, Items.TORCH)) * 4
                    + Math.min(16, GuildHall.boards(p)) * 2;
            default -> 0;
        };
    }

    @Override public String skillName() { return id; }
    @Override public int step() { return launched == null ? stage : launched.step(); }
    @Override String name() { return progress; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 5400) { fail("order timed out"); return Outcome.FAILED; }
        if (wait > 0) { wait--; return Outcome.RUNNING; }
        return super.tick(p);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (launched != null) return null;
        if (!Farm.ready(p) || !p.onGround()) return fail("need safe footing and a free hand");
        if (material != null) {
            if (count(p, material) <= before) {
                if (harvested == null) return fail("pickup not confirmed");
                var pos = harvested;
                harvested = null;
                if (!new NavigationTerrain(p).at(new NavigationRoute.Cell(pos.getX(), pos.getZ())).usable())
                    return fail("no safe approach to drop");
                return new Walk(pos.atY(p.getBlockY()), 0.6);
            }
            material = null;
        }
        return switch (id) {
            case "barter" -> {
                if (!PiglinAi.isWearingSafeArmor(p)) {
                    if (equipped || count(p, Items.GOLDEN_BOOTS) + count(p, Items.GOLDEN_LEGGINGS)
                            + count(p, Items.GOLDEN_CHESTPLATE) + count(p, Items.GOLDEN_HELMET) == 0)
                        yield fail("need a piece of gold armor equipped");
                    equipped = true;
                    yield new Equipment();
                }
                stage = 1;
                if (count(p, Items.GOLD_INGOT) == 0) yield gold(p, 1);
                yield launched = new PiglinBarter(tasks.claims());
            }
            case "netherite" -> {
                if (count(p, Items.NETHERITE_INGOT) > 0) {
                    progress = "holding a netherite ingot";
                    yield null;
                }
                int scrap = 4 - count(p, Items.NETHERITE_SCRAP);
                if (scrap > count(p, Items.ANCIENT_DEBRIS) && p.level().dimension() == net.minecraft.world.level.Level.NETHER
                        && p.getBlockY() >= 8 && p.getBlockY() <= 23) {
                    // Debris lies among lava. A carried fire-resistance bottle goes down first (ADR 0030).
                    var drink = Potions.prepare(p, Potions.Purpose.FIRE);
                    if (drink != null) yield drink;
                    yield new NetherMine(tasks.claims(), p.blockPosition(), scrap);
                }
                if (scrap > count(p, Items.ANCIENT_DEBRIS))
                    yield mine(p, Items.ANCIENT_DEBRIS, "need " + (scrap - count(p, Items.ANCIENT_DEBRIS))
                            + " exposed ancient debris and a diamond or netherite pick");
                stage = 1;
                if (count(p, Items.GOLD_INGOT) < 4) yield gold(p, 4);
                if (scrap > 0) yield heat(p, "netherite_scrap", scrap);
                stage = 2;
                yield tasks.craft("netherite_ingot", 1);
            }
            case "beacon" -> {
                if (count(p, Items.BEACON) > 0) {
                    progress = "holding a beacon";
                    yield null;
                }
                if (count(p, Items.NETHER_STAR) == 0) yield fail("need a Nether star from a defeated Wither");
                if (count(p, Items.OBSIDIAN) < 3) yield fail("need three obsidian blocks");
                stage = 1;
                int glass = 5 - count(p, Items.GLASS);
                if (glass > count(p, Items.SAND) + count(p, Items.RED_SAND))
                    yield mine(p, Items.SAND, "need five glass or exposed sand for smelting");
                if (glass > 0) yield heat(p, "glass", glass);
                stage = 2;
                yield tasks.craft("beacon", 1);
            }
            case "mending" -> launched = new MendingTrade(tasks);
            case "trading_hall" -> {
                if (count(p, Items.LECTERN) < 2) yield new LectureSupplies(tasks, 2, false);
                yield launched = new GuildHall(tasks);
            }
            default -> fail("unsupported milestone");
        };
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Excavate) wait = 14;
        if (child == launched) progress = child.detail();
    }

    private Skill gold(EntityPlayerMPFake p, int total) {
        int need = total - count(p, Items.GOLD_INGOT);
        int batches = Math.min(need, count(p, Items.GOLD_NUGGET) / 9);
        if (batches > 0) return tasks.craft("gold_ingot", batches);
        if (count(p, Items.RAW_GOLD) >= need) return heat(p, "gold_ingot", need);
        return mine(p, Items.RAW_GOLD, "need " + need + " gold ingot(s), nuggets or exposed gold ore");
    }

    private Skill heat(EntityPlayerMPFake p, String recipe, int times) {
        var furnace = Workshop.visible(p, Blocks.FURNACE);
        if (furnace == null) {
            if (count(p, Items.FURNACE) == 0 && CraftPlan.prepare("furnace", 1, 3, MenuActions.inventory(p)).isEmpty())
                return fail("need a nearby furnace or eight cobblestone");
            if (count(p, Items.FURNACE) == 0) return tasks.craft("furnace", 1);
            for (var dir : Direction.Plane.HORIZONTAL) {
                var pos = p.blockPosition().relative(dir);
                if (open(tasks, p, pos)) return tasks.place("furnace", pos);
            }
            return fail("no clear spot for a furnace");
        }
        // A second recipe must not touch an in-use furnace. Let our own visible fuel burn out first.
        if (furnace.equals(lastFurnace) && p.level().getBlockState(furnace)
                .getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT))
            return new Cooldown(furnace);
        lastFurnace = furnace;
        return tasks.smelt(recipe, times, furnace);
    }

    static boolean open(Tasks tasks, EntityPlayerMPFake p, BlockPos pos) {
        return !tasks.claims().building(pos) && !tasks.claims().inYard(pos) && Protection.permits(p, pos)
                && Place.support(p, pos, true) != null && p.level().getBlockState(pos).isAir() && !Place.occupied(p, pos);
    }

    private Skill mine(EntityPlayerMPFake p, Item desired, String reason) {
        if (p.getInventory().getFreeSlot() < 0) return fail("need space for drops");
        for (var dir : Direction.Plane.HORIZONTAL) for (int step = 1; step <= 2; step++) {
            for (int y : new int[]{1, 0}) {
                var pos = p.blockPosition().relative(dir, step).above(y);
                if (!Protection.permits(p, pos) || tasks.claims().building(pos) || tasks.claims().inYard(pos)
                        || !Sight.sees(p, pos)) continue;
                var state = p.level().getBlockState(pos);
                boolean debris = desired == Items.ANCIENT_DEBRIS && state.is(Blocks.ANCIENT_DEBRIS);
                boolean gold = desired == Items.RAW_GOLD && (state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE));
                if (!debris && !gold && !(desired == Items.SAND && state.is(Blocks.SAND))) continue;
                if ((debris || gold) && Excavate.pick(p, state) < 0) continue;
                material = desired;
                before = count(p, desired);
                harvested = pos;
                return debris ? Excavate.debris(tasks.claims(), pos, state)
                        : new Excavate(tasks.claims(), pos, state, Vec3.atCenterOf(pos));
            }
        }
        return fail(reason);
    }

    private record Cooldown(BlockPos pos) implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!Farm.ready(p) || !Protection.permits(p, pos) || !Sight.sees(p, pos)) return Outcome.FAILED;
            var state = p.level().getBlockState(pos);
            if (!state.is(Blocks.FURNACE)) return Outcome.FAILED;
            return state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)
                    ? Outcome.RUNNING : Outcome.SUCCESS;
        }
        @Override public String detail() { return "waiting for the furnace to cool"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
