package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class Place implements Skill {
    static final int MAX_PER_TICK = 4;
    private final Claims claims;
    private boolean portableKiln;

    Place portableKiln() {
        if (!item.equals("furnace")) throw new IllegalStateException("Expected a field furnace");
        portableKiln = true;
        return this;
    }

    private boolean leavesWay;

    /** A furnace or a table of a crew. At the click itself nobody may lose the way out by it: two of them choose their places in the same second. */
    Place leavesWay() {
        leavesWay = true;
        return this;
    }
    private final BlockPos target;
    private final String item;
    private String detail;
    private int jumpTicks;
    private BlockPos alternative;
    private Walk walk;
    private boolean moved;
    private boolean trimmed, opened;
    private int tufts;
    private int waiting;
    private boolean timber;
    private boolean pillar;
    private boolean raisedSpan;
    private boolean mineFlow;
    private boolean rescue;
    private boolean powderStep;
    private Direction slope;
    private Direction backing;
    private boolean southEntry;
    private boolean underBeam;

    /** Permit a jump beneath a verified three-high solid ceiling. */
    void underBeam() { underBeam = true; }

    /** A north porch has a south-facing door with its hinge on the east jamb. */
    void southEntry() { southEntry = true; }
    private boolean workstation;

    /** Villager projects permit one additional material, outside the general placement catalogue. */
    Place lectern() {
        if (!item.equals("lectern")) throw new IllegalArgumentException("Expected lectern");
        workstation = true;
        return this;
    }

    /** Enchanting and brewing jobs may also set down a table, bookshelves or a brewing stand. */
    private boolean station;
    Place station() {
        if (!item.equals("enchanting_table") && !item.equals("bookshelf") && !item.equals("brewing_stand"))
            throw new IllegalArgumentException("Expected an enchanting or brewing station");
        station = true;
        return this;
    }

    /** Used only after validating a generated house and its access post. */
    Place timber(boolean climb) {
        timber = true;
        pillar = climb;
        return this;
    }

    /** Click only the visible top of powder under a clear, dry square. */
    Place powderStep() {
        if (!item.equals("cobblestone") && !item.equals("cobbled_deepslate") && !item.equals("dirt"))
            throw new IllegalArgumentException("Expected an ordinary solid block");
        powderStep = true;
        return this;
    }

    private BlockPos leaf;
    /** The first stone out of a tree crown is set against the side of the leaf underfoot. */
    Place offLeaf(BlockPos leaf) {
        if (!leaf.closerThan(target, 1.1)) throw new IllegalArgumentException("Expected the leaf beside the target");
        this.leaf = leaf.immutable();
        return this;
    }

    private boolean underfoot;

    /** A stone to walk on or to get up on, see {@link TrailWalk#isStep}. */
    Place toStepOn() {
        underfoot = true;
        return this;
    }

    Place escapeStep() {
        rescue = true;
        return raiseSpan();
    }

    /** The sole wet placement. Only the miner's visible upstream flow is eligible. */
    Place sealMineFlow() {
        if (!item.equals("cobblestone") && !item.equals("cobbled_deepslate") && !item.equals("dirt"))
            throw new IllegalArgumentException("Expected an ordinary solid block");
        mineFlow = true;
        return this;
    }

    Place raiseSpan() {
        if (!item.equals("cobblestone") && !item.equals("cobbled_deepslate") && !item.equals("dirt"))
            throw new IllegalArgumentException("Expected a solid climbing block");
        raisedSpan = pillar = true;
        return this;
    }

    void slope(Direction inward) { slope = inward; }

    Place ladder(Direction behind) {
        backing = behind;
        return this;
    }

    /** Only project work may supply a surveyed adjacent vantage. Never retry after clicking. */
    Place approachFrom(BlockPos pos) {
        int rise = target.getY() - pos.getY();
        if (rise < 0 || rise > 1 || pos.atY(target.getY()).distManhattan(target) != 1) {
            throw new IllegalArgumentException("Expected adjacent work space");
        }
        alternative = pos;
        return this;
    }

    boolean moved() { return moved; }

    Place(Claims claims, String item, BlockPos target) {
        if (!item.matches("[a-z_]{1,48}")) throw new IllegalArgumentException("Invalid block name");
        this.claims = claims;
        this.item = item;
        this.target = target;
        this.detail = "place " + item;
    }

    static boolean permittedItem(ItemStack stack) {
        if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return false;
        }
        var block = blockItem.getBlock();
        var state = block.defaultBlockState();
        return state.is(BlockTags.PLANKS) || state.is(BlockTags.WOODEN_DOORS)
                || block == Blocks.CRAFTING_TABLE || block == Blocks.FURNACE || block == Blocks.CHEST
                || block == Blocks.STONECUTTER
                || block == Blocks.COBBLESTONE || block == Blocks.COBBLED_DEEPSLATE
                || block == Blocks.TORCH || block == Blocks.DIRT;
    }

    private int slot(EntityPlayerMPFake player) {
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            boolean structural = timber && !stack.isEmpty() && stack.getComponentsPatch().isEmpty()
                    && stack.getItem() instanceof BlockItem && (FramePalette.post(item) || FramePalette.window(item)
                    || FramePalette.panel(item) || StudioPalette.solid(item) || FramePalette.slab(item)
                    || slope != null && FramePalette.stair(item));
            structural |= timber && stack.is(Blocks.BARREL.asItem()) && stack.getComponentsPatch().isEmpty();
            structural |= backing != null && stack.is(Blocks.LADDER.asItem()) && stack.getComponentsPatch().isEmpty();
            structural |= workstation && stack.is(Blocks.LECTERN.asItem()) && stack.getComponentsPatch().isEmpty();
            structural |= station && stack.getComponentsPatch().isEmpty() && (stack.is(Blocks.ENCHANTING_TABLE.asItem())
                    || stack.is(Blocks.BOOKSHELF.asItem()) || stack.is(Blocks.BREWING_STAND.asItem()));
            // A bridge in the Nether. No house is offered it as a wall.
            structural |= stack.is(Blocks.NETHERRACK.asItem()) && stack.getComponentsPatch().isEmpty();
            if ((permittedItem(stack) || structural)
                    && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("minecraft:" + item)) {
                return i;
            }
        }
        return -1;
    }

    static boolean occupied(EntityPlayerMPFake player, BlockPos target) {
        var bounds = new net.minecraft.world.phys.AABB(target);
        return !player.level().getEntities(player, bounds, other -> other.isAlive() && !other.isSpectator()
                && other instanceof net.minecraft.world.entity.LivingEntity).isEmpty();
    }

    private static String name(EntityPlayerMPFake player, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(pos).getBlock()).getPath();
    }

    private static boolean tall(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(Blocks.TALL_GRASS) || state.is(Blocks.LARGE_FERN);
    }

    /** Tall grass around the work lane can put the builder's eyes inside its outline.
     * Trim it from outside before stepping in. Never accept an inside hit or touch a finished structure. */
    static Excavate openStance(EntityPlayerMPFake p, Claims claims, BlockPos feet) {
        var top = feet.above();
        if (!claims.workSite(feet) || !claims.workSite(top)
                || !Protection.permits(p, feet) || !Protection.permits(p, top) || !Protection.permits(p, feet.below())
                || !p.isWithinBlockInteractionRange(top, 0) || p.blockPosition().equals(feet)) return null;
        var aim = Vec3.atCenterOf(top);
        if (!Sight.hits(Sight.ray(p, aim), top)) return null;
        var tuft = p.level().getBlockState(top);
        if (!tall(tuft) || !NavigationTerrain.cover(tuft)
                || tuft.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                != net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                || occupied(p, feet) || occupied(p, top) || Sight.aim(p, top, aim) == null) return null;
        return new Excavate(claims, top, tuft, aim).forPlacement();
    }

    /** A vertical post needs the top face. Only trim double grass actually hiding that click. */
    private Excavate openPost(EntityPlayerMPFake player) {
        return hiding(player, Vec3.atBottomCenterOf(target).add(0, -0.001, 0));
    }

    private Excavate openView(EntityPlayerMPFake player) {
        var grass = hiding(player, Vec3.atCenterOf(target.below()));
        if (grass == null) grass = hiding(player, Vec3.atCenterOf(target));
        return grass != null ? grass : underfoot(player);
    }

    /** The grass the builder stands in hides the ground beside it, and double grass even closes over the eyes. */
    private Excavate underfoot(EntityPlayerMPFake player) {
        var feet = player.blockPosition();
        if (!claims.workSite(feet) || !Protection.permits(player, feet) || !Protection.permits(player, feet.above())) return null;
        var ray = Sight.ray(player, Vec3.atCenterOf(target.below()));
        if (ray == null || ray.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return null;
        var pos = ray.getBlockPos();
        var state = player.level().getBlockState(pos);
        if (!NavigationTerrain.cover(state)) return null;
        if (tall(state)) return pos.equals(feet.above()) ? new Excavate(claims, pos, state, Vec3.atCenterOf(pos)).forPlacement() : null;
        if (!pos.equals(feet)) return null;
        var top = coverTop(player, pos);
        return top == null ? null : new Excavate(claims, pos, state, top.getLocation().add(0, -0.001, 0)).forPlacement();
    }

    /** The double grass of this work site that hides the given point. */
    private Excavate hiding(EntityPlayerMPFake player, Vec3 point) {
        if (!claims.workSite(target) || !Protection.permits(player, target)
                || !player.isWithinBlockInteractionRange(target, 0)) return null;
        var ray = Sight.ray(player, point);
        if (ray == null || ray.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || ray.isInside()) return null;
        var pos = ray.getBlockPos();
        var state = player.level().getBlockState(pos);
        if (!tall(state)) return null;
        boolean upper = state.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER;
        return openStance(player, claims, upper ? pos.below() : pos);
    }

    // A single layer is replaceable with a block item. The ground below it is
    // hidden, so require a real top hit on the snow itself, never through it.
    static BlockHitResult stationSnow(EntityPlayerMPFake p, BlockPos target) {
        if (!Protection.permits(p, target) || !p.isWithinBlockInteractionRange(target, 0)) return null;
        var hit = Sight.aim(p, target, Vec3.atBottomCenterOf(target).add(0, 0.1, 0));
        if (hit == null || hit.getDirection() != Direction.UP) return null;
        var state = p.level().getBlockState(target);
        return state.is(Blocks.SNOW) && state.getValue(BlockStateProperties.LAYERS) == 1 ? hit : null;
    }

    static BlockHitResult support(EntityPlayerMPFake player, BlockPos target, boolean floorOnly) {
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)) return null;
        // A tuft can occupy just one quadrant. Aim at its visible outline or the exposed ground beneath it.
        // A hit on the ground is also valid when a replaceable plant occupies the cell above.
        var center = Vec3.atBottomCenterOf(target).add(0, 0.02, 0);
        var tuft = tuft(player, target, center, floorOnly);
        if (tuft != null) return tuft;
        for (var offset : Direction.values()) {
            if (floorOnly && offset != Direction.DOWN) continue;
            var support = target.relative(offset);
            var point = Vec3.atCenterOf(target).add(offset.getUnitVec3().scale(0.501));
            var hit = face(player, support, point, offset);
            if (hit == null) continue;
            var state = player.level().getBlockState(support);
            if (state.canBeReplaced() || !state.isFaceSturdy(player.level(), support, hit.getDirection())) continue;
            // The ray touched the visible face bordering the exact placement cell.
            if (player.level().getBlockState(target).isAir() || plant(player, target)) return hit;
            return null;
        }
        if (target.getY() == player.getBlockY()) {
            for (int dx : new int[]{-1, 1}) {
                for (int dz : new int[]{-1, 1}) {
                    tuft = tuft(player, target, center.add(0.25 * dx, 0, 0.25 * dz), floorOnly);
                    if (tuft != null) return tuft;
                    // Tall grass can hide the center even when a small ground corner is exposed.
                    var below = target.below();
                    var hit = Sight.aim(player, below, center.add(0.45 * dx, -0.021, 0.45 * dz));
                    if (hit != null && hit.getDirection() == Direction.UP
                            && player.level().getBlockState(below).isFaceSturdy(player.level(), below, Direction.UP)
                            && (player.level().getBlockState(target).isAir() || plant(player, target))) return hit;
                }
            }
        }
        return null;
    }

    private static BlockHitResult tuft(EntityPlayerMPFake player, BlockPos pos, Vec3 aim, boolean vertical) {
        var hit = Sight.aim(player, pos, aim);
        if (hit == null || !plant(player, pos)) return null;
        if (!vertical || hit.getDirection() == Direction.UP) return hit;
        // The side of a replaceable tuft still controls the axis of a log placed in its cell.
        // Aim at the top of its actual visible outline before committing a single click.
        return coverTop(player, pos);
    }

    private static BlockHitResult coverTop(EntityPlayerMPFake player, BlockPos pos) {
        var shape = player.level().getBlockState(pos).getShape(player.level(), pos);
        for (var part : shape.toAabbs()) {
            var top = part.getCenter().add(pos.getX(), pos.getY() + part.getYsize() / 2 - 0.001, pos.getZ());
            var verticalHit = Sight.aim(player, pos, top);
            if (verticalHit != null && verticalHit.getDirection() == Direction.UP) return verticalHit;
        }
        return null;
    }

    /** Air, or loose grass that a block put there replaces. */
    static boolean bare(EntityPlayerMPFake player, BlockPos pos) { return player.level().getBlockState(pos).isAir() || plant(player, pos); }

    private static boolean plant(EntityPlayerMPFake player, BlockPos pos) {
        if (!Protection.permits(player, pos.below())) return false;
        var state = player.level().getBlockState(pos);
        if (!NavigationTerrain.cover(state)) return false;
        if (!state.hasProperty(net.minecraft.world.level.block.DoublePlantBlock.HALF)) return true;
        // Both halves will change if a double plant is replaced.
        return state.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                && Protection.permits(player, pos.above());
    }

    /**
     * The narrow top of a fence or a pane in the window below. A board or log can be set on it like on any face, but the
     * column beside it is usually there first and gives a wider one.
     */
    private BlockHitResult windowTop(EntityPlayerMPFake player) {
        var window = target.below();
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)
                || !player.level().getBlockState(target).isAir()) return null;
        var state = player.level().getBlockState(window);
        if (!state.is(BlockTags.FENCES) && !(state.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock)) return null;
        return face(player, window, Vec3.atCenterOf(target).add(0, -0.501, 0), Direction.DOWN);
    }

    /** A neighboring door can occlude the center without obscuring the rest of a solid face. */
    private static BlockHitResult face(EntityPlayerMPFake player, BlockPos support, Vec3 center, Direction toward) {
        var visible = toward.getOpposite();
        var hit = Sight.aim(player, support, center);
        if (hit != null && hit.getDirection() == visible) return hit;
        for (var side : Direction.values()) {
            if (side.getAxis() == toward.getAxis()) continue;
            hit = Sight.aim(player, support, center.add(side.getUnitVec3().scale(0.32)));
            if (hit != null && hit.getDirection() == visible) return hit;
        }
        return null;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (walk != null) {
            var result = walk.tick(player);
            if (result == Outcome.RUNNING) return result;
            walk.stop(player);
            walk = null;
            if (result == Outcome.FAILED) return fail("cannot reach adjacent work space");
            return Outcome.RUNNING;
        }
        if (mineFlow && !MineFlood.upstream(player, target, claims)) return fail("no visible mine current");
        if ((!player.onGround() && jumpTicks == 0 && !mineFlow) || player.isUsingItem() || player.isPassenger() || player.isSleeping()
                || player.containerMenu != player.inventoryMenu || player.isOnFire()) return fail("unsafe or busy");
        int slot = slot(player);
        if (slot < 0) return fail("material unavailable");
        Block block = ((BlockItem) player.getInventory().getItem(slot).getItem()).getBlock();
        boolean door = block.defaultBlockState().is(BlockTags.WOODEN_DOORS);
        if (pillar) {
            if (raisedSpan && (claims.inYard(target) || claims.building(target)
                    || !(rescue ? MenuActions.canUseMenu(player) && !player.isInLiquid() : Farm.ready(player))
                    || !Protection.permits(player, target) || !player.level().getBlockState(target).isAir()
                    || occupied(player, target))) return fail("unsafe bridge start");
            if (!Protection.permits(player, target) || !claims.acquire(player, target, this)
                    || Math.abs(player.getX() - target.getX() - 0.5) > 0.19
                    || Math.abs(player.getZ() - target.getZ() - 0.5) > 0.19) return fail("off post");
            if (jumpTicks == 0) {
                var here = new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ());
                if (!player.blockPosition().equals(target) || !new NavigationTerrain(player, false, raisedSpan).at(here).jumpClear()
                        || support(player, target, true) == null) return fail("blocked post");
                Survival.inputs(player).start(ActionType.JUMP, Action.once());
                jumpTicks++;
                return Outcome.RUNNING;
            }
            if (++jumpTicks > 10) return fail("jump too low");
            if (player.getY() < target.getY() + 1) return Outcome.RUNNING;
        }
        boolean slab = timber && item.endsWith("_slab");
        var hit = powderStep ? PowderStep.support(player, target, claims)
                : mineFlow ? MineFlood.support(player, target, claims)
                : backing == null ? support(player, target, door || block == Blocks.TORCH || pillar || slab || slope != null
                || timber && FramePalette.post(item)) : anchor(player);
        if (hit == null && (block == Blocks.FURNACE || block == Blocks.CRAFTING_TABLE || block == Blocks.STONECUTTER)
                && !claims.building(target) && !claims.inYard(target)) hit = stationSnow(player, target);
        if (hit == null && leaf != null && Protection.permits(player, target) && player.level().getBlockState(target).isAir()
                && player.level().getBlockState(leaf).is(net.minecraft.tags.BlockTags.LEAVES)
                && player.isWithinBlockInteractionRange(target, 0)) {
            var toward = net.minecraft.core.Direction.getNearest(leaf.getX() - target.getX(), leaf.getY() - target.getY(),
                    leaf.getZ() - target.getZ(), Direction.DOWN);
            hit = face(player, leaf, Vec3.atCenterOf(target).add(toward.getUnitVec3().scale(0.501)), toward);
        }
        if (hit == null && timber && !pillar && !door && !slab && slope == null && backing == null) hit = windowTop(player);
        if (hit != null && !pillar && jumpTicks == 0) {
            // A settled player can overlap the next post even from the correct
            // adjacent cell. Re-center before spending anything or cutting cover.
            if (timber && player.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target))) {
                var stance = alternative != null ? alternative : player.blockPosition();
                if (moved || stance.getY() != player.getBlockY() || !Protection.permits(player, stance)
                        || stance.atY(target.getY()).distManhattan(target) != 1)
                    return fail("standing in the placement cell");
                moved = true;
                walk = new Walk(stance, 0.17);
                detail = "stepping clear to place " + item;
                return Outcome.RUNNING;
            }
            if (occupied(player, target)) {
                if (++waiting > 60) {
                    if (timber) Olympus.LOG.info("event=work_space_occupied agent={} at={}",
                            player.getScoreboardName(), target.toShortString());
                    return fail("work space occupied");
                }
                detail = "waiting for a clear work space";
                return Outcome.RUNNING;
            }
        }
        if (hit == null && timber && !pillar && !trimmed && jumpTicks == 0 && FramePalette.post(item)) {
            var grass = openPost(player);
            if (grass != null) return trim(player, grass);
        }
        // The same grass can stand halfway to a wall and hide the block that the next one goes on. Nobody jumps for a
        // wall they cannot see.
        if (hit == null && timber && !pillar && jumpTicks == 0 && player.onGround() && tufts < 3) {
            var grass = openView(player);
            if (grass != null) {
                tufts++;
                boolean before = trimmed;
                var result = trim(player, grass);
                trimmed = before;
                return result;
            }
        }
        // Leaf litter can cover just a corner. The crosshair may reach the floor,
        // but the litter can still prevent placement. Aim at its visible outline.
        if (hit != null && !trimmed && jumpTicks == 0 && !pillar && claims.inYard(target)
                && !hit.getBlockPos().equals(target) && player.level().getBlockState(target).is(Blocks.LEAF_LITTER)
                && plant(player, target)) {
            hit = coverTop(player, target);
        }
        // Cut the visible tuft first, then recompute the floor face next tick.
        // Never cut from a jump or retry a use action after an ambiguous receipt.
        if (hit != null && !trimmed && jumpTicks == 0 && hit.getBlockPos().equals(target)
                && player.level().getBlockState(target).getDestroyProgress(player, player.level(), target) >= 1
                && plant(player, target) && (!timber || !pillar && claims.inYard(target)
                && (player.level().getBlockState(target).is(Blocks.SHORT_GRASS)
                || player.level().getBlockState(target).is(Blocks.LEAF_LITTER)))) {
            var state = player.level().getBlockState(target);
            var inside = hit.getLocation().subtract(hit.getDirection().getUnitVec3().scale(0.001));
            if (BlockPos.containing(inside).equals(target) && Sight.hits(Sight.ray(player, inside), target)) {
                return trim(player, new Excavate(claims, target, state, inside).forPlacement());
            }
        }
        if (!claims.acquire(player, target, this)) return fail("target claimed");
        if (hit == null && jumpTicks > 0 && jumpTicks++ < 10) return Outcome.RUNNING;
        if (hit == null && jumpTicks == 0 && player.onGround() && !door && (timber || block != Blocks.TORCH)
                && target.getY() == player.getBlockY() + 2 && Protection.permits(player, target)
                && player.isWithinBlockInteractionRange(target, 0) && Sight.sees(player, target.below())) {
            // A wall top above eye level requires a real jump and a new crosshair check in midair.
            var here = new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ());
            var terrain = underBeam ? new NavigationTerrain(player,false,true) : new NavigationTerrain(player);
            if (!terrain.at(here).jumpClear()) return fail("no headroom for jump");
            jumpTicks = 1;
            Survival.inputs(player).start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }
        if (hit == null && alternative != null && !moved && player.getBlockY() == alternative.getY()
                && Protection.permits(player, target) && Protection.permits(player, alternative)
                && player.isWithinBlockInteractionRange(target, 0) && !player.blockPosition().equals(alternative)) {
            // Nobody sees out of tall grass. Cut it from here before stepping into it.
            var tuft = opened ? null : openStance(player, claims, alternative);
            opened = true;
            if (tuft != null) {
                try {
                    if (tuft.tick(player) == Outcome.FAILED) Olympus.LOG.info("event=stance_grass agent={} at={} detail=\"{}\"",
                            player.getScoreboardName(), alternative.toShortString(), tuft.detail());
                } finally {
                    tuft.stop(player);
                }
                return Outcome.RUNNING;
            }
            moved = true;
            walk = new Walk(alternative, 0.17);
            detail = "moving closer to place " + item;
            return Outcome.RUNNING;
        }
        if (hit == null) {
            if (timber) {
                var view = Sight.ray(player, Vec3.atCenterOf(target.below()));
                Olympus.LOG.info("event=support_missing agent={} target={} view={} around={} eye={}", player.getScoreboardName(),
                        target.toShortString(), view == null ? "none" : view.getBlockPos().toShortString() + " " + name(player, view.getBlockPos()),
                        java.util.Arrays.stream(Direction.values()).map(side -> side.getName() + "=" + name(player, target.relative(side))).toList(),
                        player.getEyePosition());
            }
            return fail("no accessible support at " + target.toShortString() + " from " + player.blockPosition().toShortString());
        }
        if (southEntry) {
            // A center click is ambiguous after the aim vector is rounded to player angles.
            hit = Sight.aim(player, target.below(), Vec3.atBottomCenterOf(target).add(0.25,-0.001,0));
            if (!door || hit == null || hit.getDirection() != Direction.UP || player.getDirection() != Direction.SOUTH
                    || hit.getLocation().x <= target.getX() + 0.5) return fail("cannot face the left door jamb");
        }
        if (slope != null && (hit.getDirection() != Direction.UP || player.getDirection() != slope)) {
            return fail("cannot face the ridge");
        }
        if ((door || player.level().getBlockState(target).hasProperty(net.minecraft.world.level.block.DoublePlantBlock.HALF))
                && (!Protection.permits(player, target.above()) || !claims.acquire(player, target.above(), this))) {
            return fail("upper cell protected or claimed");
        }
        if (jumpTicks>0 && occupied(player,target)) return fail("work space occupied during jump");
        if (leavesWay) {
            var pens = claims.pens(player, target, player.blockPosition(), portableKiln);
            if (pens == null) return Outcome.RUNNING;
            if (pens) return fail("it would take the way out from somebody");
        }
        if (!Craft.select(player, slot) || !player.mayUseItemAt(target, hit.getDirection(), player.getMainHandItem())) {
            return fail("cannot select or use material");
        }
        var prior = player.level().getBlockState(target);
        int before = player.getInventory().countItem(block.asItem());
        var input = Survival.inputs(player);
        input.setSneaking(true);
        try {
            UseBlock.click(player, hit);
        } finally {
            input.setSneaking(false);
        }
        var level = player.level();
        if (!level.getBlockState(target).is(block) || (door && !level.getBlockState(target.above()).is(block))
                || player.getInventory().countItem(block.asItem()) != before - 1) {
            Olympus.LOG.info("event=placement_unconfirmed agent={} target={} hit={} face={} material={} prior={} consumed={} feet={}",
                    player.getGameProfile().name(), target.toShortString(), hit.getBlockPos().toShortString(),
                    hit.getDirection(), item, BuiltInRegistries.BLOCK.getKey(prior.getBlock()),
                    before - player.getInventory().countItem(block.asItem()), player.position());
            return fail("placement unconfirmed");
        }
        var result = level.getBlockState(target);
        if (southEntry && (result.getValue(BlockStateProperties.HORIZONTAL_FACING) != Direction.SOUTH
                || result.getValue(BlockStateProperties.DOOR_HINGE)
                != net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT)) return fail("incorrect door swing");
        if (backing != null && result.getValue(BlockStateProperties.HORIZONTAL_FACING) != backing.getOpposite()) {
            return fail("incorrect ladder alignment");
        }
        if (slope != null && (result.getValue(BlockStateProperties.HORIZONTAL_FACING) != slope
                || result.getValue(BlockStateProperties.HALF) != Half.BOTTOM)) return fail("incorrect roof pitch");
        if (slab && result.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.BOTTOM) return fail("incorrect slab height");
        if (timber && FramePalette.post(item) && result.getValue(BlockStateProperties.AXIS) != Direction.Axis.Y) {
            return fail("post not vertical");
        }
        if (block == Blocks.CHEST || block == Blocks.BARREL)
            StockArchive.of(player.level()).placed(player, target);
        if (portableKiln) {
            claims.kilns.placed(player, target);
            Workshop.learn(player.level(), target, true);
        }
        if (!claims.building(target) && !claims.inYard(target)) TrailWalk.shuts(player, target, underfoot ? "step" : "block");
        TrailWalk.changed(level, target);
        if (underfoot) TrailWalk.stone(player, target);
        detail = "placed " + item + " at " + target.toShortString();
        return Outcome.SUCCESS;
    }

    private Outcome trim(EntityPlayerMPFake player, Excavate clear) {
        trimmed = true;
        // An earlier approach may already own this cell. The synchronous cut
        // takes its own claim and releases it before the next placement tick.
        claims.release(this);
        try {
            if (clear.tick(player) != Outcome.SUCCESS) return fail(clear.detail());
        } finally {
            clear.stop(player);
        }
        if (!claims.acquire(player, target, this)) return fail("target claimed");
        return Outcome.RUNNING;
    }

    private BlockHitResult anchor(EntityPlayerMPFake player) {
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)) return null;
        var wall = target.relative(backing);
        var hit = face(player, wall, Vec3.atCenterOf(target).add(backing.getUnitVec3().scale(0.501)), backing);
        if (hit == null || !player.level().getBlockState(target).isAir()
                || !player.level().getBlockState(wall).isFaceSturdy(player.level(), wall, hit.getDirection())) return null;
        return hit;
    }

    private Outcome fail(String cause) {
        detail = "place " + item + " " + cause;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        // A successful click and its receipt are synchronous. Never repeat a jump in midair.
        if (jumpTicks > 0 || player.containerMenu != player.inventoryMenu) return false;
        stop(player);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (walk != null) walk.stop(player);
        claims.release(this);
        if (jumpTicks > 0) Survival.inputs(player).start(ActionType.JUMP, null);
    }
}
