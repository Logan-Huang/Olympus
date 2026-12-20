package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.MachineLayout.Action;
import dev.olympus.server.MachineLayout.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** A single, explicitly requested module. No calls from unattended routines. */
final class Engineering extends JobSteps {
    enum Plan {
        REDSTONE("auto-smelter", MachineLayout.smelter()),
        MOB_FARM("mob farm", MachineLayout.collector(false)),
        GOLD_FARM("gold farm", MachineLayout.collector(true));

        final String title;
        final MachineLayout layout;
        final Map<String, Integer> materials;

        Plan(String title, MachineLayout layout) {
            this.title = title;
            this.layout = layout;
            this.materials = layout.stock();
        }
    }

    private final Plan plan;
    private final Claims claims;
    private final Map<BlockPos, net.minecraft.world.level.block.entity.BlockEntity> installed = new HashMap<>();
    private Site site;
    private Skill assembly;
    private int index;
    private int placed;
    private boolean tested;

    private Engineering(Tasks tasks, Plan plan) {
        this.plan = plan;
        claims = tasks.claims();
    }

    static Skill create(Tasks tasks, Plan plan) { return new Engineering(tasks, plan); }

    static int score(EntityPlayerMPFake player, Plan plan) {
        var stock = stock(player);
        int covered = 0;
        for (var material : plan.materials.entrySet()) {
            if (stock.getOrDefault(material.getKey(), 0) >= material.getValue()) covered++;
        }
        int max = plan == Plan.GOLD_FARM && player.level().dimension() != Level.NETHER ? 95 : 100;
        if (covered < plan.materials.size()
                && MachineParts.prepare(plan.materials, MenuActions.inventory(player)).isPresent()) return max - 4;
        return max * covered / plan.materials.size();
    }

    private static Map<String, Integer> stock(EntityPlayerMPFake player) {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key.getNamespace().equals("minecraft")) counts.merge(key.getPath(), stack.getCount(), Integer::sum);
        }
        return counts;
    }

    @Override String name() {
        if (done()) return "Built " + plan.title + " at " + site.origin.toShortString() + " (" + placed
                + " placements)" + (plan == Plan.REDSTONE ? ". Lamp tested. Feed from above, fuel from the side."
                : ". Keep off the ramp. The barrel is under the rear fence.");
        if (site == null || index == 0) return "Preparing " + plan.title;
        String stage = plan == Plan.REDSTONE ? (step() == 1 ? "Wiring output signal" : "Installing furnace")
                : step() == 1 ? "Installing collector" : "Building lure";
        return stage + " · " + placed + " placed";
    }

    @Override public String skillName() { return plan.name().toLowerCase(java.util.Locale.ROOT); }

    @Override public int step() {
        if (index == 0) return 0;
        int switchAt = switch (plan) {
            case REDSTONE -> 4;
            case GOLD_FARM -> 4;
            case MOB_FARM -> 2;
        };
        return placed < switchAt ? 1 : 2;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!safe(p)) return fail("need safe footing and a free hand");
        if (site == null) {
            var counts = stock(p);
            var missing = new java.util.StringJoiner(", ");
            plan.materials.forEach((item, amount) -> {
                int deficit = amount - counts.getOrDefault(item, 0);
                if (deficit > 0) missing.add(deficit + " " + item.replace('_', ' '));
            });
            if (missing.length() > 0) {
                var batches = MachineParts.prepare(plan.materials, MenuActions.inventory(p));
                if (batches.isEmpty()) return fail("need " + missing);
                var table = Workshop.visible(p, Blocks.CRAFTING_TABLE);
                if (table == null || p.getEyePosition().distanceTo(Vec3.atCenterOf(table)) > 4.3)
                    return fail("need a visible workbench within three blocks to make parts");
                assembly = new AtBlock(claims, table, new MachineAssembly(table, batches.get()));
            }
            if (plan == Plan.GOLD_FARM && p.getInventory().getFreeSlot() < 0) return fail("need space for soil");
            if (plan != Plan.REDSTONE && !p.level().getGameRules().get(GameRules.MOB_GRIEFING))
                return fail("egg lure requires mob griefing");
            site = new Site(p);
            return site;
        }
        if (assembly != null) {
            var parts = assembly;
            assembly = null;
            return parts;
        }
        if (index == 0) {
            var stock = stock(p);
            if (plan.materials.entrySet().stream().anyMatch(e -> stock.getOrDefault(e.getKey(), 0) < e.getValue()))
                return fail("component stock changed");
        }
        if (index == plan.layout.steps().size()) return null;
        if (!tested && plan == Plan.REDSTONE && installed.containsKey(site.origin)) {
            tested = true;
            return new SignalCheck(site.origin, site.origin.relative(site.east, 3), installed.get(site.origin));
        }
        var step = plan.layout.steps().get(index++);
        var target = site.at(step);
        if (!free(p, target)) return fail("site now reserved or protected");
        if (step.action() == Action.WALK) return new Walk(target, 0.2);
        if (step.action() == Action.CUT) {
            var point = Vec3.atBottomCenterOf(target).add(0, 0.99, 0);
            if (!Sight.hits(Sight.ray(p, point), target)) return fail("collector footing hidden");
            var state = p.level().getBlockState(target);
            if (!cuttable(p, state)) return fail("collector footing changed");
            return p.level().dimension() == Level.NETHER
                    ? Excavate.forCollector(claims, target, state, point)
                    : new Excavate(claims, target, state, point);
        }
        if (!claims.acquire(p, target, this)) return fail("site now claimed");
        if (plan != Plan.REDSTONE && occupied(p, site.origin)) return fail("someone entered the work area");
        return new MachineClick(step, target, site.east, site.south, site.origin, installed);
    }

    private static boolean occupied(EntityPlayerMPFake p, BlockPos center) {
        return !p.level().getEntities(p, new AABB(center).inflate(2, 3, 2),
                e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator()).isEmpty();
    }

    private boolean free(EntityPlayerMPFake p, BlockPos pos) {
        return Protection.permits(p, pos) && (p.level().dimension() != Level.OVERWORLD
                || !claims.inYard(pos) && !claims.building(pos));
    }

    private static boolean cuttable(EntityPlayerMPFake p, BlockState state) {
        if (p.level().dimension() == Level.NETHER)
            return (state.is(Blocks.NETHERRACK) || state.is(Blocks.BLACKSTONE)) && Excavate.pick(p, state) >= 0;
        return p.level().dimension() == Level.OVERWORLD && (Excavate.soil(state)
                || state.is(Blocks.STONE) && Excavate.pick(p, state) >= 0);
    }

    static boolean safe(EntityPlayerMPFake p) {
        return MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu
                && !p.isInLiquid() && !p.isPassenger() && !p.isOnFire() && p.getHealth() > 6
                && p.getFoodData().getFoodLevel() > 0;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof MachineClick && plan.layout.steps().get(index - 1).action() == Action.PLACE) placed++;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        super.stop(player);
        claims.release(this);
    }

    /** Inspect visible material and air only. Try four bearings without changing the terrain. */
    private final class Site implements Skill {
        private final BlockPos here;
        private final List<Step> survey;
        private int wind;
        private int cursor;
        private int scan;
        private boolean portal;
        private Direction east;
        private Direction south;
        private BlockPos origin;
        private String detail = "checking clear ground";

        Site(EntityPlayerMPFake p) {
            here = p.blockPosition();
            var columns = new LinkedHashSet<Step>();
            for (var s : plan.layout.steps()) columns.add(new Step(Action.WALK, s.x(), 0, s.z(), ""));
            if (plan != Plan.REDSTONE) for (int x = -4; x <= 1; x++) {
                for (int z = -1; z <= 2; z++) columns.add(new Step(Action.WALK, x, 0, z, ""));
            }
            survey = List.copyOf(columns);
            orient();
        }

        private void orient() {
            east = List.of(Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH).get(wind);
            south = east.getClockWise();
            var start = plan.layout.steps().getFirst();
            origin = here.relative(east, -start.x()).relative(south, -start.z());
        }

        private BlockPos at(Step s) {
            return origin.relative(east, s.x()).relative(south, s.z()).above(s.y());
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!safe(p) || !p.onGround() || !here.equals(p.blockPosition())) return reject("surveyor moved");
            if (plan == Plan.GOLD_FARM && p.level().dimension() != Level.NETHER && !portal) {
                detail = "looking for a lit Nether portal";
                // The portal has no ordinary collision crosshair. Require a clear ray to its surface.
                for (int n = 0; n < 16 && scan < 29 * 29; n++) {
                    int dx = scan % 29 - 14, dz = scan / 29 - 14;
                    scan++;
                    if (dx * dx + dz * dz > 14 * 14) continue;
                    var pos = here.offset(dx, 1, dz);
                    var hit = Sight.ray(p, Vec3.atCenterOf(pos));
                    if (hit != null && (hit.getType() == HitResult.Type.MISS || Sight.hits(hit, pos))
                            && p.level().getBlockState(pos).is(Blocks.NETHER_PORTAL)) {
                        portal = true;
                        break;
                    }
                }
                if (!portal && scan >= 29 * 29) return reject("need a visible lit portal within 14 blocks or a Nether site");
                return Outcome.RUNNING;
            }
            detail = "checking clear ground";
            for (int i = 0; i < 4 && cursor < survey.size(); i++) {
                if (!column(p, survey.get(cursor++))) {
                    if (++wind >= 4) return reject("need clear level ground"
                            + (plan == Plan.GOLD_FARM ? " and soil or mineable rock with a pickaxe" : ""));
                    cursor = 0;
                    orient();
                    return Outcome.RUNNING;
                }
            }
            if (cursor < survey.size()) return Outcome.RUNNING;
            if (plan != Plan.REDSTONE && occupied(p, origin)) return reject("someone is in the work area");
            for (var s : plan.layout.steps()) {
                if (s.y() >= 0 && !claims.acquire(p, at(s), Engineering.this)) return reject("site already claimed");
            }
            return Outcome.SUCCESS;
        }

        private boolean column(EntityPlayerMPFake p, Step s) {
            var pos = at(s);
            var floor = pos.below();
            if (!free(p, floor)) return false;
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, -0.01, 0));
            if (!Sight.hits(hit, floor) || hit.getDirection() != Direction.UP) return false;
            var state = p.level().getBlockState(floor);
            if (!Excavate.soil(state) && !state.is(Blocks.STONE) && !state.is(Blocks.DEEPSLATE)
                    && !state.is(Blocks.NETHERRACK) && !state.is(Blocks.BLACKSTONE)
                    && !state.is(Blocks.GRAVEL) && !state.is(Blocks.SAND)) return false;
            if (plan == Plan.GOLD_FARM && s.x() == 0 && (s.z() == 0 || s.z() == -1)
                    && !cuttable(p, state)) return false;
            int height = plan != Plan.REDSTONE && s.x() == 1 && s.z() == 0 ? 5 : 4;
            for (int y = 0; y < height; y++) {
                var cell = pos.above(y);
                if (!free(p, cell)) return false;
                var ray = Sight.ray(p, Vec3.atCenterOf(cell));
                if (ray == null || ray.getType() != HitResult.Type.MISS || !p.level().getBlockState(cell).isAir())
                    return false;
            }
            return true;
        }

        private Outcome reject(String why) { detail = why; return Outcome.FAILED; }
        @Override public String detail() { return detail; }
        @Override public void stop(EntityPlayerMPFake player) {}
    }
}
