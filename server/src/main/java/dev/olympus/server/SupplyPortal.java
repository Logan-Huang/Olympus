package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PortalFrame.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Build and light a Nether portal in the Overworld from what the agent carries and can see. Obsidian comes from
 * seen obsidian or from water poured over a seen lava pool from a dry scaffold, then mined with a diamond pick.
 * Flint comes from seen gravel. Flint and steel is crafted in the inventory grid. Every block is placed by a
 * real click on a seen face. Missing tools end the job with the reason.
 */
final class SupplyPortal implements Skill {
    record Shortage(String item, int total) {}
    private Shortage shortage;
    Shortage shortage() { return shortage; }

    private enum Phase { SCAN, CAST, HARVEST, FLINT, CRAFT, HOME, SITE, BUILD, DONE }
    private enum Cast { WALK, RAISE, POUR, WAIT, SCOOP, DRAIN, LOWER }

    private static final List<BlockPos> PROBES = probes();
    private static final List<Item> OBSIDIAN = List.of(Items.OBSIDIAN);
    private static final List<Item> GRAVEL = List.of(Items.GRAVEL);
    private static final List<String> RAISERS = List.of("cobblestone", "cobbled_deepslate", "dirt");
    private static final List<Item> RAISER_ITEMS = List.of(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.DIRT);

    private final Tasks tasks;
    private final SeenCells eyes;
    private final PortalSurvey survey;
    private String returnFailure;
    private int visits, siteMoves, homeAttempts;
    private Phase phase = Phase.SCAN;
    private Skill child;
    private final Navigator walker = new Navigator().detour().lavaMargin();
    private int ticks, idle, cursor, tries, waited, stepIndex, collectTicks, failures;
    private BlockPos home, pillar, cutting;
    private final List<BlockPos> lava = new ArrayList<>();
    private final Set<BlockPos> obsidian = new HashSet<>();
    private final Set<BlockPos> refused = new HashSet<>();
    private final List<BlockPos> gravel = new ArrayList<>();
    private boolean madePick, madeBucket, seekWater;
    private PortalFrame.Cast plan;
    private Cast cast = Cast.WALK;
    private List<PortalFrame.Site> candidates;
    private int siteCursor;
    private PortalFrame.Site site;
    private ItemEntity fetching;
    private BlockPos gravelSpot;
    private String detail = "checking tools and looking around";

    SupplyPortal(Tasks tasks, EntityPlayerMPFake p) {
        this.tasks = tasks;
        this.eyes = new SeenCells(p);
        this.survey = new PortalSurvey(tasks.claims());
    }

    SupplyPortal returningTo(BlockPos workshop) {
        home = workshop.immutable();
        return this;
    }

    @Override public String skillName() { return "nether_portal"; }

    @Override public int step() {
        return switch (phase) {
            case SCAN, CAST, HARVEST -> 0;
            case FLINT, CRAFT -> 1;
            case HOME, SITE, BUILD -> 2;
            case DONE -> 3;
        };
    }

    private static List<BlockPos> probes() {
        var result = new ArrayList<BlockPos>();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) {
            if (x * x + z * z <= 144) for (int y : new int[]{-1, 0, 1, -2}) result.add(new BlockPos(x, y, z));
        }
        result.sort(Comparator.comparingDouble(pos -> pos.distSqr(BlockPos.ZERO)));
        return List.copyOf(result);
    }

    private static int count(EntityPlayerMPFake p, Item item) { return p.getInventory().countItem(item); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 20 * 60 * 12) return fail("portal job timed out");
        if (p.level().dimension() != Level.OVERWORLD) return fail("build portals from the Overworld");
        if (home == null) home = p.blockPosition();
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return Outcome.RUNNING;
            var done = child;
            child = null;
            done.stop(p);
            return finished(p, done, result);
        }
        return switch (phase) {
            case SCAN -> scan(p);
            case CAST -> cast(p);
            case HARVEST -> harvest(p);
            case FLINT -> flint(p);
            case CRAFT -> craft(p);
            case HOME -> home(p);
            case SITE -> site(p);
            case BUILD -> build(p);
            case DONE -> Outcome.SUCCESS;
        };
    }

    /** A child finished. Failures end the job with the child's reason, except where a retry is safe. */
    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (phase == Phase.HOME) {
            if (result == Outcome.FAILED && homeAttempts >= 2) return fail("portal return blocked: " + done.detail());
            return Outcome.RUNNING;
        }
        if (phase == Phase.SITE) {
            candidates = null;
            return Outcome.RUNNING;
        }
        if (done instanceof FillBucket) {
            seekWater = result == Outcome.FAILED;
            restartScan();
            return Outcome.RUNNING;
        }
        if (done == survey) {
            if (result == Outcome.FAILED) return goBack("no accessible supply while " + done.detail());
            if (seekWater) {
                seekWater = false;
                child = new FillBucket(tasks.claims());
            } else restartScan();
            return Outcome.RUNNING;
        }
        if (phase == Phase.HARVEST || phase == Phase.FLINT) {
            // A missed cut or placement is retried from a fresh look, a bounded number of times.
            if (result == Outcome.FAILED) {
                if (cutting != null) obsidian.remove(cutting);
                if (++failures > 12) return fail(done.detail());
            }
            cutting = null;
            return Outcome.RUNNING;
        }
        if (result == Outcome.FAILED) {
            return fail(done.detail());
        }
        if (phase == Phase.CAST) {
            cast = switch (cast) {
                case WALK -> Cast.RAISE;
                case RAISE -> Cast.POUR;
                case LOWER -> {
                    phase = Phase.HARVEST;
                    yield Cast.WALK;
                }
                default -> cast;
            };
        } else if (phase == Phase.BUILD) {
            stepIndex++;
        } else if (phase == Phase.SCAN) {
            restartScan();
        }
        return Outcome.RUNNING;
    }

    // ---- Looking ----

    /** Look again. Lava is looked for afresh; gravel seen earlier is remembered until it is dug. */
    private void restartScan() {
        cursor = 0;
        lava.clear();
        eyes.forget();
        phase = Phase.SCAN;
    }

    private Outcome goBack(String why) {
        returnFailure = why;
        phase = Phase.HOME;
        return Outcome.RUNNING;
    }

    private Outcome seek(PortalSurvey.Need need) {
        if (++visits > 10) return goBack("no usable shore for " + need);
        if (!lava.isEmpty() && need == PortalSurvey.Need.WATER)
            survey.remember(PortalSurvey.Need.POOL, lava.getFirst());
        child = survey.seek(need);
        return Outcome.RUNNING;
    }

    private Outcome scan(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        detail = "looking for obsidian, lava and gravel";
        var origin = p.blockPosition();
        for (int rays = 0; rays < 40 && cursor < PROBES.size(); rays++) {
            var target = origin.offset(PROBES.get(cursor++));
            var point = Vec3.atBottomCenterOf(target).add(0, 0.85, 0);
            var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos().immutable();
            if (!Protection.permits(p, pos) || tasks.claims().inYard(pos) || tasks.claims().building(pos)) continue;
            var state = p.level().getBlockState(pos);
            if (state.is(Blocks.LAVA) && state.getFluidState().isSource()) {
                if (!lava.contains(pos)) lava.add(pos);
            } else if (state.is(Blocks.OBSIDIAN) && BlockCut.cuttable(p, pos, state)) obsidian.add(pos);
            else if (state.is(Blocks.GRAVEL) && !gravel.contains(pos)) gravel.add(pos);
        }
        if (cursor < PROBES.size()) return Outcome.RUNNING;
        return plan(p);
    }

    /** Decide the next phase from what is carried and what has been seen. */
    private Outcome plan(EntityPlayerMPFake p) {
        if (count(p, Items.OBSIDIAN) < PortalFrame.OBSIDIAN) {
            if (!FieldKit.diamondPick(p)) {
                if (!madePick && count(p, Items.DIAMOND) >= 3 && count(p, Items.STICK) >= 2) {
                    madePick = true;
                    child = Workshop.craft(tasks, p, p.getDirection(), "diamond_pickaxe", 1);
                    return Outcome.RUNNING;
                }
                shortage = new Shortage("diamond_pickaxe", 1);
                return fail("need a diamond pickaxe to mine obsidian");
            }
            if (!obsidian.isEmpty()) {
                phase = Phase.HARVEST;
                return Outcome.RUNNING;
            }
            if (seekWater && count(p, Items.BUCKET) > 0) return seek(PortalSurvey.Need.WATER);
            if (lava.isEmpty()) return seek(PortalSurvey.Need.POOL);
            if (count(p, Items.WATER_BUCKET) == 0) {
                if (count(p, Items.BUCKET) > 0) {
                    survey.remember(PortalSurvey.Need.POOL, lava.getFirst());
                    child = new FillBucket(tasks.claims());
                    return Outcome.RUNNING;
                }
                int iron = count(p, Items.IRON_INGOT) - (count(p, Items.FLINT_AND_STEEL) > 0 ? 0 : 1);
                if (count(p, Items.BUCKET) == 0 && !madeBucket && iron >= 3) {
                    madeBucket = true;
                    child = Workshop.craft(tasks, p, p.getDirection(), "bucket", 1);
                    return Outcome.RUNNING;
                }
                if (count(p, Items.BUCKET) == 0)
                    shortage = new Shortage("iron_ingot", count(p, Items.FLINT_AND_STEEL) > 0 ? 3 : 4);
                return fail(count(p, Items.BUCKET) > 0 ? "need water in view to fill the bucket"
                        : "need a bucket to turn lava into obsidian");
            }
            phase = Phase.CAST;
            cast = Cast.WALK;
            plan = null;
            return Outcome.RUNNING;
        }
        if (count(p, Items.FLINT_AND_STEEL) == 0) {
            if (count(p, Items.IRON_INGOT) == 0) {
                shortage = new Shortage("iron_ingot", 1);
                return fail("need an iron ingot for flint and steel");
            }
            if (count(p, Items.FLINT) > 0) {
                phase = Phase.CRAFT;
                return Outcome.RUNNING;
            }
            if (gravel.isEmpty() && count(p, Items.GRAVEL) == 0) return seek(PortalSurvey.Need.GRAVEL);
            phase = Phase.FLINT;
            tries = 0;
            return Outcome.RUNNING;
        }
        int raisers = RAISER_ITEMS.stream().mapToInt(item -> Progression.count(p, item)).sum();
        if (FacePlace.count(p, FacePlace.FILLER) < PortalFrame.FILLER || raisers < 2) {
            shortage = new Shortage("cobblestone", PortalFrame.FILLER);
            return fail("need four cobblestone or dirt for the scaffold and corners");
        }
        phase = Phase.HOME;
        return Outcome.RUNNING;
    }

    /** A plain block the scaffold step accepts, with at least one to spare. */
    private static String raiser(EntityPlayerMPFake p) {
        for (int i = 0; i < RAISERS.size(); i++) if (Progression.count(p, RAISER_ITEMS.get(i)) >= 1) return RAISERS.get(i);
        return null;
    }

    // ---- Casting obsidian ----

    private Outcome cast(EntityPlayerMPFake p) {
        var level = p.level();
        switch (cast) {
            case WALK -> {
                if (!p.onGround()) return Outcome.RUNNING;
                if (plan == null) {
                    eyes.tick(80);
                    // The bank can be lower than the lookout. The pouring
                    // stance must be level with the witnessed sources.
                    PortalFrame.Known shore = (x,y,z) -> {
                        var cell = new BlockPos(x,y,z);
                        return tasks.claims().inYard(cell) || tasks.claims().building(cell)
                                ? PortalFrame.Seen.UNKNOWN : eyes.at(cell);
                    };
                    var found = PortalFrame.cast(shore, lava.stream().map(pos -> new int[]{pos.getX(), pos.getY(), pos.getZ()}).toList(),
                            lava.getFirst().getY(), p.getBlockX(), p.getBlockZ());
                    if (eyes.spent()) return Outcome.RUNNING;
                    if (found == null) return fail("no dry spot beside the lava pool to pour from");
                    plan = found;
                    detail = "walking to pour water over the lava (" + found.covered() + " sources in reach)";
                }
                var stance = new BlockPos(plan.sx(), plan.sy() + 1, plan.sz());
                if (p.blockPosition().equals(stance) && centered(p, stance)) {
                    walker.stop(p);
                    cast = Cast.RAISE;
                    return Outcome.RUNNING;
                }
                var movement = walker.tick(p, Vec3.atBottomCenterOf(stance), 0.15);
                if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                walker.stop(p);
                return fail("no safe path to the pouring spot");
            }
            case RAISE -> {
                if (!settled(p)) return Outcome.RUNNING;
                // Recheck after braking. The crossing tick can be on centre while the final
                // fraction of a step carries the player outside the legal jump placement.
                if (!centered(p, new BlockPos(plan.sx(), plan.sy() + 1, plan.sz()))) {
                    cast = Cast.WALK;
                    return Outcome.RUNNING;
                }
                String name = raiser(p);
                if (name == null) return fail("need a cobblestone or dirt block to stand on");
                detail = "raising a block to pour from";
                pillar = p.blockPosition().immutable();
                child = new Place(tasks.claims(), name, pillar).raiseSpan();
                return Outcome.RUNNING;
            }
            case POUR -> {
                if (!p.onGround()) return Outcome.RUNNING;
                var rim = new BlockPos(plan.rx(), plan.ry(), plan.rz());
                int slot = slot(p, Items.WATER_BUCKET);
                if (slot < 0 || !Craft.select(p, slot)) return fail("lost the water bucket");
                var hit = FacePlace.aimFace(p, rim, Direction.UP);
                if (hit == null || !level.getBlockState(rim.above()).isAir()
                        || !p.mayUseItemAt(rim.above(), Direction.UP, p.getMainHandItem()))
                    return fail("cannot pour onto the rim at " + rim.toShortString());
                use(p);
                if (!p.getMainHandItem().is(Items.BUCKET) || !level.getBlockState(rim.above()).is(Blocks.WATER))
                    return fail("pour unconfirmed");
                Olympus.LOG.info("event=nether_portal stage=pour agent={} rim={} lava={}", p.getScoreboardName(),
                        rim.toShortString(), lava.size());
                waited = 0;
                idle = 0;
                cast = Cast.WAIT;
                detail = "water running over the lava";
                return Outcome.RUNNING;
            }
            case WAIT -> {
                // Watch the seen sources turn to obsidian, then take the water back.
                int before = obsidian.size();
                observeCast(p);
                idle = obsidian.size() > before ? 0 : idle + 1;
                if (++waited < 60 && (waited < 25 || idle < 15)) return Outcome.RUNNING;
                cast = Cast.SCOOP;
                return Outcome.RUNNING;
            }
            case SCOOP -> {
                var source = new BlockPos(plan.rx(), plan.ry() + 1, plan.rz());
                int slot = slot(p, Items.BUCKET);
                if (slot < 0 || !Craft.select(p, slot)) return fail("lost the empty bucket");
                var hit = Sight.aim(p, source, Vec3.atBottomCenterOf(source).add(0, 0.8, 0), ClipContext.Fluid.SOURCE_ONLY);
                if (hit == null || !level.getFluidState(source).isSource()) return fail("cannot reach the poured water");
                use(p);
                if (!p.getMainHandItem().is(Items.WATER_BUCKET)) return fail("water not recovered");
                Olympus.LOG.info("event=nether_portal stage=scoop agent={} obsidian={}", p.getScoreboardName(), obsidian.size());
                waited = 0;
                cast = Cast.DRAIN;
                detail = "waiting for the water to drain";
                return Outcome.RUNNING;
            }
            case DRAIN -> {
                boolean wet = false;
                var ground = p.blockPosition().below();
                for (var side : Direction.Plane.HORIZONTAL) {
                    var cell = ground.relative(side);
                    var hit = Sight.ray(p, Vec3.atBottomCenterOf(cell).add(0, 0.5, 0), Sight.RANGE, ClipContext.Fluid.ANY);
                    if (hit != null && hit.getType() == HitResult.Type.BLOCK && !level.getFluidState(hit.getBlockPos()).isEmpty())
                        wet = true;
                }
                if (wet && ++waited < 160) return Outcome.RUNNING;
                observeCast(p);
                cast = Cast.LOWER;
                if (pillar == null || !p.blockPosition().equals(pillar.above())) return Outcome.RUNNING;
                detail = "climbing down";
                child = BlockCut.under(pillar);
                return Outcome.RUNNING;
            }
            case LOWER -> {
                phase = Phase.HARVEST;
                return Outcome.RUNNING;
            }
        }
        return Outcome.RUNNING;
    }

    /** Sources seen to have set: a ray that ignores the water above meets obsidian where lava was. */
    private void observeCast(EntityPlayerMPFake p) {
        int rays = 0;
        for (var pos : lava) {
            if (obsidian.contains(pos) || rays++ > 24) continue;
            if (Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos).add(0, 0.499, 0), Sight.RANGE, ClipContext.Fluid.NONE), pos)
                    && p.level().getBlockState(pos).is(Blocks.OBSIDIAN)) obsidian.add(pos);
        }
    }

    private static boolean settled(EntityPlayerMPFake p) {
        return p.onGround() && p.getDeltaMovement().horizontalDistanceSqr() < 1e-4;
    }

    private static boolean centered(EntityPlayerMPFake p, BlockPos cell) {
        return Math.abs(p.getX() - cell.getX() - 0.5) <= 0.19 && Math.abs(p.getZ() - cell.getZ() - 0.5) <= 0.19;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        var inventory = p.getInventory();
        if (p.getMainHandItem().is(item)) return inventory.getSelectedSlot();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (inventory.getItem(i).is(item)) return i;
        return -1;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }

    // ---- Mining and collecting ----

    /** Pick up a seen drop of one of these items within a few blocks, walking over seen safe floor. */
    private Outcome fetch(EntityPlayerMPFake p, List<Item> wanted) {
        if (fetching == null) {
            var drops = p.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8, 3, 8),
                    item -> item.isAlive() && wanted.stream().anyMatch(item.getItem()::is) && !refused.contains(item.blockPosition())
                            && visible(p, item.position().add(0, 0.12, 0)));
            if (drops.isEmpty()) return null;
            drops.sort(Comparator.comparingDouble(item -> item.distanceToSqr(p)));
            fetching = drops.getFirst();
            collectTicks = 0;
        }
        if (!fetching.isAlive() || ++collectTicks > 200) {
            walker.stop(p);
            if (fetching.isAlive()) refused.add(fetching.blockPosition());
            fetching = null;
            return Outcome.RUNNING;
        }
        detail = "picking up " + fetching.getItem().getHoverName().getString().toLowerCase(java.util.Locale.ROOT);
        var movement = walker.tick(p, fetching.position(), 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        refused.add(fetching.blockPosition());
        fetching = null;
        return Outcome.RUNNING;
    }

    private static boolean visible(EntityPlayerMPFake p, Vec3 point) {
        var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    private Outcome harvest(EntityPlayerMPFake p) {
        if (count(p, Items.OBSIDIAN) >= PortalFrame.OBSIDIAN) {
            Olympus.LOG.info("event=nether_portal stage=obsidian agent={} carried={}", p.getScoreboardName(),
                    count(p, Items.OBSIDIAN));
            walker.stop(p);
            restartScan();
            return Outcome.RUNNING;
        }
        var fetched = fetch(p, OBSIDIAN);
        if (fetched != null) return fetched;
        if (!p.onGround()) return Outcome.RUNNING;
        observeCast(p);
        // Forget the agent's own cuts.
        obsidian.removeIf(pos -> !p.level().getBlockState(pos).is(Blocks.OBSIDIAN));
        eyes.tick(60);
        BlockPos best = null;
        double distance = Double.MAX_VALUE;
        boolean pending = false;
        for (var pos : obsidian) {
            if (!p.level().getBlockState(pos).is(Blocks.OBSIDIAN)) continue;
            if (!PortalFrame.safeToOpen(eyes, pos.getX(), pos.getY(), pos.getZ())) {
                pending |= eyes.spent();
                continue;
            }
            double d = p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
            if (d < distance) {
                distance = d;
                best = pos;
            }
        }
        if (best == null) {
            if (pending) return Outcome.RUNNING;
            if (++idle < 40) return Outcome.RUNNING;
            return fail("only " + count(p, Items.OBSIDIAN) + " of ten obsidian could be mined safely");
        }
        idle = 0;
        var top = aimPoint(p, best);
        if (top != null) {
            walker.stop(p);
            detail = "mining obsidian at " + best.toShortString();
            cutting = best;
            child = new BlockCut(best, top);
            return Outcome.RUNNING;
        }
        // Stand on a seen floor beside it: the rim, cast obsidian or an opened pit.
        var stance = beside(p, best);
        if (stance == null) {
            obsidian.remove(best);
            return Outcome.RUNNING;
        }
        detail = "walking to obsidian at " + best.toShortString();
        var movement = walker.tick(p, stance, 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        obsidian.remove(best);
        return Outcome.RUNNING;
    }

    private static Vec3 beside(EntityPlayerMPFake p, BlockPos block) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        Vec3 best = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = block.relative(side);
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.usable() || floor.y() < block.getY() || floor.y() > block.getY() + 1.01) continue;
            var point = new Vec3(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
            if (best == null || point.distanceToSqr(p.position()) < best.distanceToSqr(p.position())) best = point;
        }
        return best;
    }

    // ---- Flint ----

    private Outcome flint(EntityPlayerMPFake p) {
        if (count(p, Items.FLINT) > 0) {
            walker.stop(p);
            phase = Phase.CRAFT;
            return Outcome.RUNNING;
        }
        var fetched = fetch(p, List.of(Items.FLINT, Items.GRAVEL));
        if (fetched != null) return fetched;
        if (!p.onGround()) return Outcome.RUNNING;
        if (tries > 64) return fail("gravel gave no flint after " + tries + " digs");
        gravel.removeIf(pos -> !p.level().getBlockState(pos).is(Blocks.GRAVEL));
        var reachable = gravel.stream().filter(pos -> p.isWithinBlockInteractionRange(pos, 0)
                && aimPoint(p, pos) != null).min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition())));
        if (reachable.isPresent()) {
            var pos = reachable.get();
            walker.stop(p);
            detail = "digging gravel for flint (" + (++tries) + ")";
            child = new BlockCut(pos, aimPoint(p, pos));
            return Outcome.RUNNING;
        }
        if (count(p, Items.GRAVEL) > 0) {
            // Set the gravel back down beside the feet and dig it again.
            var spot = gravelSpot(p);
            if (spot == null) return fail("no clear floor to set gravel on");
            gravelSpot = spot;
            gravel.add(spot);
            detail = "setting gravel down to dig again";
            child = new FacePlace(GRAVEL, spot, spot.below(), Direction.UP);
            return Outcome.RUNNING;
        }
        if (gravel.isEmpty()) return fail("no gravel left in view for flint");
        var nearest = gravel.stream().min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition()))).get();
        var stance = beside(p, nearest);
        if (stance == null) {
            gravel.remove(nearest);
            return Outcome.RUNNING;
        }
        detail = "walking to gravel";
        var movement = walker.tick(p, stance, 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        gravel.remove(nearest);
        return Outcome.RUNNING;
    }

    /** A seen point on the block within arm's reach: the crosshair ray is only as long as the reach. */
    private static Vec3 aimPoint(EntityPlayerMPFake p, BlockPos pos) {
        double reach = Math.min(4.5, p.blockInteractionRange()) - 0.05;
        for (var point : new Vec3[]{Vec3.atCenterOf(pos).add(0, 0.499, 0), EndCut.face(pos, p.getEyePosition())}) {
            if (p.getEyePosition().distanceTo(point) <= reach && Sight.hits(Sight.ray(p, point), pos)) return point;
        }
        return null;
    }

    private BlockPos gravelSpot(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = feet.relative(side);
            var level = p.level();
            if (!level.getBlockState(cell).isAir() || !level.getBlockState(cell.above()).isAir()
                    || !Sight.hits(Sight.ray(p, Vec3.atCenterOf(cell.below()).add(0, 0.499, 0)), cell.below())
                    || !level.getBlockState(cell.below()).isFaceSturdy(level, cell.below(), Direction.UP)
                    || !Protection.permits(p, cell)) continue;
            return cell;
        }
        return null;
    }

    private Outcome craft(EntityPlayerMPFake p) {
        if (count(p, Items.FLINT_AND_STEEL) > 0) {
            restartScan();
            return Outcome.RUNNING;
        }
        detail = "crafting flint and steel";
        child = tasks.craft("flint_and_steel", 1);
        return Outcome.RUNNING;
    }

    // ---- Building ----

    private Outcome home(EntityPlayerMPFake p) {
        detail = "walking back to open ground";
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(home)) <= 2.25) {
            walker.stop(p);
            if (returnFailure != null) return fail(returnFailure);
            phase = Phase.SITE;
            candidates = null;
            return Outcome.RUNNING;
        }
        if (++homeAttempts > 2) return fail("could not return to the frame site");
        child = new Walk(home, 1.4).timberReturn(p.blockPosition(), tasks.claims());
        return Outcome.RUNNING;
    }

    private Outcome site(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        detail = "looking for level open ground for the frame";
        if (candidates == null) {
            candidates = PortalFrame.around(p.getBlockX(), p.getBlockY() - 1, p.getBlockZ(), 5);
            siteCursor = 0;
        }
        eyes.tick(64);
        while (siteCursor < candidates.size()) {
            var candidate = candidates.get(siteCursor);
            var verdict = PortalFrame.check(eyes, candidate);
            if (verdict == PortalFrame.Verdict.PENDING) return Outcome.RUNNING;
            siteCursor++;
            if (verdict == PortalFrame.Verdict.OK && diggable(p, candidate)) {
                site = candidate;
                stepIndex = 0;
                phase = Phase.BUILD;
                var corner = pos(site, 0, 0, 0);
                Olympus.LOG.info("event=nether_portal stage=site agent={} corner={} along={},{}", p.getScoreboardName(),
                        corner.toShortString(), site.ux(), site.uz());
                return Outcome.RUNNING;
            }
        }
        if (siteMoves < 4) {
            var nearby = home.relative(Direction.from2DDataValue(siteMoves++), 11);
            child = new Walk(nearby, 2).timberReturn(p.blockPosition(),tasks.claims());
            return Outcome.RUNNING;
        }
        return fail("no level, open ground for a four by five frame in view");
    }

    private boolean diggable(EntityPlayerMPFake p, PortalFrame.Site candidate) {
        var claims = tasks.claims();
        // A waiting helper can otherwise end up in the trench after
        // the first cut, blocking the frame once obsidian is committed.
        var space = new net.minecraft.world.phys.AABB(pos(candidate,0,0,0))
                .minmax(new net.minecraft.world.phys.AABB(pos(candidate,3,5,2)));
        if (!p.level().getEntities(p, space, other -> other instanceof net.minecraft.world.entity.LivingEntity
                && other.isAlive() && !other.isSpectator()).isEmpty()) return false;
        for (int u = 0; u <= 3; u++) for (int v = 0; v <= 5; v++) for (int n = 0; n <= 2; n++) {
            var pos = pos(candidate, u, v, n);
            if (!Protection.permits(p, pos) || claims.building(pos) || claims.inYard(pos)) return false;
        }
        for (int u = 1; u <= 2; u++) {
            var pos = pos(candidate, u, 0, 0);
            var state = p.level().getBlockState(pos);
            if (!BlockCut.ground(state) || !BlockCut.hasTool(p, state)) return false;
        }
        return true;
    }

    private static BlockPos pos(PortalFrame.Site site, int u, int v, int n) {
        var at = site.at(u, v, n);
        return new BlockPos(at[0], at[1], at[2]);
    }

    /** Walk to the step's stance when not on it. True while a walk child was started. */
    private boolean stance(EntityPlayerMPFake p, PortalFrame.Step step) {
        if (step.kind() == Kind.RAISE || step.kind() == Kind.LOWER) return false;
        var feet = step.high() ? pos(site, PortalFrame.HIGH_U, 3, PortalFrame.HIGH_N)
                : pos(site, PortalFrame.LOW_U, 1, PortalFrame.LOW_N);
        return !p.blockPosition().equals(feet);
    }

    private Outcome build(EntityPlayerMPFake p) {
        if (stepIndex >= PortalFrame.STEPS.size()) return finish(p);
        if (!p.onGround()) return Outcome.RUNNING;
        var step = PortalFrame.STEPS.get(stepIndex);
        var target = pos(site, step.u(), step.v(), step.n());
        var support = pos(site, step.su(), step.sv(), step.sn());
        if (step.kind() == Kind.RAISE) {
            var floor = pos(site, PortalFrame.HIGH_U, step.v(), PortalFrame.HIGH_N);
            if (!p.blockPosition().equals(floor) || !centered(p, floor)) {
                detail = "walking to the scaffold spot";
                var movement = walker.tick(p, Vec3.atBottomCenterOf(floor), 0.15);
                if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                walker.stop(p);
                return fail("cannot reach the scaffold spot");
            }
            walker.stop(p);
            // A jump with walking momentum drifts off the post: stand still first.
            if (!settled(p)) return Outcome.RUNNING;
            String name = raiser(p);
            if (name == null) return fail("need cobblestone or dirt for the scaffold");
            detail = "raising the scaffold";
            child = new Place(tasks.claims(), name, target).raiseSpan();
            return Outcome.RUNNING;
        }
        if (step.kind() == Kind.LOWER) {
            if (!p.blockPosition().equals(target.above())) {
                stepIndex++;
                return Outcome.RUNNING;
            }
            detail = "taking down the scaffold";
            child = BlockCut.under(target);
            return Outcome.RUNNING;
        }
        if (stance(p, step)) {
            if (step.high()) return fail("left the scaffold");
            var feet = pos(site, PortalFrame.LOW_U, 1, PortalFrame.LOW_N);
            detail = "walking in front of the frame";
            var movement = walker.tick(p, Vec3.atBottomCenterOf(feet), 0.2);
            if (movement == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (movement != Navigator.Result.ARRIVED) {
                walker.stop(p);
                return fail("cannot stand in front of the frame");
            }
            if (!p.blockPosition().equals(feet)) return Outcome.RUNNING;
        }
        walker.stop(p);
        var face = switch (step.face()) {
            case UP -> Direction.UP;
            case ALONG -> horizontal(site.ux(), site.uz());
            case BACK -> horizontal(-site.ux(), -site.uz());
        };
        switch (step.kind()) {
            case DIG -> {
                detail = "opening the ground for the frame";
                child = new BlockCut(target, Vec3.atCenterOf(target).add(0, 0.499, 0));
            }
            case OBSIDIAN -> {
                detail = "placing obsidian " + (stepIndex) + " of the frame";
                child = new FacePlace(OBSIDIAN, target, support, face);
            }
            case FILLER -> {
                detail = "placing a corner block";
                child = new FacePlace(FacePlace.FILLER, target, support, face);
            }
            case LIGHT -> {
                return light(p, target, support);
            }
            default -> {
                return fail("unexpected step");
            }
        }
        return Outcome.RUNNING;
    }

    private static Direction horizontal(int dx, int dz) {
        for (var side : Direction.Plane.HORIZONTAL) if (side.getStepX() == dx && side.getStepZ() == dz) return side;
        throw new IllegalArgumentException("Not a horizontal step");
    }

    private Outcome light(EntityPlayerMPFake p, BlockPos fire, BlockPos support) {
        int slot = slot(p, Items.FLINT_AND_STEEL);
        if (slot < 0 || !Craft.select(p, slot)) return fail("lost the flint and steel");
        var hit = FacePlace.aimFace(p, support, Direction.UP);
        if (hit == null || !p.level().getBlockState(fire).isAir())
            return fail("cannot strike inside the frame");
        UseBlock.click(p, hit);
        if (!lit(p)) return fail("the frame did not light");
        Olympus.LOG.info("event=nether_portal stage=lit agent={} portal={}", p.getScoreboardName(), fire.toShortString());
        stepIndex++;
        return Outcome.RUNNING;
    }

    private boolean lit(EntityPlayerMPFake p) {
        for (var cell : PortalFrame.interior()) {
            if (!p.level().getBlockState(pos(site, cell[0], cell[1], cell[2])).is(Blocks.NETHER_PORTAL)) return false;
        }
        return true;
    }

    private Outcome finish(EntityPlayerMPFake p) {
        if (!lit(p)) return fail("the portal went out");
        phase = Phase.DONE;
        var corner = pos(site, 0, 0, 0);
        detail = "lit a Nether portal at " + pos(site, 1, 1, 0).toShortString();
        Olympus.LOG.info("event=nether_portal stage=done agent={} corner={} obsidian_left={}", p.getScoreboardName(),
                corner.toShortString(), count(p, Items.OBSIDIAN));
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return child == null ? detail : detail + " · " + child.detail(); }

    /** Pause anywhere except while poured water is out. The current step restarts from its stance. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (phase == Phase.CAST && (cast == Cast.WAIT || cast == Cast.SCOOP)) return false;
        if (child != null && !child.yieldForRetreat(p)) return false;
        if (child != null) {
            child.stop(p);
            child = null;
        }
        walker.stop(p);
        fetching = null;
        if (phase == Phase.CAST && cast == Cast.RAISE) cast = Cast.WALK;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        walker.stop(p);
    }
}
