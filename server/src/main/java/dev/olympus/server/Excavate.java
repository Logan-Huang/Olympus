package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One witnessed surface. Success means an empty cell. Only an inventory recount can credit a drop. */
final class Excavate implements Skill {
    private final Claims claims;
    private final BlockPos pos;
    private final BlockState seen;
    private final Vec3 point;
    private enum Kind { ORDINARY, DEBRIS, TUNNEL, COLLECTOR, RECLAIM, ESCAPE, PANEL, HAUL, RUNG, BOARD, SPRIG, REED, UNBURY, KILN, GENERATOR, BREACH }
    private FieldKilns.Receipt kiln;

    static Excavate packKiln(Claims claims, FieldKilns.Receipt receipt, BlockState state) {
        if (!state.is(Blocks.FURNACE)) throw new IllegalArgumentException("Expected a furnace");
        var cut = new Excavate(claims, receipt.at(), state, Vec3.atCenterOf(receipt.at()), Kind.KILN, null);
        cut.kiln = receipt;
        return cut;
    }
    private final Kind kind;
    private boolean emergencyStair;
    private final net.minecraft.world.level.block.entity.BlockEntity ownLectern;
    private boolean clearing;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private int ticks;
    private int pickupTicks;
    private String detail;

    Excavate(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        this(claims, pos, state, point, Kind.ORDINARY, null);
    }

    /** A falling block can settle around a player's legs while the head stays clear.
     * Require its exposed top face in the actual feet cell. Never dig out the floor. */
    static Excavate freeFeet(EntityPlayerMPFake player, Claims claims) {
        var feet = player.blockPosition();
        if (claims.inYard(feet) || claims.building(feet) || !Protection.permits(player, feet)
                || !player.onGround() || !Farm.ready(player) || player.getInventory().getFreeSlot() < 0)
            return null;
        var point = Vec3.atBottomCenterOf(feet).add(0, 0.99, 0);
        var hit = Sight.ray(player, point, 2, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, feet) || hit.getDirection() != Direction.UP) return null;
        var state = player.level().getBlockState(feet);
        return loose(state) ? new Excavate(claims, feet, state, point, Kind.UNBURY, null) : null;
    }

    /** A stranded miner can clear ordinary rock slowly, forfeiting the drop. Never use this for ore. */
    static Excavate escape(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!stairRock(state)) throw new IllegalArgumentException("Expected natural stair rock");
        return new Excavate(claims, pos, state, point, Kind.ESCAPE, null);
    }

    static Excavate rescue(Claims claims, BlockPos pos, BlockState state, Vec3 point, int pick) {
        if (!stairRock(state) && !soil(state) && !(ore(state) && pick >= 0))
            throw new IllegalArgumentException("Expected a natural stair");
        var job = pick < 0 && stairRock(state) ? escape(claims, pos, state, point)
                : new Excavate(claims, pos, state, point);
        job.emergencyStair = true;
        return job;
    }

    static Excavate haul(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!stairRock(state) && !soil(state)) throw new IllegalArgumentException("Expected an uphill tread");
        return new Excavate(claims, pos, state, point, Kind.HAUL, null);
    }

    /** A full backpack may still have room for this known, ordinary drop. Leave
     * headroom for the preceding tread's pickups and never assume enchanted loot. */
    private boolean haulReady(EntityPlayerMPFake p) {
        int pick = pick(p, Blocks.STONE.defaultBlockState());
        if (pick < 0 || p.getInventory().getItem(pick).isEnchanted()) return false;
        if (!stairRock(seen) && !seen.is(Blocks.DIRT) && !seen.is(Blocks.GRASS_BLOCK)) return false;
        var drop = seen.is(Blocks.STONE) ? Blocks.COBBLESTONE : seen.is(Blocks.DEEPSLATE) ? Blocks.COBBLED_DEEPSLATE
                : seen.is(Blocks.GRASS_BLOCK) ? Blocks.DIRT : seen.getBlock();
        if (!MenuActions.hasRoom(p, new ItemStack(drop, 4))) return false;
        // Veto visible fluids or unstable material. Never inspect a hidden neighbor.
        for (var dir : Direction.values()) {
            var ray = Sight.ray(p, Vec3.atCenterOf(pos.relative(dir)), Sight.RANGE,
                    net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (ray == null) return false;
            if (ray.getType() == HitResult.Type.MISS) continue;
            var state = p.level().getBlockState(ray.getBlockPos());
            if (!state.getFluidState().isEmpty() || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)
                return false;
        }
        return true;
    }

    static boolean stairRock(BlockState state) {
        return state.is(Blocks.STONE) || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.TUFF) || state.is(Blocks.DEEPSLATE);
    }

    /** A stronghold search may cut the natural rock of its stair and, once found, the stronghold's own masonry. */
    static Excavate breach(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!breachable(state)) throw new IllegalArgumentException("Expected rock or stronghold masonry");
        return new Excavate(claims, pos, state, point, Kind.BREACH, null);
    }

    static boolean masonry(BlockState state) {
        return state.is(Blocks.STONE_BRICKS) || state.is(Blocks.MOSSY_STONE_BRICKS) || state.is(Blocks.CRACKED_STONE_BRICKS)
                || state.is(Blocks.CHISELED_STONE_BRICKS) || state.is(Blocks.INFESTED_STONE_BRICKS)
                || state.is(Blocks.INFESTED_MOSSY_STONE_BRICKS) || state.is(Blocks.INFESTED_CRACKED_STONE_BRICKS)
                || state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS) || state.is(Blocks.STONE_BRICK_STAIRS)
                || state.is(Blocks.STONE_BRICK_SLAB) || state.is(Blocks.SMOOTH_STONE_SLAB) || state.is(Blocks.IRON_BARS);
    }

    static boolean breachable(BlockState state) {
        return allowed(state) || masonry(state) || state.is(Blocks.SPAWNER) || state.is(Blocks.CALCITE)
                || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.SMOOTH_BASALT) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.MOSSY_COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE)
                || state.is(Blocks.INFESTED_STONE) || state.is(Blocks.INFESTED_DEEPSLATE) || state.is(Blocks.INFESTED_COBBLESTONE);
    }

    private String inTheWay(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, point, Sight.RANGE);
        if (hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(pos))
            return " past " + p.level().getBlockState(hit.getBlockPos()).getBlock().getDescriptionId() + " at " + hit.getBlockPos().toShortString();
        if (hit == null || hit.getType() == HitResult.Type.MISS) return " with nothing there";
        for (var other : p.level().getEntities(p, new AABB(p.getEyePosition(), point).inflate(0.5), net.minecraft.world.entity.Entity::isPickable))
            return " past a " + other.getType().toShortString();
        return "";
    }

    static Excavate debris(Claims claims, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.ANCIENT_DEBRIS)) throw new IllegalArgumentException("Expected debris");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.DEBRIS, null);
    }

    /** Only a witnessed earthen surface in a completed room or the current surveyed floor. */
    static Excavate floor(Claims claims, Interior layout, Interior.Piece tile, BlockState state, StudioFloor project) {
        var pos = tile.at();
        if (tile.kind() != Interior.Kind.FLOOR || !layout.pieces().contains(tile)
                || pos.getY() != layout.door().getY() - 1
                || (project == null ? !claims.building(pos) || claims.inYard(pos) : !project.owns(tile))
                || !(state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)))
            throw new IllegalArgumentException("Expected an exposed earthen floor");
        var cut = new Excavate(claims, pos, state, Vec3.atBottomCenterOf(pos).add(0, 0.99, 0), Kind.BOARD, null);
        cut.projectFloor = project != null;
        return cut;
    }

    private boolean projectFloor;

    static Excavate tunnel(Claims claims, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.NETHERRACK)) throw new IllegalArgumentException("Expected netherrack");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.TUNNEL, null);
    }

    /** Only the two shallow storage sockets of an explicitly requested Nether collector. */
    static Excavate forCollector(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!state.is(Blocks.NETHERRACK) && !state.is(Blocks.BLACKSTONE))
            throw new IllegalArgumentException("Expected a Nether surface");
        return new Excavate(claims, pos, state, point, Kind.COLLECTOR, null);
    }

    /** Stone that a lava and water generator just formed. The caller stands at the machine and sees the cell. */
    static Excavate generated(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!state.is(Blocks.COBBLESTONE) && !state.is(Blocks.STONE) && !state.is(Blocks.BASALT))
            throw new IllegalArgumentException("Expected generated stone");
        return new Excavate(claims, pos, state, point, Kind.GENERATOR, null);
    }

    static Excavate reed(Claims claims, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.SUGAR_CANE)) throw new IllegalArgumentException("Expected sugar cane");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.REED, null);
    }

    static Excavate sprig(Claims claims, GardenStock.Shoot source) {
        if (!GardenStock.natural(source.seen())) throw new IllegalArgumentException("Expected a natural cutting");
        return new Excavate(claims, source.pos(), source.seen(), source.point(), Kind.SPRIG, null);
    }

    static Excavate panel(Claims claims, BlockPos pos, BlockState state, EntranceReturn receipt) {
        if (!claims.inYard(pos) || !receipt.ownsPanel(pos, state))
            throw new IllegalArgumentException("Expected an obsolete paid ceiling panel");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.PANEL, null);
    }

    static Excavate rung(Claims claims, BlockPos pos, BlockState state, Vec3 point, GalleryAccess owner) {
        if (!claims.inYard(pos) || claims.building(pos) || !owner.paid(pos, state))
            throw new IllegalArgumentException("Expected own temporary ladder");
        return new Excavate(claims, pos, state, point, Kind.RUNG, null);
    }

    static Excavate reclaim(Claims claims, BlockPos pos, BlockState state,
                            net.minecraft.world.level.block.entity.BlockEntity station) {
        if (station == null || !state.is(Blocks.LECTERN)) throw new IllegalArgumentException("Expected own station");
        return new Excavate(claims, pos, state, Vec3.atBottomCenterOf(pos).add(0, 0.81, 0), Kind.RECLAIM, station);
    }

    private Excavate(Claims claims, BlockPos pos, BlockState state, Vec3 point, Kind kind,
                     net.minecraft.world.level.block.entity.BlockEntity station) {
        if ((kind == Kind.ORDINARY && !allowed(state)) || !BlockPos.containing(point).equals(pos))
            throw new IllegalArgumentException("Invalid cut");
        this.kind = kind;
        this.ownLectern = station;
        this.claims = claims;
        this.pos = pos.immutable();
        this.seen = state;
        this.point = point;
        detail = "mining " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()
                + " at " + pos.toShortString();
    }

    Excavate forPlacement() {
        if (!NavigationTerrain.cover(seen)) throw new IllegalStateException("Only dry cover can be replaced");
        clearing = true;
        return this;
    }

    static boolean soil(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL) || state.is(Blocks.MOSS_BLOCK);
    }

    static boolean ore(BlockState state) {
        return state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)
                || state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)
                || state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE)
                || state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)
                || state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)
                || state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE)
                || state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE);
    }

    static boolean loose(BlockState state) {
        return state.is(Blocks.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.RED_SAND);
    }

    boolean maySettle() { return loose(seen); }

    static boolean brush(BlockState state) {
        return NavigationTerrain.cover(state) || state.is(Blocks.WILDFLOWERS) || state.is(Blocks.PINK_PETALS)
                || state.is(Blocks.MOSS_CARPET);
    }

    static boolean allowed(BlockState state) {
        return brush(state) || soil(state) || loose(state) || ore(state) || stairRock(state)
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.CALCITE)
                || state.is(Blocks.SMOOTH_BASALT) || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.CLAY);
    }

    static int pick(EntityPlayerMPFake player, BlockState state) {
        var inv = player.getInventory();
        int slot = -1, spare = -1;
        float best = 0, next = 0;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (!stack.is(ItemTags.PICKAXES) || !stack.isCorrectToolForDrops(state) || stack.getDamageValue() >= stack.getMaxDamage()) continue;
            float speed = stack.getDestroySpeed(state);
            // Wear a lesser pickaxe out on plain rock before the last of a diamond one. Only that one mines obsidian.
            if (stack.is(net.minecraft.world.item.Items.DIAMOND_PICKAXE) && FieldKit.usesLeft(stack) < FieldKit.PICK_RESERVE
                    && !state.is(net.minecraft.tags.BlockTags.NEEDS_DIAMOND_TOOL)) {
                if (speed > next) {
                    spare = i;
                    next = speed;
                }
            } else if (speed > best) {
                slot = i;
                best = speed;
            }
        }
        return slot >= 0 ? slot : spare;
    }

    private boolean equip(EntityPlayerMPFake player) {
        if (kind == Kind.REED) return Craft.select(player, player.getInventory().getFreeSlot());
        if (kind == Kind.SPRIG) return Craft.select(player, seen.is(net.minecraft.tags.BlockTags.LEAVES)
                ? GardenStock.shears(player) : player.getInventory().getFreeSlot());
        if (kind == Kind.ESCAPE) return pick(player, seen) < 0 && Craft.select(player, player.getInventory().getFreeSlot());
        if (ownLectern != null || kind == Kind.PANEL || kind == Kind.RUNG) {
            for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).is(ItemTags.AXES))
                return Craft.select(player, i);
            return Craft.select(player, player.getInventory().getFreeSlot());
        }
        if (!soil(seen) && !brush(seen) && !loose(seen) && !seen.is(Blocks.CLAY)) {
            int slot = pick(player, seen);
            return slot >= 0 && Craft.select(player, slot);
        }
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(ItemTags.SHOVELS)
                && (kind != Kind.HAUL || !inv.getItem(i).isEnchanted())) return Craft.select(player, i);
        for (int i = 0; i < 36; i++) if (!inv.getItem(i).isEmpty() && !inv.getItem(i).isDamageableItem())
            return Craft.select(player, i);
        for (int i = 0; i < 36; i++) if (inv.getItem(i).isEmpty()) return Craft.select(player, i);
        return false;
    }

    private boolean appropriate(EntityPlayerMPFake player) {
        return kind == Kind.ESCAPE ? player.getMainHandItem().isEmpty() : player.hasCorrectToolForDrops(seen);
    }

    private boolean uphill(EntityPlayerMPFake player) {
        int rise = pos.getY() - player.getBlockY();
        int run = pos.atY(player.getBlockY()).distManhattan(player.blockPosition());
        return (run == 0 && (rise == 2 || emergencyStair && rise == 3) || run == 1 && rise >= 1 && rise <= 3)
                && !claims.inYard(pos) && !claims.building(pos.above())
                && (emergencyStair || player.getHealth() >= 12 && player.getFoodData().getFoodLevel() >= 10);
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (pickupTicks > 0) {
            // The server delays pickup after breaking a block. Don't start
            // the next climb until the loose drop can enter the inventory.
            if (!Farm.ready(player) || !player.onGround() || !player.blockPosition().equals(pos)
                    || --pickupTicks == 0) return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        boolean nether = player.level().dimension() == net.minecraft.world.level.Level.NETHER;
        boolean permitted = switch (kind) {
            case REED -> BookCane.upper(player, claims, pos);
            case SPRIG -> player.level() == player.level().getServer().overworld()
                    && !claims.inYard(pos) && GardenStock.natural(seen);
            case BOARD -> player.level() == player.level().getServer().overworld()
                    && player.getBlockY() == pos.getY() + 1
                    && (projectFloor ? claims.activeFloor(pos) : claims.building(pos) && !claims.inYard(pos))
                    && player.getInventory().getFreeSlot() >= 0;
            case RUNG -> player.level() == player.level().getServer().overworld() && claims.inYard(pos)
                    && !Place.occupied(player, pos);
            case UNBURY -> player.level() == player.level().getServer().overworld()
                    && player.blockPosition().equals(pos) && loose(seen) && !claims.inYard(pos)
                    && player.getBoundingBox().intersects(new AABB(pos));
            case ORDINARY, RECLAIM, GENERATOR, BREACH -> player.level() == player.level().getServer().overworld();
            case KILN -> player.level() == player.level().getServer().overworld() && !claims.inYard(pos)
                    && MenuActions.hasRoom(player, new ItemStack(Items.FURNACE));
            case PANEL -> player.level() == player.level().getServer().overworld() && claims.inYard(pos)
                    && player.blockPosition().above(2).equals(pos);
            case ESCAPE -> player.level() == player.level().getServer().overworld() && uphill(player);
            case HAUL -> player.level() == player.level().getServer().overworld() && uphill(player) && haulReady(player);
            case DEBRIS -> nether || player.level() == player.level().getServer().overworld();
            case COLLECTOR -> nether && pos.getY() == player.getBlockY() - 1;
            case TUNNEL -> nether && player.getBlockY() >= 8 && player.getBlockY() <= 23
                    && (pos.getY() == player.getBlockY() || pos.getY() == player.getBlockY() + 1)
                    && pos.atY(player.getBlockY()).distManhattan(player.blockPosition()) == 1;
        };
        if (++ticks > (kind == Kind.ESCAPE ? 320 : 160) || !player.onGround() || !player.isAlive()
                || (emergencyStair ? !uphill(player) : player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0)
                || !permitted
                || player.isInLiquid() || player.isOnFire()
                || player.isPassenger() || !MenuActions.canUseMenu(player) || player.containerMenu != player.inventoryMenu
                || (!clearing && kind != Kind.PANEL && kind != Kind.BOARD && claims.building(pos))
                || !Protection.permits(player, pos) || !claims.acquire(player, pos, this))
            return fail("unsafe or reserved cut");
        // Only a safety veto. Never derive a direction or a target from an unseen entity.
        var space = new AABB(pos.above());
        if (kind != Kind.UNBURY && player.getBoundingBox().intersects(space)
                || !player.level().getEntities(player, space, e ->
                e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive() && !e.isSpectator()).isEmpty())
            return fail("occupied footing");
        if (brush(seen) && seen.hasProperty(net.minecraft.world.level.block.DoublePlantBlock.HALF)) {
            var other = seen.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                    == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            if (!Protection.permits(player, other) || (!clearing && claims.building(other)) || !claims.acquire(player, other, this))
                return fail("protected vegetation");
        }
        var hit = Sight.aim(player, pos, point);
        if (hit == null || kind == Kind.UNBURY && hit.getDirection() != Direction.UP)
            return fail("cannot aim at " + pos.toShortString() + inTheWay(player));
        var current = player.level().getBlockState(pos);
        if (kind == Kind.KILN && !kiln.valid(player)) return fail("field furnace changed or in use");
        // Vanilla lights redstone ore on the first swing. This change preserves the same block,
        // drop rules and hardness. Keep rejecting every other target change.
        if (current != seen && !((seen.is(Blocks.REDSTONE_ORE) || seen.is(Blocks.DEEPSLATE_REDSTONE_ORE))
                && current == seen.cycle(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)))
            return fail("surface changed at " + pos.toShortString());
        if (ownLectern != null && (player.level().getBlockEntity(pos) != ownLectern
                || seen.getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK)))
            return fail("lectern replaced or in use");
        // A drop from the preceding tread or rung can fill the empty hand mid-swing.
        // Restart from zero only for that expected pickup. Changed tools still cancel.
        if (side != null && tool.isEmpty() && ((soil(seen) || kind == Kind.ESCAPE)
                && player.getMainHandItem().is(net.minecraft.world.item.Items.DIRT)
                || kind == Kind.RUNG && player.getMainHandItem().is(net.minecraft.world.item.Items.LADDER))) {
            send(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            return Outcome.RUNNING;
        }
        if (side == null) {
            if (kind != Kind.HAUL && kind != Kind.KILN && player.getInventory().getFreeSlot() < 0
                    && !(emergencyStair && haulReady(player))
                    && !(kind == Kind.ORDINARY && ore(seen) && ExposedOre.canStack(player, seen)))
                return fail("need inventory space");
            if (!equip(player) || !appropriate(player)) return fail("need appropriate tool");
            tool = player.getMainHandItem().copy();
            side = hit.getDirection();
            boolean instant = seen.getDestroyProgress(player, player.level(), pos) >= 1;
            send(player, Action.START_DESTROY_BLOCK);
            if (instant) {
                player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                side = null;
                return verify(player);
            }
        } else {
            if (!ItemStack.isSameItemSameComponents(tool, player.getMainHandItem()) || !appropriate(player))
                return fail("tool changed");
            float speed = seen.getDestroyProgress(player, player.level(), pos);
            if (!Float.isFinite(speed) || speed <= 0) return fail("unbreakable");
            progress += speed;
        }
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) return Outcome.RUNNING;
        send(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        return verify(player);
    }

    private Outcome verify(EntityPlayerMPFake player) {
        var check = Sight.ray(player, point);
        if (check == null || check.getType() != HitResult.Type.MISS || !player.level().getBlockState(pos).isAir())
            return fail("break rejected or filled");
        if (kind == Kind.UNBURY) {
            pickupTicks = 14;
            detail = "collecting the loose block";
            return Outcome.RUNNING;
        }
        return Outcome.SUCCESS;
    }

    private void send(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, side, 0));
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        stop(player);
        progress = 0;
        tool = null;
        ticks = 0;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (side != null) send(player, Action.ABORT_DESTROY_BLOCK);
        side = null;
        claims.release(this);
    }
}
