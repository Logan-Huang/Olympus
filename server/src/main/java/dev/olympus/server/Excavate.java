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
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One witnessed surface. Success means an empty cell. Only an inventory recount can credit a drop. */
final class Excavate implements Skill {
    private final Claims claims;
    private final BlockPos pos;
    BlockPos target() { return pos; }
    private boolean blockedByPack;
    boolean blockedByPack() { return blockedByPack; }
    private final BlockState seen;
    private final Vec3 point;
    private enum Kind { ORDINARY, DEBRIS, NETHER_HARVEST, TUNNEL, COLLECTOR, RECLAIM, ESCAPE, PANEL, HAUL, RUNG, BOARD, SPRIG, REED, UNBURY, KILN, GENERATOR, BREACH, OUTCROP }

    /** What this cut is made for, when the tool decides what drops. */
    private String wild;

    static Excavate outcrop(Claims claims, BlockPos pos, BlockState state, Vec3 aim, String wild) {
        if (wild == null ? !state.is(Blocks.CLAY) && !FieldMaterials.source(StudioHarvest.id(state)) : !StudioHarvest.wild(state, wild))
            throw new IllegalArgumentException("Unexpected outcrop");
        var cut = new Excavate(claims, pos, state, aim, Kind.OUTCROP, null);
        cut.wild = wild;
        return cut;
    }

    /** Whatever breaks it fastest, without a silken touch that would change the drop. A free hand does as well. */
    private int handy(EntityPlayerMPFake player) {
        int slot = player.getInventory().getFreeSlot();
        float best = 1;
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.isEnchanted() || !FieldTools.usable(stack) || stack.getDestroySpeed(seen) <= best) continue;
            best = stack.getDestroySpeed(seen);
            slot = i;
        }
        // In a full pack without a tool for it, a block in the hand digs like the bare hand.
        for (int i = 0; slot < 0 && i < 36; i++) if (!player.getInventory().getItem(i).isDamageableItem()) slot = i;
        return slot;
    }
    private FieldKilns.Receipt kiln;
    private ConstructionJob kilnSite;

    /** @param site the building site that packs its own, in its own yard, or null for anybody else */
    static Excavate packKiln(Claims claims, FieldKilns.Receipt receipt, BlockState state, ConstructionJob site) {
        if (!state.is(Blocks.FURNACE)) throw new IllegalArgumentException("Expected a furnace");
        var cut = new Excavate(claims, receipt.at(), state, Vec3.atCenterOf(receipt.at()), Kind.KILN, null);
        cut.kiln = receipt;
        cut.kilnSite = site;
        return cut;
    }
    private final Kind kind;
    private boolean emergencyStair;
    private BlockPos cacheFrom;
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
                || !player.onGround() || player.isInLiquid() || player.isOnFire() || player.isPassenger()
                || !MenuActions.canUseMenu(player) || player.containerMenu != player.inventoryMenu)
            return null;
        var point = Vec3.atBottomCenterOf(feet).add(0, 0.99, 0);
        var hit = Sight.ray(player, point, 2, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, feet) || hit.getDirection() != Direction.UP) return null;
        var state = player.level().getBlockState(feet);
        return loose(state) || player.isInPowderSnow && state.is(Blocks.POWDER_SNOW)
                ? new Excavate(claims, feet, state, point, Kind.UNBURY, null) : null;
    }

    /** Gravel can settle around the eyes too. Only touch the obstructing
     * sand or gravel itself, under the ordinary downward crosshair. */
    static Excavate freeHead(EntityPlayerMPFake player, Claims claims) {
        var eye = player.getEyePosition();
        var head = BlockPos.containing(eye);
        if (!player.isInWall() && !player.isInPowderSnow || !player.onGround() || !head.equals(player.blockPosition().above())
                || claims.inYard(head) || claims.building(head) || !Protection.permits(player, head)) return null;
        var point = eye.add(0, -0.2, 0);
        var hit = Sight.buriedHead(player, head);
        if (!BlockPos.containing(point).equals(head) || hit == null
                || hit.getDirection() != Direction.UP) return null;
        var seen = player.level().getBlockState(head);
        return loose(seen) || player.isInPowderSnow && seen.is(Blocks.POWDER_SNOW)
                ? new Excavate(claims, head, seen, point, Kind.UNBURY, null) : null;
    }

    /** A stranded miner can clear ordinary rock slowly, forfeiting the drop. Never use this for ore. */
    static Excavate escape(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!stairRock(state)) throw new IllegalArgumentException("Expected natural stair rock");
        return new Excavate(claims, pos, state, point, Kind.ESCAPE, null);
    }

    static boolean snowCap(BlockState state) {
        return state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW);
    }

    static Excavate rescue(Claims claims, BlockPos pos, BlockState state, Vec3 point, int pick) {
        boolean guarded = snowCap(state) || state.is(Blocks.DRIPSTONE_BLOCK) && pick >= 0;
        if (!guarded && !stairRock(state) && !soil(state) && !(ore(state) && pick >= 0))
            throw new IllegalArgumentException("Expected a natural stair");
        // Keep haulReady's unstable-neighbor veto even on an emergency
        // climb. A solid dripstone block is distinct from a hanging tip.
        var job = guarded ? haul(claims, pos, state, point)
                : pick < 0 && stairRock(state) ? escape(claims, pos, state, point)
                : new Excavate(claims, pos, state, point);
        job.emergencyStair = true;
        return job;
    }

    // A trapped swimmer can open a single dry tread from a stationary
    // surface cell. No submerged work, floor cuts, ore or bare-hand mining.
    private BlockPos wetOrigin;
    /** Ticks after which a cut without the right tool is given up. */
    static final int WASTE = 320;

    static Excavate wetStep(Claims claims, BlockPos from, BlockPos pos, BlockState state, Vec3 point) {
        int rise = pos.getY() - from.getY();
        int run = pos.atY(from.getY()).distManhattan(from);
        if (!stairRock(state) || !(run == 0 && rise == 2 || run == 1 && (rise == 1 || rise == 2)))
            throw new IllegalArgumentException("Expected one uphill step");
        var job = new Excavate(claims, pos, state, point);
        job.emergencyStair = true;
        job.wetOrigin = from.immutable();
        return job;
    }

    /** The top block of a natural bank that is one too high to climb, dug by a swimmer who keeps to the cell of water beside it. */
    static Excavate bankStep(Claims claims, BlockPos from, BlockPos pos, BlockState state, Vec3 point) {
        if (pos.getY() != from.getY() + 1 || pos.atY(from.getY()).distManhattan(from) != 1) throw new IllegalArgumentException("Expected the bank beside the swimmer");
        var job = new Excavate(claims, pos, state, point).waste();
        job.wetOrigin = from.immutable();
        return job;
    }

    static Excavate haul(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!stairRock(state) && !soil(state) && !snowCap(state) && !state.is(Blocks.DRIPSTONE_BLOCK))
            throw new IllegalArgumentException("Expected an uphill tread");
        return new Excavate(claims, pos, state, point, Kind.HAUL, null);
    }

    // The same full-pack and unstable-neighbour checks as a haul. A stranded
    // miner can be injured, so require ordinary work readiness for every cut.
    static Excavate shaft(Claims claims, BlockPos pos, BlockState state, Vec3 aim) {
        var cut = haul(claims, pos, state, aim);
        cut.emergencyStair = true;
        cut.verticalExit = true;
        return cut;
    }

    private boolean verticalExit;

    static boolean haulSpace(EntityPlayerMPFake p, BlockState state) {
        var drop = state.is(Blocks.STONE) ? Blocks.COBBLESTONE : state.is(Blocks.DEEPSLATE) ? Blocks.COBBLED_DEEPSLATE
                : state.is(Blocks.GRASS_BLOCK) ? Blocks.DIRT : state.getBlock();
        return MenuActions.hasRoom(p, new ItemStack(drop, 4));
    }

    /** A packed miner can hollow a recess beside the occupied tread.
     * Loose ordinary rock stays on the ground if the pack has no room. */
    static Excavate cacheBay(Claims claims, BlockPos from, BlockPos pos, BlockState state, Vec3 aim) {
        if (!stairRock(state) || pos.atY(from.getY()).distManhattan(from) != 1
                || pos.getY() < from.getY() || pos.getY() > from.getY() + 1)
            throw new IllegalArgumentException("Expected adjacent natural rock");
        var cut = new Excavate(claims, pos, state, aim);
        cut.cacheFrom = from.immutable();
        return cut;
    }

    /** A full backpack may still have room for this known, ordinary drop. Leave
     * headroom for the preceding tread's pickups and never assume enchanted loot. */
    private boolean haulReady(EntityPlayerMPFake p) {
        int pick = pick(p, Blocks.STONE.defaultBlockState());
        if (pick < 0 || p.getInventory().getItem(pick).isEnchanted()
                || emergencyStair && !FieldTools.ordinary(p.getInventory().getItem(pick))) return false;
        boolean snow = snowCap(seen);
        if (snow && !pos.atY(p.getBlockY()).equals(p.blockPosition())) return false;
        if (!snow && !stairRock(seen) && !seen.is(Blocks.DIRT) && !seen.is(Blocks.GRASS_BLOCK)
                && !(kind == Kind.HAUL && seen.is(Blocks.DRIPSTONE_BLOCK))) return false;
        // At twelve health or below a miner cannot stop to dig a cache bay.
        // Only a dry uphill rescue through ordinary rock or dirt may leave
        // a new drop behind. Never empty a slot by discarding gear.
        boolean urgent = emergencyStair && wetOrigin == null && bypassFrom == null
                && (p.getHealth() <= 12 || p.getFoodData().getFoodLevel() <= 6);
        // A full load can cross a band of a new rock after both walks
        // failed and no cache fit. Leave only the new uphill cut behind.
        // The same rock stair can cross Y50 mid-haul. Preserve the surface
        // restriction on soil while finishing a bounded ascent through rock.
        // A broken breadcrumb trail uses rescue even for a healthy hauler.
        // Apply the same rule to that dry uphill rock cut below ground.
        boolean rescueRock = emergencyStair && wetOrigin == null && bypassFrom == null
                && p.getBlockY() <= 50 && stairRock(seen);
        boolean loaded = (kind == Kind.HAUL && (p.getBlockY() <= 50 || stairRock(seen)) || rescueRock)
                && Prospect.stone(p) >= 128 && p.getInventory().getFreeSlot() < 0;
        if (!snow && !urgent && !loaded && cacheFrom == null && !haulSpace(p, seen)) return false;
        // Veto visible fluids or unstable material. Never inspect a hidden neighbor.
        for (var dir : Direction.values()) {
            var ray = Sight.ray(p, Vec3.atCenterOf(pos.relative(dir)), Sight.RANGE,
                    net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (ray == null) return false;
            if (ray.getType() == HitResult.Type.MISS) continue;
            var state = p.level().getBlockState(ray.getBlockPos());
            if (!state.getFluidState().isEmpty() || state.is(Blocks.POINTED_DRIPSTONE)
                    || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)
                return false;
        }
        return true;
    }

    static boolean stairRock(BlockState state) {
        return state.is(Blocks.STONE) || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.TUFF) || state.is(Blocks.DEEPSLATE)
                || state.is(Blocks.CINNABAR) || state.is(Blocks.SULFUR);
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

    private boolean crowded;
    /** Whether a body reaches into the space over this block. On a step of a stair that begins a fifth of a block beside its middle. */
    static boolean over(AABB body, BlockPos block) { return body.intersects(new AABB(block.above())); }

    /** It failed because somebody else stood there or in between. A moment later the same cut may well do. */
    boolean crowded() { return crowded; }

    private String inTheWay(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, point, Sight.RANGE);
        if (hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(pos))
            return " past " + p.level().getBlockState(hit.getBlockPos()).getBlock().getDescriptionId() + " at " + hit.getBlockPos().toShortString();
        if (hit == null || hit.getType() == HitResult.Type.MISS) return " with nothing there";
        for (var other : p.level().getEntities(p, new AABB(p.getEyePosition(), point).inflate(0.5), net.minecraft.world.entity.Entity::isPickable)) {
            crowded = true;
            return " past a " + other.getType().toShortString();
        }
        return "";
    }

    static Excavate debris(Claims claims, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.ANCIENT_DEBRIS)) throw new IllegalArgumentException("Expected debris");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.DEBRIS, null);
    }

    static Excavate netherHarvest(Claims claims, BlockPos pos, BlockState state, NetherMaterial material) {
        if (!state.is(material.block)) throw new IllegalArgumentException("Expected " + material.id);
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.NETHER_HARVEST, null);
    }

    /** Plain rock of the Nether in the way of a walking passage. */
    static Excavate netherPassage(Claims claims, BlockPos pos, BlockState state) {
        if (!NetherStep.plain(state)) throw new IllegalArgumentException("Expected plain Nether rock");
        return new Excavate(claims, pos, state, Vec3.atCenterOf(pos), Kind.NETHER_HARVEST, null);
    }

    /** What speeds up a block of the Nether: its own tool, a hoe for everything that grows, or else the hand. */
    private static int netherTool(EntityPlayerMPFake p, BlockState state) {
        if (state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE)) return pick(p, state);
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            // Silk Touch would bring the block of glowstone home whole. That is no loss, but the last uses of such a tool are.
            if (!stack.isDamageableItem() || stack.is(ItemTags.SWORDS) || FieldKit.usesLeft(stack) <= 2 || stack.isEnchanted()) continue;
            float s = stack.getDestroySpeed(state);
            if (s > speed) {
                speed = s;
                best = i;
            }
        }
        if (best >= 0) return best;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) return i;
        for (int i = 0; i < 36; i++) if (!p.getInventory().getItem(i).isDamageableItem()) return i;
        return -1;
    }

    /** Only a witnessed earthen surface in a completed room or the current surveyed floor. */
    static Excavate floor(Claims claims, Interior layout, Interior.Piece tile, BlockState state, StudioFloor project) {
        var pos = tile.at();
        // A project may lay a tile from another side than its room was planned with.
        if (tile.kind() != Interior.Kind.FLOOR || project == null && !layout.pieces().contains(tile)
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

    /** Concrete that has just set in the bath in front of the worker. */
    static Excavate hardened(Claims claims, BlockPos pos, BlockState state, Vec3 point) {
        if (!StudioHarvest.id(state).endsWith("_concrete")) throw new IllegalArgumentException("Expected concrete");
        return new Excavate(claims, pos, state, point, Kind.GENERATOR, null);
    }

    /** The log, pumpkin or fire that this worker has just set down and is done with, or copper that the crew has left to weather. */
    static Excavate worked(Claims claims, BlockPos pos, BlockState state) { return worked(claims, pos, state, Vec3.atCenterOf(pos)); }

    static Excavate worked(Claims claims, BlockPos pos, BlockState state, Vec3 aim) {
        if (!state.is(Blocks.CARVED_PUMPKIN) && !state.is(Blocks.CAMPFIRE) && CopperGrid.stage(StudioHarvest.id(state)) < 0 && SchematicRules.unstripped(StudioHarvest.id(state)) == null)
            throw new IllegalArgumentException("Expected a worked block");
        return new Excavate(claims, pos, state, aim, Kind.GENERATOR, null);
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
        if ((kind == Kind.ORDINARY && !allowed(state) && !state.is(net.minecraft.tags.BlockTags.TERRACOTTA)) || !BlockPos.containing(point).equals(pos))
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
        return brush(state) || state.is(Blocks.SNOW) || soil(state) || loose(state) || ore(state) || stairRock(state)
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.CALCITE)
                || state.is(Blocks.SMOOTH_BASALT) || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.CLAY);
    }

    /** The hills of the badlands are terracotta down to the stone. Anywhere else somebody laid it. */
    static boolean allowed(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        return allowed(state) || state.is(net.minecraft.tags.BlockTags.TERRACOTTA)
                && p.level().getBiome(pos).is(net.minecraft.tags.BiomeTags.IS_BADLANDS);
    }

    static int pick(EntityPlayerMPFake player, BlockState state) {
        var inv = player.getInventory();
        int slot = -1, spare = -1;
        float best = 0, next = 0;
        boolean harvest = ore(state) || state.is(Blocks.NETHER_QUARTZ_ORE);
        int bestFortune = -1;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (!stack.is(ItemTags.PICKAXES) || !stack.isCorrectToolForDrops(state)
                    || stack.getDamageValue() >= stack.getMaxDamage()) continue;
            // Raw materials and gems are the actual objectives. Silk Touch
            // returns the ore itself. Prefer Fortune over a faster plain tool.
            int fortune = 0;
            if (harvest && stack.isEnchanted()) {
                var effects = stack.getEnchantments();
                for (var effect : effects.keySet()) {
                    if (effect.is(Enchantments.SILK_TOUCH)) { fortune = -1; break; }
                    if (effect.is(Enchantments.FORTUNE)) fortune = effects.getLevel(effect);
                }
                if (fortune < 0) continue;
            }
            // Wear a lesser pickaxe out on plain rock before the last of a diamond one. Only that one mines obsidian.
            if (stack.is(net.minecraft.world.item.Items.DIAMOND_PICKAXE) && FieldKit.usesLeft(stack) < FieldKit.PICK_RESERVE
                    && !state.is(net.minecraft.tags.BlockTags.NEEDS_DIAMOND_TOOL)) {
                if (stack.getDestroySpeed(state) > next) {
                    spare = i;
                    next = stack.getDestroySpeed(state);
                }
                continue;
            }
            if (fortune > bestFortune || fortune == bestFortune && stack.getDestroySpeed(state) > best) {
                slot = i;
                best = stack.getDestroySpeed(state);
                bestFortune = fortune;
            }
        }
        return slot >= 0 ? slot : spare;
    }

    private boolean tunnelling;
    /** Nothing has to come out of it. It only has to go, with the fastest tool that the pack has. */
    private boolean waste;
    Excavate waste() { waste = true; return this; }
    Excavate tunnelCut() { tunnelling = true; return this; }

    // Silk Touch lifts a clay block, but the seam collects clay balls.
    static boolean yieldsClayBalls(ItemEnchantments enchantments) {
        return enchantments.keySet().stream().noneMatch(key -> key.is(Enchantments.SILK_TOUCH));
    }

    private boolean equip(EntityPlayerMPFake player) {
        if (kind == Kind.NETHER_HARVEST) {
            int slot = netherTool(player, seen);
            return slot >= 0 && Craft.select(player, slot);
        }
        if (wild != null) return Craft.select(player, WildSource.of(wild).tool() == WildSource.Tool.HAND
                && WildSource.of(wild).shape() == WildSource.Shape.BLOCK ? handy(player) : StudioHarvest.slot(player, wild));
        if (waste || kind == Kind.GENERATOR && !seen.requiresCorrectToolForDrops()) return Craft.select(player, handy(player));
        if (kind == Kind.REED) return Craft.select(player, player.getInventory().getFreeSlot());
        if (kind == Kind.SPRIG) return Craft.select(player, seen.is(net.minecraft.tags.BlockTags.LEAVES)
                ? GardenStock.shears(player) : player.getInventory().getFreeSlot());
        if (kind == Kind.ESCAPE) return pick(player, seen) < 0 && Craft.select(player, player.getInventory().getFreeSlot());
        if (ownLectern != null || kind == Kind.PANEL || kind == Kind.RUNG) {
            for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).is(ItemTags.AXES))
                return Craft.select(player, i);
            return Craft.select(player, player.getInventory().getFreeSlot());
        }
        boolean snowCap = kind == Kind.HAUL && snowCap(seen)
                || kind == Kind.UNBURY && seen.is(Blocks.POWDER_SNOW) || seen.is(Blocks.SNOW);
        if (!snowCap && !soil(seen) && !brush(seen) && !loose(seen) && !seen.is(Blocks.CLAY)) {
            int slot = pick(player, seen);
            if (tunnelling && slot >= 0) {
                var best = player.getInventory().getItem(slot);
                if (best.is(net.minecraft.world.item.Items.IRON_PICKAXE)
                        && (!ore(seen) || !best.isEnchanted())
                        && best.getMaxDamage() - best.getDamageValue() <= MiningReserve.ORE_RESERVE) {
                    for (int i = 0; i < 36; i++) {
                        var stone = player.getInventory().getItem(i);
                        if (stone.is(net.minecraft.world.item.Items.STONE_PICKAXE)
                                && (!ore(seen) || !stone.isEnchanted())
                                && stone.isCorrectToolForDrops(seen) && stone.getDamageValue() < stone.getMaxDamage())
                            return Craft.select(player, i);
                    }
                }
            }
            return slot >= 0 && Craft.select(player, slot);
        }
        var inv = player.getInventory();
        // In a full pack or without a shovel, hand-clear the snow without earning snowballs.
        // A layer of it is gone in half a second by hand, and nobody wants a snowball for each step.
        if (!snowCap || !seen.is(Blocks.SNOW) && MenuActions.hasRoom(player, new ItemStack(Items.SNOWBALL, 4))) {
            boolean plain = kind == Kind.HAUL || emergencyStair && inv.getFreeSlot() < 0;
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(ItemTags.SHOVELS)
                    && (kind != Kind.OUTCROP || !seen.is(Blocks.CLAY) || yieldsClayBalls(inv.getItem(i).getEnchantments()))
                    && (!plain || !inv.getItem(i).isEnchanted() && FieldTools.ordinary(inv.getItem(i))))
                return Craft.select(player, i);
        }
        for (int i = 0; i < 36; i++) if (!inv.getItem(i).isEmpty() && !inv.getItem(i).isDamageableItem())
            return Craft.select(player, i);
        for (int i = 0; i < 36; i++) if (inv.getItem(i).isEmpty()) return Craft.select(player, i);
        return false;
    }

    private boolean appropriate(EntityPlayerMPFake player) {
        if ((kind == Kind.HAUL && snowCap(seen) || seen.is(Blocks.SNOW)) && !player.getMainHandItem().isDamageableItem()) return true;
        return waste || (kind == Kind.ESCAPE ? player.getMainHandItem().isEmpty() : player.hasCorrectToolForDrops(seen));
    }

    // Only the lower half of a witnessed side exit under a patched ceiling
    // can authorize a horizontal rescue cut. It expires on leaving that tile.
    private BlockPos bypassFrom;

    static Excavate sideExit(Claims claims, BlockPos from, BlockPos pos, BlockState state, Vec3 aim, int pick) {
        if (from.getY() != pos.getY() || from.distManhattan(pos) != 1 || !(stairRock(state) || soil(state)))
            throw new IllegalArgumentException("Expected adjacent natural exit");
        var cut = rescue(claims, pos, state, aim, pick);
        cut.bypassFrom = from.immutable();
        return cut;
    }

    private boolean uphill(EntityPlayerMPFake player) {
        int rise = pos.getY() - player.getBlockY();
        int run = pos.atY(player.getBlockY()).distManhattan(player.blockPosition());
        boolean stair = run == 0 && (rise == 2 || (emergencyStair || kind == Kind.HAUL) && rise == 3)
                || run == 1 && rise >= 1 && rise <= 3;
        return (!verticalExit || run == 0 && Farm.ready(player))
                && (bypassFrom == null ? stair : bypassFrom.equals(player.blockPosition()))
                && !claims.inYard(pos) && !claims.building(pos.above())
                && (emergencyStair || player.getHealth() >= 12 && player.getFoodData().getFoodLevel() >= 10);
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (pickupTicks > 0) {
            // The server delays pickup after breaking a block. Don't start
            // the next climb until the loose drop can enter the inventory.
            if (player.isInLiquid() || player.isOnFire() || !player.onGround() || !player.blockPosition().equals(pos)
                    || --pickupTicks == 0) return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        // A house that comes to stand there later goes first. No pit is begun in a yard.
        if (kind != Kind.UNBURY && player.level() == player.level().getServer().overworld() && claims.pits.carries(pos, player.getBlockY())
                && !claims.inYard(pos) && !claims.building(pos)) return fail("part of the stair of a stone pit");
        boolean nether = player.level().dimension() == net.minecraft.world.level.Level.NETHER;
        boolean permitted = switch (kind) {
            case OUTCROP -> player.level() == player.level().getServer().overworld()
                    && !claims.inYard(pos) && !claims.nearSettlement(pos) && !claims.building(pos.above());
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
                    && (player.blockPosition().equals(pos) || player.blockPosition().above().equals(pos)
                    && BlockPos.containing(player.getEyePosition()).equals(pos))
                    && (loose(seen) || player.isInPowderSnow && seen.is(Blocks.POWDER_SNOW)) && !claims.inYard(pos)
                    && player.getBoundingBox().intersects(new AABB(pos));
            case ORDINARY -> player.level() == player.level().getServer().overworld() && allowed(player, pos, seen);
            case RECLAIM, GENERATOR, BREACH -> player.level() == player.level().getServer().overworld();
            case KILN -> player.level() == player.level().getServer().overworld()
                    && !(kilnSite == null ? claims.inYard(pos) : claims.inYard(pos, kilnSite))
                    && MenuActions.hasRoom(player, new ItemStack(Items.FURNACE));
            case PANEL -> player.level() == player.level().getServer().overworld() && claims.inYard(pos)
                    && player.blockPosition().above(2).equals(pos);
            case ESCAPE -> player.level() == player.level().getServer().overworld() && uphill(player);
            case HAUL -> player.level() == player.level().getServer().overworld() && uphill(player) && haulReady(player);
            case DEBRIS -> nether || player.level() == player.level().getServer().overworld();
            case NETHER_HARVEST -> nether && (NetherMaterial.of(seen) != null || NetherStep.plain(seen));
            case COLLECTOR -> nether && pos.getY() == player.getBlockY() - 1;
            case TUNNEL -> nether && player.getBlockY() >= 8 && player.getBlockY() <= 23
                    && (pos.getY() == player.getBlockY() || pos.getY() == player.getBlockY() + 1)
                    && pos.atY(player.getBlockY()).distManhattan(player.blockPosition()) == 1;
        };
        if (++ticks > (waste || kind == Kind.ESCAPE ? WASTE : 160) || wetOrigin == null && !player.onGround() || !player.isAlive()
                || (emergencyStair ? !uphill(player) : kind != Kind.UNBURY
                    && (player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0))
                || !permitted
                || cacheFrom != null && (!cacheFrom.equals(player.blockPosition()) || claims.inYard(pos)
                        || claims.building(pos.above()) || player.getHealth() <= 12
                        || player.getFoodData().getFoodLevel() <= 11 || !haulReady(player))
                || (wetOrigin == null ? player.isInLiquid() : !wetOrigin.equals(player.blockPosition())
                    || !player.isInWater() || player.isUnderWater() || player.isInLava())
                || player.isOnFire()
                || player.isPassenger() || !MenuActions.canUseMenu(player) || player.containerMenu != player.inventoryMenu
                // The plans of the settlement are Overworld coordinates. The same numbers in the Nether are somebody else's hill.
                || (!nether && !clearing && kind != Kind.PANEL && kind != Kind.BOARD && claims.building(pos))
                || !Protection.permits(player, pos) || !claims.acquire(player, pos, this))
            return fail("unsafe or reserved cut");
        // Only a safety veto. Never derive a direction or a target from an unseen entity.
        var space = new AABB(pos.above());
        // A wild flower can occupy the worker's own cell. It provides no footing to remove.
        boolean softPlant = (clearing || wild != null)
                && seen.getCollisionShape(player.level(), pos).isEmpty();
        // One's own feet do not go away by waiting.
        if (kind != Kind.UNBURY && !softPlant && over(player.getBoundingBox(), pos)) return fail("occupied footing");
        if (!player.level().getEntities(player, space, e ->
                e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive() && !e.isSpectator()).isEmpty()) {
            crowded = true;
            return fail("occupied footing");
        }
        if (brush(seen) && seen.hasProperty(net.minecraft.world.level.block.DoublePlantBlock.HALF)) {
            var other = seen.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                    == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            if (!Protection.permits(player, other) || (!clearing && claims.building(other)) || !claims.acquire(player, other, this))
                return fail("protected vegetation");
        }
        boolean overEyes = BlockPos.containing(player.getEyePosition()).equals(pos);
        var hit = kind == Kind.UNBURY && overEyes ? Sight.buriedHead(player, pos) : Sight.aim(player, pos, point);
        // Double grass closes over the eyes of a builder who stands in it.
        if (hit == null && clearing && overEyes) hit = Sight.buriedHead(player, pos);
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
            // Clearing the sand or gravel intersecting our body is urgent. A full
            // pack simply leaves its drop in the world under ordinary pickup rules.
            if (kind != Kind.HAUL && kind != Kind.KILN && kind != Kind.UNBURY && player.getInventory().getFreeSlot() < 0
                    && cacheFrom == null && !(emergencyStair && haulReady(player)) && !(waste && kind == Kind.BREACH)
                    && !(kind == Kind.ORDINARY && ore(seen) && ExposedOre.canStack(player, seen))) {
                blockedByPack = true;
                return fail("need inventory space");
            }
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
        TrailWalk.changed(player.level(), pos);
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
