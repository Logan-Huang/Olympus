package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Climb back onto a paid corner from the surveyed aisle. Leave pre-existing ladders intact. */
final class GalleryAccess extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final GalleryFrame frame;
    private final Consumer<Blueprint.Block> verify;
    private final List<Blueprint.Block> posts;
    private final Map<BlockPos, BlockState> own = new HashMap<>();
    private final Map<Integer, String> added = new HashMap<>();
    private final Direction backing;
    private final BlockPos foot;
    private int stage, post, rung = 2;
    private Blueprint.Block pending;
    private BlockPos placing;
    // Without a gallery frame, the item of each placed cell. Null for a cell nobody has placed.
    private final Function<Blueprint.Block, String> built;
    private final BlockPos origin;
    private int fitting, trims;

    GalleryAccess(Tasks tasks, BuildLayout layout, GalleryFrame frame, BlockPos origin, int side,
                  Consumer<Blueprint.Block> verify) {
        this(tasks, layout, frame, b -> frame.paid(b) ? b.item() : null, origin, side, verify);
    }

    /** The same way back up for any other house whose walls stand already. */
    GalleryAccess(Tasks tasks, BuildLayout layout, Function<Blueprint.Block, String> built, BlockPos origin, int side,
                  Consumer<Blueprint.Block> verify, GalleryAccess earlier) {
        this(tasks, layout, null, built, origin, side, verify);
        if (earlier != null) own.putAll(earlier.own);
    }

    private GalleryAccess(Tasks tasks, BuildLayout layout, GalleryFrame frame, Function<Blueprint.Block, String> built,
                          BlockPos origin, int side, Consumer<Blueprint.Block> verify) {
        this.tasks = tasks;
        this.layout = layout;
        this.frame = frame;
        this.built = built;
        this.origin = origin;
        this.verify = verify;
        int x = layout.columns(side).getLast();
        foot = SiteSurvey.at(origin, layout, x, 0, -1);
        var corner = SiteSurvey.at(origin, layout, x, 0, 0);
        backing = Direction.getApproximateNearest(corner.getX() - foot.getX(), 0, corner.getZ() - foot.getZ());
        posts = layout.lower(x, Set.of()).stream().filter(b -> b.z() == 0).toList();
    }

    BlockPos exit() { return foot.relative(backing.getOpposite()); }
    @Override String name() { return "returning to the unfinished roof"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!GalleryFrame.ladderBacking(posts) || built.apply(posts.getFirst()) == null)
            return fail("no paid corner post");
        if (frame == null && fitting < 4) {
            // A gallery crew brings its ladder. Anyone else makes one out of the roof boards at the yard bench.
            int missing = 0;
            for (int y = 0; y < 3; y++) if (!attached(p.level().getBlockState(foot.above(y)))) missing++;
            if (p.getInventory().countItem(Items.LADDER) >= missing) fitting = 4;
            else switch (fitting++) {
                case 0: return new WorkYard(tasks, origin, layout, 0.28, true);
                case 1:
                    int sticks = p.getInventory().countItem(Items.STICK);
                    int bundles = (10 - sticks) / 4;
                    String boards = layout.wood() + "_planks";
                    // A named palette has no spare boards of the roof's own wood. The door's wood is in every kit.
                    if (sticks < 7 && layout.lockedWood() && MenuActions.inventory(p).stream()
                            .filter(s -> s.id().equals(boards)).mapToInt(CraftPlan.Stack::count).sum() >= 2 * bundles)
                        return tasks.craft(new FrameKit.Batch("sticks", "stick", bundles, Map.of(), boards));
                    if (sticks < 7) return tasks.craft("sticks", bundles);
                    fitting++;
                case 2: return tasks.craft("ladder", 1);
                default: return fail("no ladder to get back on the walls");
            }
        }
        if (stage == 0) {
            stage++;
            return new Walk(exit(), 0.18);
        }
        if (stage == 1) {
            while (post < 3) {
                var b = posts.get(post++);
                if (built.apply(b) != null) continue;
                String item = layout.lockedWood() ? b.item() : HouseTimber.choose(b, MenuActions.inventory(p));
                if (item == null) return fail("missing corner timber");
                pending = new Blueprint.Block(b.x(), b.y(), b.z(), item, b.role());
                return tasks.place(item, foot.relative(backing).above(b.y())).timber(false);
            }
            stage++;
        }
        if (stage == 2) {
            while (rung >= 0) {
                int y = rung--;
                var target = foot.above(y);
                var wall = target.relative(backing);
                if (!Protection.permits(p, target) || !Protection.permits(p, wall) || tasks.claims().building(target)
                        || !tasks.claims().inYard(target)) return fail("ladder access protected");
                var ray = Sight.ray(p, Vec3.atCenterOf(wall));
                if (Sight.hits(ray, target) && attached(p.level().getBlockState(target))) continue;
                // Grass grows back or was never cut beside the wall. The ladder needs its cell.
                var tuft = tuft(p, target);
                if (tuft == null && ray != null && ray.getType() == HitResult.Type.BLOCK) tuft = tuft(p, ray.getBlockPos());
                if (tuft != null && trims++ < 6) {
                    rung = y;
                    return tuft;
                }
                if (!Sight.hits(ray, wall) || !p.level().getBlockState(target).isAir()) return fail("ladder access obstructed");
                var support = p.level().getBlockState(wall);
                if (!BuiltInRegistries.BLOCK.getKey(support.getBlock()).getPath().equals(added.containsKey(y) ? added.get(y) : built.apply(posts.get(y)))
                        || !support.isFaceSturdy(p.level(),wall,backing.getOpposite())
                        || posts.get(y).role() == Blueprint.Role.POST
                        && support.getOptionalValue(BlockStateProperties.AXIS).orElse(null) != Direction.Axis.Y)
                    return fail("corner changed");
                placing = target;
                return tasks.place("ladder", target).ladder(backing);
            }
            stage++;
            return new LadderAccess.Climb(foot, backing, 3);
        }
        return null;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (!(child instanceof Place)) return;
        if (pending != null) {
            var actual = layout.world(pending);
            if (frame != null) frame.verify(posts.get(pending.y()), actual);
            verify.accept(actual);
            added.put(pending.y(), pending.item());
            pending = null;
        } else if (placing != null) {
            own.put(placing, p.level().getBlockState(placing));
            placing = null;
        }
    }

    private Excavate tuft(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (!NavigationTerrain.cover(state) || !Protection.permits(p, pos) || tasks.claims().building(pos)
                || !tasks.claims().inYard(pos)) return null;
        var shape = state.getShape(p.level(), pos);
        if (shape.isEmpty()) return null;
        var hit = Sight.ray(p, shape.bounds().getCenter().add(Vec3.atLowerCornerOf(pos)));
        if (!Sight.hits(hit, pos) || hit.isInside()) return null;
        var point = hit.getLocation().subtract(hit.getDirection().getUnitVec3().scale(0.001));
        return BlockPos.containing(point).equals(pos) ? new Excavate(tasks.claims(), pos, state, point).forPlacement() : null;
    }

    private boolean attached(BlockState state) {
        return state.is(Blocks.LADDER) && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == backing.getOpposite()
                && state.getFluidState().isEmpty();
    }

    boolean paid(BlockPos pos, BlockState state) { return own.get(pos) == state && attached(state); }

    Skill collect() {
        return new JobSteps() {
            int next = 2, waits, before = -1;
            final Navigator navigator = new Navigator();
            final PickupRoute route = new PickupRoute();
            boolean approached;
            @Override String name() { return "taking down the access ladder"; }
            @Override public void stop(EntityPlayerMPFake p) {
                super.stop(p);
                navigator.stop(p);
            }

            @Override Skill next(EntityPlayerMPFake p) {
                if (before < 0) before = p.getInventory().countItem(Items.LADDER);
                while (next >= 0) {
                    var pos = foot.above(next--);
                    if (!own.containsKey(pos)) continue;
                    var point = Vec3.atCenterOf(pos).add(backing.getUnitVec3().scale(0.43));
                    if (!Protection.permits(p, pos) || tasks.claims().building(pos)
                            || !Sight.hits(Sight.ray(p, point), pos) || !paid(pos, p.level().getBlockState(pos))
                            || Place.occupied(p, pos)) return fail("access ladder changed");
                    return Excavate.rung(tasks.claims(), pos, own.get(pos), point, GalleryAccess.this);
                }
                if (!approached && !own.isEmpty()) {
                    approached = true;
                    return new Walk(foot, 0.28);
                }
                int received = p.getInventory().countItem(Items.LADDER) - before;
                // A top rung can bounce outside the pickup box of the foot.
                // Finish the short sweep inside the surveyed aisle before leaving.
                if (received < own.size() && ++waits < 64) {
                    var rung = Recovery.candidates(p, 4).stream()
                            .filter(i -> i.getItem().is(Items.LADDER) && i.onGround()
                                    && i.blockPosition().distSqr(foot) <= 9 && tasks.claims().inYard(i.blockPosition())
                                    && Salvage.unclaimed(i) && Recovery.visible(p, i))
                            .min(java.util.Comparator.comparingDouble(i -> i.distanceToSqr(p)));
                    if (rung.isPresent()) route.approach(p, navigator, rung.get(), waits + 18);
                    else navigator.stop(p);
                    return new BuildRow.Settle();
                }
                navigator.stop(p);
                Olympus.LOG.info("event=gallery_access_recovered placed={} collected={}", own.size(), received);
                return null;
            }
        };
    }
}
