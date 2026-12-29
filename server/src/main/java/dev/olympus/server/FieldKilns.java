package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.world.inventory.AbstractFurnaceMenu.FUEL_SLOT;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.INGREDIENT_SLOT;

/** Only verified field installations or an operator's specific request are portable.
 * Replacing a furnace at the same coordinates revokes both permissions. */
final class FieldKilns {
    private static final long PORTABLE = Long.MIN_VALUE;
    private final KilnLoads loads;
    private final Map<BlockPos,Long> observed = new LinkedHashMap<>();
    private record Request(java.lang.ref.WeakReference<FurnaceBlockEntity> furnace, long expires) {}
    private final LinkedHashMap<BlockPos,Request> requested = new LinkedHashMap<>();

    FieldKilns(KilnLoads loads) { this.loads = loads; }

    void cancelRequests() { requested.clear(); }

    String authorize(Claims claims, ServerPlayer operator) {
        var hit = Sight.ray(operator, operator.getEyePosition().add(operator.getLookAngle().scale(5)));
        if (hit == null || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK)
            throw new IllegalStateException("Aim at an empty field furnace within reach.");
        var at = hit.getBlockPos().immutable();
        if (!operator.isWithinBlockInteractionRange(at,0) || !Protection.permits(operator,at)
                || claims.building(at) || claims.inYard(at)
                || !(operator.level().getBlockEntity(at) instanceof FurnaceBlockEntity oven))
            throw new IllegalStateException("Choose a reachable furnace outside a building or work yard.");
        long now = operator.level().getGameTime();
        requested.put(at,new Request(new java.lang.ref.WeakReference<>(oven),now+2400));
        if (requested.size()>32) requested.pollFirstEntry();
        remember(operator,at);
        observed.put(at,now);
        return "Requested pickup at "+at.toShortString()+". A nearby worker with a pick can pack it if empty within two minutes.";
    }

    void placed(EntityPlayerMPFake p, BlockPos pos) {
        if (p.level() != p.level().getServer().overworld() || !(p.level().getBlockEntity(pos) instanceof FurnaceBlockEntity oven))
            return;
        ((StorageMark) oven).olympus$placed(PORTABLE);
        oven.setChanged();
        loads.placed(p.getUUID(), SiteKiln.cell(pos), SiteKiln.cell(p.blockPosition()), p.level().getServer().getTickCount());
        var site = loads.site(SiteKiln.cell(pos));
        KilnArchive.of(p.level()).add(pos, site == null ? pos : SiteKiln.pos(site), p.blockPosition());
        remember(p, pos);
    }

    /** A furnace that a worker of the crew set down for the work. */
    static boolean crews(net.minecraft.world.level.Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof FurnaceBlockEntity oven && ((StorageMark) oven).olympus$placement() == PORTABLE;
    }

    /** The crew shut it with a load inside and nobody has touched it since. The receipt says nothing of what is in it. */
    static boolean left(net.minecraft.world.level.Level level, BlockPos pos) {
        if (!crews(level, pos)) return false;
        var mark = (StorageMark) level.getBlockEntity(pos);
        return mark.olympus$load() != 0 && mark.olympus$load() == mark.olympus$revision() + 1;
    }

    static void leave(net.minecraft.world.level.Level level, BlockPos pos, boolean loaded) {
        if (!crews(level, pos)) return;
        var oven = level.getBlockEntity(pos);
        ((StorageMark) oven).olympus$load(loaded ? ((StorageMark) oven).olympus$revision() + 1 : 0);
        level.blockEntityChanged(pos);
    }

    /** One from before a restart that a site uses again. Somebody without other work packs it once the site is done with it. */
    void adopted(EntityPlayerMPFake p, BlockPos pos) { remember(p, pos); }

    private void remember(ServerPlayer p, BlockPos pos) {
        observed.putIfAbsent(pos.immutable(), p.level().getGameTime()+80);
        if (observed.size()>128) observed.remove(observed.keySet().iterator().next());
    }

    private boolean portable(EntityPlayerMPFake p, BlockPos pos) {
        if (!(p.level().getBlockEntity(pos) instanceof FurnaceBlockEntity oven)) return false;
        if (((StorageMark) oven).olympus$placement()==PORTABLE) return true;
        var job=requested.get(pos);
        return job!=null && job.expires()>p.level().getGameTime() && job.furnace().get()==oven;
    }

    record Receipt(BlockPos at, FurnaceBlockEntity oven, long revision) {
        // A veto on a changed station, never a source of inventory information.
        boolean valid(EntityPlayerMPFake p) {
            return p.level().getBlockEntity(at)==oven && !oven.isRemoved() && oven.isEmpty()
                    && ((StorageMark)oven).olympus$revision()==revision
                    && p.level().players().stream().noneMatch(other -> other.containerMenu instanceof FurnaceMenu menu
                            && menu.getSlot(INGREDIENT_SLOT).container==oven);
        }
    }

    /** When each of the crew looks round for a furnace again that nobody remembers. */
    private final Map<UUID,Long> looked = new HashMap<>();
    private static final int LOOK = 80;

    /**
     * Every 80 ticks at the most, whenever somebody asks. It hung on the tick and the number of the player before. The crew asks at every twentieth tick, and
     * at those the sum was odd for half of them, so they never looked.
     */
    static boolean looks(Map<UUID,Long> looked, UUID who, long now) {
        if (looked.getOrDefault(who, now) > now) return false;
        looked.put(who, now + LOOK);
        return true;
    }

    Skill collect(Tasks tasks, EntityPlayerMPFake p) {
        if (p.level()!=p.level().getServer().overworld() || !p.onGround() || !Farm.ready(p)
                || !MenuActions.hasRoom(p,new ItemStack(Items.FURNACE))
                || Excavate.pick(p,Blocks.FURNACE.defaultBlockState())<0) return null;
        long now = p.level().getGameTime();
        var claims = tasks.claims();
        // Those beside a house stay for the next one.
        tasks.homes.recall(p.level());
        // Relearn a marked station after a restart only through a visible face.
        if (looks(looked, p.getUUID(), now)) {
            var pos = Workshop.visible(p, Blocks.FURNACE, at -> !observed.containsKey(at) && portable(p, at));
            if (pos != null) remember(p,pos);
        }
        BlockPos nearest = null;
        double best=16*16;
        for (var record:observed.entrySet()) {
            var at=record.getKey();
            double dist=p.blockPosition().distSqr(at);
            if (record.getValue()>now || dist>=best || sought(at, now) || loads.keeps(SiteKiln.cell(at), p.level().getServer().getTickCount(), site -> open(tasks, site) || tasks.homes.hearth(site) != null)
                    || claims.building(at) || claims.inYard(at)
                    || !Protection.permits(p,at) || !Sight.sees(p,at) || !portable(p,at)) continue;
            best=dist;
            nearest=at;
        }
        if (nearest==null) return abandoned(tasks, p, now);
        // Filled for a site that nobody remembers, for example from before a restart. Only an empty furnace can be packed.
        if (left(p.level(), nearest)) {
            observed.put(nearest, now + 200);
            var archive = KilnArchive.of(p.level());
            var stand = archive.at(nearest);
            if (stand == null) {
                // A site near here may have been stopped by the restart and come back for its load.
                if (tasks.homes.runningNear(nearest, FAR)) return null;
                archive.add(nearest, nearest, nearest.relative(p.level().getBlockState(nearest)
                        .getValue(net.minecraft.world.level.block.FurnaceBlock.FACING)));
                stand = archive.at(nearest);
            } else if (open(tasks, SiteKiln.cell(stand.site()))) return null;
            return clear(tasks, stand, now);
        }
        // Farther off by the way that the crew knows. A straight line ends at the first corner.
        var known=KilnArchive.of(p.level()).at(nearest);
        if (known!=null && best>4*4) {
            observed.put(nearest,now+200);
            return clear(tasks, known, null, now);
        }
        var job=new Pack(claims,nearest,null);
        if (!claims.acquire(p,nearest,job)) return null;
        // One that a player cooks in is full each time. Somebody walked there and opened it every 200 ticks.
        observed.put(nearest,later(nearest,now));
        underway.put(nearest,now+WAY);
        return job;
    }

    /** Walk to the closest furnace of a site that has ended, was stopped or did not come back after a restart. */
    private static final int FAR = 64, STARTUP = 1200;
    /** When to try a furnace again. It may still burn, so the first wait is short, and each one is twice as long as the last. */
    private static final int AGAIN = 300, DOUBLED = 6;
    private record Retry(long until, int tries) {}
    private final Map<BlockPos,Retry> retry = new java.util.HashMap<>();

    /** Furnaces that somebody is on the way to, and until when at the latest. Nobody else sets out for one, whatever sent
     * the first. The entry goes when that job ends. */
    private final Map<BlockPos,Long> underway = new java.util.HashMap<>();
    private static final int WAY = 1200;

    private boolean sought(BlockPos at, long now) { return underway.getOrDefault(at, 0L) > now; }

    /** Pause before the crew of a site tries again, and how long after its last block a site waits for its furnaces. */
    private static final int SOON = 100;
    /** A row of nine takes 230 when each of the crew leaves one to a mate for a while or comes back to it after {@link #SOON}. */
    static final int LAST = 300;

    /** The furnaces that this site set down and no other uses. One in the yard of another crew is theirs to walk round and
     * waits until they are done. At most {@link KilnArchive#LIMIT}. */
    private java.util.List<KilnArchive.Stand> own(Claims claims, net.minecraft.server.level.ServerLevel level, ConstructionJob job, BlockPos site) {
        if (level != level.getServer().overworld()) return java.util.List.of();
        var archive = KilnArchive.of(level);
        var cell = SiteKiln.cell(site);
        var own = new java.util.ArrayList<KilnArchive.Stand>();
        for (var stand : archive.stands()) if (loads.belongs(SiteKiln.cell(stand.at()), SiteKiln.cell(stand.site()), cell)) {
            // Like a step of the scaffold that is gone. A player's own in its place is not ours either.
            if (level.isLoaded(stand.at()) && !crews(level, stand.at())) archive.remove(stand.at());
            else if (!claims.inYard(stand.at(), job)) own.add(stand);
        }
        return own;
    }

    /** Whether a furnace of this site still stands. */
    boolean standing(Claims claims, net.minecraft.server.level.ServerLevel level, ConstructionJob job, BlockPos site) {
        return !own(claims, level, job, site).isEmpty();
    }

    /** Carries a pickaxe and has room for a furnace. */
    static boolean able(EntityPlayerMPFake p) {
        return MenuActions.hasRoom(p, new ItemStack(Items.FURNACE)) && Excavate.pick(p, Blocks.FURNACE.defaultBlockState()) >= 0;
    }

    /** The nearest furnace of a site that has nothing left to smelt, for a worker without a block to lay. Null while somebody is at
     * them, or while they burn. Once every block stands nobody waits for a fire, and what is in it comes out as it is.
     * @param stands every block of the house does */
    Skill strike(Tasks tasks, EntityPlayerMPFake p, ConstructionJob job, BlockPos site, boolean stands) {
        var stand = due(tasks, p, job, site, stands);
        if (stand == null) return null;
        long now = p.level().getGameTime();
        retry.put(stand.at(), new Retry(now + SOON, 0));
        return clear(tasks, stand, job, now);
    }

    /** The furnace that {@link #strike} would send this worker to. */
    KilnArchive.Stand due(Tasks tasks, EntityPlayerMPFake p, ConstructionJob job, BlockPos site, boolean stands) {
        if (!p.onGround() || !Farm.ready(p) || !able(p)) return null;
        long now = p.level().getGameTime();
        int tick = p.level().getServer().getTickCount();
        KilnArchive.Stand next = null;
        double best = FAR * FAR;
        for (var stand : own(tasks.claims(), p.level(), job, site)) {
            var at = stand.at();
            var cell = SiteKiln.cell(at);
            double dist = at.distSqr(p.blockPosition());
            if (dist >= best || sought(at, now) || loads.visited(cell) || !stands && loads.cooking(cell, tick)
                    || retry.containsKey(at) && retry.get(at).until() > now
                    || !Protection.permits(p, at) || !(stands && loads.known(cell)) && loads.smelts(cell, burns(p, at))) continue;
            best = dist;
            next = stand;
        }
        return next;
    }

    /** The furnaces that a finished site still waits for, and what keeps the next one away from each. For the log. */
    java.util.List<String> kept(Claims claims, net.minecraft.server.level.ServerLevel level, ConstructionJob job, BlockPos site) {
        long now = level.getGameTime();
        return own(claims, level, job, site).stream().map(stand -> stand.at().toShortString().replace(" ", "") + (sought(stand.at(), now) ? ":underway"
                : loads.visited(SiteKiln.cell(stand.at())) ? ":visited" : retry.containsKey(stand.at()) && retry.get(stand.at()).until() > now
                ? ":again in " + (retry.get(stand.at()).until() - now) : ":free")).toList();
    }

    /** Alight, for whoever sees it. */
    private static boolean burns(EntityPlayerMPFake p, BlockPos at) {
        return Sight.sees(p, at) && p.level().getBlockState(at).getValue(net.minecraft.world.level.block.FurnaceBlock.LIT);
    }

    private Skill clear(Tasks tasks, KilnArchive.Stand stand, ConstructionJob job, long now) {
        underway.values().removeIf(until -> until <= now);
        underway.put(stand.at(), now + WAY);
        return new KilnClear(tasks, stand, () -> new Pack(tasks.claims(), stand.at(), job), () -> underway.remove(stand.at()));
    }

    private Skill clear(Tasks tasks, KilnArchive.Stand stand, long now) {
        later(stand.at(), now);
        return clear(tasks, stand, null, now);
    }

    /** When somebody tries this furnace again, unless it is packed by then. */
    private long later(BlockPos at, long now) {
        if (retry.size() > KilnArchive.LIMIT) retry.clear();
        int tries = retry.containsKey(at) ? retry.get(at).tries() : 0;
        long until = now + pause(tries);
        retry.put(at, new Retry(until, tries + 1));
        return until;
    }

    /** Ticks until the next try after so many before. */
    static long pause(int tries) { return (long) AGAIN << Math.min(tries, DOUBLED); }

    private static boolean open(Tasks tasks, SchematicRoute.Cell site) {
        return tasks.claims().inYard(SiteKiln.pos(site)) || tasks.homes.running(SiteKiln.pos(site));
    }

    private Skill abandoned(Tasks tasks, EntityPlayerMPFake p, long now) {
        if (p.level().getServer().getTickCount() < STARTUP || p.getInventory().getFreeSlot() < 0) return null;
        var claims = tasks.claims();
        var archive = KilnArchive.of(p.level());
        KilnArchive.Stand next = null;
        double best = FAR * FAR;
        for (var stand : archive.stands()) {
            var at = stand.at();
            double dist = at.distSqr(p.blockPosition());
            var cell = SiteKiln.cell(at);
            // Another site may have taken over the furnace since. One without a site is somebody's own, unless it holds a load of the crew.
            var site = loads.site(cell) != null ? loads.site(cell) : SiteKiln.cell(stand.site());
            if (dist >= best || sought(at, now) || site.equals(cell) && !loads.loaded(cell) || retry.containsKey(at) && retry.get(at).until() > now
                    || open(tasks, site) || loads.known(cell) && tasks.homes.hearth(site) != null || loads.visited(SiteKiln.cell(at)) || claims.building(at) || claims.inYard(at) || Protection.blocked(p.level(), at)) continue;
            best = dist;
            next = stand;
        }
        if (next == null) return null;
        return clear(tasks, next, now);
    }

    private final class Pack implements Skill {
        private final Claims claims;
        private final BlockPos at;
        /** The building site that packs its own, in its own yard. Null for anybody else. */
        private final ConstructionJob site;
        private final Navigator nav=new Navigator();
        private final PickupRoute route=new PickupRoute();
        private int age,before,pickup;
        private Excavate cut;
        Pack(Claims claims, BlockPos at, ConstructionJob site) { this.claims=claims; this.at=at; this.site=site; }
        @Override public String detail() { return "packing the field furnace at "+at.toShortString(); }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++age>280 || !Farm.ready(p) || (site==null ? claims.inYard(at) : claims.inYard(at,site)) || claims.building(at)
                    || !Protection.permits(p,at)) return Outcome.FAILED;
            if (pickup>0) {
                if (p.getInventory().countItem(Items.FURNACE)>before) {
                    Olympus.LOG.info("event=kiln_packed agent={} at={}", p.getScoreboardName(),at.toShortString());
                    return Outcome.SUCCESS;
                }
                if (++pickup>120) return Outcome.FAILED;
                var result=route.station(p,nav,claims,at,Items.FURNACE,pickup);
                return result==Navigator.Result.ARRIVED || result==Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.FAILED;
            }
            if (cut==null) {
                if (!Sight.sees(p,at) || !portable(p,at)) return Outcome.FAILED;
                double away=p.position().distanceToSqr(Vec3.atBottomCenterOf(at));
                if (away>2.5*2.5) {
                    if (nav.tick(p, Vec3.atBottomCenterOf(at),1.6)==Navigator.Result.WALKING) return Outcome.RUNNING;
                    // The upper one of two, or one behind a ledge. A hand reaches it from here all the same.
                    if (away>4*4) return Outcome.FAILED;
                }
                nav.stop(p);
                if (!p.onGround()) return Outcome.RUNNING;
                var oven=(FurnaceBlockEntity)p.level().getBlockEntity(at);
                requested.remove(at);
                if (!UseBlock.open(p,at,Blocks.FURNACE)) return Outcome.FAILED;
                try {
                    // A fire nobody cooks on any more is no reason to leave the furnace behind.
                    if (!(p.containerMenu instanceof FurnaceMenu menu) || menu.getBurnProgress()!=0
                            || menu.getSlot(INGREDIENT_SLOT).hasItem() || menu.getSlot(FUEL_SLOT).hasItem()
                            || menu.getResultSlot().hasItem()) {
                        // Somebody else has put something in since the crew emptied it.
                        var known = loads.at(SiteKiln.cell(at));
                        if (known != null && !known.loaded()) loads.taken(known, p.level().getServer().getTickCount());
                        return Outcome.FAILED;
                    }
                } finally { p.closeContainer(); }
                var receipt=new Receipt(at,oven,((StorageMark)oven).olympus$revision());
                claims.release(this);
                cut=Excavate.packKiln(claims,receipt,p.level().getBlockState(at),site);
                before=p.getInventory().countItem(Items.FURNACE);
            }
            var result=cut.tick(p);
            if (result!=Outcome.SUCCESS) return result;
            cut.stop(p);
            observed.remove(at);
            retry.remove(at);
            KilnArchive.of(p.level()).remove(at);
            var gone = loads.at(SiteKiln.cell(at));
            if (gone != null) loads.forget(gone);
            pickup=1;
            return Outcome.RUNNING;
        }
        @Override public void stop(EntityPlayerMPFake p) {
            if (cut!=null) cut.stop(p);
            claims.release(this);
            nav.stop(p);
            if (site==null) underway.remove(at);
        }
    }
}
