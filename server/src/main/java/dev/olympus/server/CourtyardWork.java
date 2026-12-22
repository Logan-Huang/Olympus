package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** One builder walks the whole approach before spending materials. Only active civilization work invokes this. */
final class CourtyardWork {
    private ProjectJournal.Entry newest;
    private Courtyard route;
    private boolean assigned;
    private int preferForemanUntil;
    private final PorchGardener gardener = new PorchGardener();
    private final FrontDetail facade = new FrontDetail();

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        var connection = link(agent, p, tasks, settlement);
        if (connection != null) return connection;
        var trim = facade.plan(agent, p, tasks, settlement);
        return trim != null ? trim : gardener.plan(p, tasks, settlement);
    }

    private Civilization.Decision link(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        var homes = settlement.completed();
        if (homes.size() < 2 || settlement.pending() > 0 || p.level() != p.level().getServer().overworld()) return null;
        if (newest != homes.getFirst()) {
            newest = homes.getFirst();
            route = Courtyard.from(homes);
            assigned = false;
            preferForemanUntil = p.level().getServer().getTickCount() + 120;
        }
        if (route == null || assigned || !Farm.ready(p) || !p.onGround()) return null;
        // The foreman often stands on the first threshold, making it inaccessible to the roofers.
        if (!newest.workers().getFirst().equals(agent.alias())
                && p.level().getServer().getTickCount() < preferForemanUntil) return null;
        var first = pos(route.first().feet());
        if (tasks.claims().inYard(first) || p.blockPosition().distSqr(first) > 24 * 24) return null;
        if (Cultivate.tool(p, false, route.path().size()) < 0) {
            if (!newest.workers().contains(agent.alias()) || p.getInventory().getFreeSlot() < 0) return null;
            int boards = MenuActions.inventory(p).stream().filter(s -> HouseEnvelope.family(s.id(), "_planks"))
                    .mapToInt(CraftPlan.Stack::count).sum();
            if (boards < (p.getInventory().countItem(Items.STICK) >= 2 ? 1 : 3)
                    && CraftPlan.prepare("planks", 1, 2, MenuActions.inventory(p)).isEmpty()) return null;
        }
        assigned = true;
        return new Civilization.Decision(new Civilization.Goal("Connect the two entrances",
                List.of("Walk the courtyard", "Lay a path", "Light the edges if supplied"), 0,
                route.path().size() + " steps between the doors", ""), new Link(tasks, route));
    }

    private static BlockPos pos(Courtyard.Tile tile) { return new BlockPos(tile.x(), tile.y(), tile.z()); }

    private static final class Link extends JobSteps {
        private final Tasks tasks;
        private final Courtyard route;
        private final int length;
        private int walked;
        private int missing;
        private int laid;
        private int edge;
        private int piece;
        private boolean standing;
        private int approach;
        private boolean approaching;
        private boolean detour;
        private int traffic;
        private boolean yieldLane;
        private boolean crafting;
        private boolean milled;
        private String stone;
        private final Courtyard.Edge[] selected = new Courtyard.Edge[2];

        Link(Tasks tasks, Courtyard route) {
            this.tasks = tasks;
            this.route = route;
            length = route.path().size();
        }

        @Override public String skillName() { return "road"; }

        @Override String name() {
            return walked < length ? "surveying courtyard " + walked + "/" + length
                    : laid < length ? "connecting entrances " + laid + "/" + length : "lighting courtyard " + edge;
        }

        private boolean permitted(EntityPlayerMPFake p, BlockPos target) {
            return !tasks.claims().inYard(target) && !tasks.claims().building(target) && Protection.permits(p, target);
        }

        private boolean air(EntityPlayerMPFake p, BlockPos cell) {
            if (!permitted(p, cell)) return false;
            var hit = Sight.ray(p, Vec3.atCenterOf(cell));
            return hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(cell).isAir();
        }

        private boolean soil(EntityPlayerMPFake p, BlockPos feet, boolean allowPath) {
            var floor = feet.below();
            if (!air(p, feet) || !air(p, feet.above()) || !permitted(p, floor)) return false;
            var hit = Sight.ray(p, Vec3.atCenterOf(floor).add(0, 0.4, 0));
            if (!Sight.hits(hit, floor) || hit.getDirection() != Direction.UP) return false;
            var block = p.level().getBlockState(floor);
            return block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.DIRT) || allowPath && block.is(Blocks.DIRT_PATH);
        }

        private boolean available(EntityPlayerMPFake p, Courtyard.Edge ledge) {
            return soil(p, pos(ledge.outer()), false) && soil(p, pos(ledge.inner()), false);
        }

        // A garden or a workstation can occupy one shoulder of the entrance.
        // Keep the other end's light by trying the opposite side or a closer pair.
        private Courtyard.Edge chooseEdge(EntityPlayerMPFake p, int end) {
            var center = route.path().get(end == 0 ? 0 : length - 1);
            var inner = route.edges().get(end).inner();
            int dx = Integer.signum(inner.x() - center.x()), dz = Integer.signum(inner.z() - center.z());
            for (int reach : new int[]{3, -3, 2, -2}) {
                int far = reach + Integer.signum(reach);
                var ledge = new Courtyard.Edge(
                        new Courtyard.Tile(center.x() + dx * reach, center.y(), center.z() + dz * reach),
                        new Courtyard.Tile(center.x() + dx * far, center.y(), center.z() + dz * far));
                if (available(p, ledge)) return ledge;
            }
            return null;
        }

        private String edging(EntityPlayerMPFake p) {
            if (route.edges().isEmpty()) return null;
            var inventory = MenuActions.inventory(p);
            if (inventory.stream().filter(s -> s.id().equals("torch")).mapToInt(CraftPlan.Stack::count).sum() < 2)
                return null;
            for (String material : List.of("cobblestone", "cobbled_deepslate")) {
                if (inventory.stream().filter(s -> s.id().equals(material)).mapToInt(CraftPlan.Stack::count).sum() >= 12)
                    return material;
            }
            return null;
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            if (!failed.obstructed() || !Farm.ready(p)) return false;
            standing = false;
            if (walked == 0 && ++approach <= 3) {
                detour = true;
                return true;
            }
            // A worker carrying supplies can briefly occupy the next tile. Retry only the walk.
            if (++traffic > 4) return false;
            approaching = false;
            yieldLane = true;
            return true;
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!Farm.ready(p)) return fail("unsafe approach");
            if (!p.onGround()) return new BuildRow.Settle();
            if (yieldLane) {
                yieldLane = false;
                return new Skill() {
                    private int ticks;
                    @Override public Outcome tick(EntityPlayerMPFake player) {
                        if (!Farm.ready(player)) return Outcome.FAILED;
                        return ++ticks >= 20 ? Outcome.SUCCESS : Outcome.RUNNING;
                    }
                    @Override public String detail() { return "waiting for the path to clear"; }
                    @Override public void stop(EntityPlayerMPFake player) {}
                };
            }
            if (detour) {
                detour = false;
                approaching = true;
                return new Walk(pos(route.path().get(approach)), 0.5);
            }
            if (walked < length) {
                var feet = pos(route.path().get(walked));
                if (!standing) return new Walk(feet, 0.22);
                if (!soil(p, feet, true)) return fail("courtyard blocked at " + feet.toShortString());
                if (walked == 0 || walked == length - 1) {
                    var door = walked == 0 ? route.first() : route.last();
                    if (!DoorCheck.visibleEntrance(p, pos(door.feet()), door.item())) return fail("entrance changed");
                    if (walked == 0) stone = edging(p);
                    if (stone != null) {
                        int end = walked == 0 ? 0 : 1;
                        selected[end] = chooseEdge(p, end);
                        if (selected[end] == null) stone = null;
                    }
                }
                if (!p.level().getBlockState(feet.below()).is(Blocks.DIRT_PATH)) missing++;
                if (++walked < length) return new Walk(pos(route.path().get(walked)), 0.22);
                if (missing == 0) return null;
            }
            if (laid < length) {
                if (missing > 0 && Cultivate.tool(p, false, missing) < 0) {
                    if (crafting) return fail("shovel unavailable");
                    boolean sticks = p.getInventory().countItem(Items.STICK) < 2;
                    if (!milled && MenuActions.inventory(p).stream().filter(s -> HouseEnvelope.family(s.id(), "_planks"))
                            .mapToInt(CraftPlan.Stack::count).sum() < (sticks ? 3 : 1)) {
                        milled = true;
                        return tasks.craft("planks", 1);
                    }
                    if (sticks) return tasks.craft("sticks", 1);
                    crafting = true;
                    standing = false;
                    return tasks.craft("wooden_shovel", 1);
                }
                var feet = pos(route.path().get(length - laid - 1));
                if (!standing) return new Walk(feet, 0.22);
                if (!soil(p, feet, true)) return fail("courtyard changed");
                if (!p.level().getBlockState(feet.below()).is(Blocks.DIRT_PATH)) missing--;
                return new Cultivate(tasks.claims(), feet.below(), false);
            }
            if (stone != null && edge < route.edges().size()) {
                var ledge = selected[edge];
                if (!standing) return new Walk(pos(route.path().get(edge == 0 ? 0 : length - 1)), 0.22);
                if (piece == 0 && !available(p, ledge)) return null;
                var target = switch (piece) {
                    case 0 -> pos(ledge.outer());
                    case 1 -> pos(ledge.outer()).above();
                    default -> pos(ledge.inner());
                };
                if (!air(p, target) || Place.support(p, target, true) == null) return null;
                return tasks.place(piece == 1 ? "torch" : stone, target);
            }
            return null;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof Walk) {
                standing = !approaching;
                approaching = false;
            }
            if (child instanceof Cultivate) {
                standing = false;
                laid++;
            }
            if (child instanceof Place && ++piece == 3) {
                edge++;
                piece = 0;
                standing = false;
            }
        }
    }
}
