package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.StudioFittings.Job;
import dev.olympus.server.StudioFittings.Part;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The door is never filled. Only the first row in front of the paid facade
 * can carry these details. A rejected click leaves the position outstanding. */
final class FrontDetail {
    private record Mount(Part part, BlockPos at, BlockPos stance, BlockPos anchor, String backing, Direction face,
                         String material) {}
    private static final class Frame {
        final List<Mount> mounts;
        final Set<Mount> done = new HashSet<>();
        long revision = -1;
        int retry;
        Frame(List<Mount> mounts) { this.mounts = mounts; }
    }
    private final List<Frame> frames = new ArrayList<>();
    private List<ProjectJournal.Entry> archive;
    private int next, checked = -1;
    private Shift active;

    private static List<Mount> mounts(ProjectJournal.Entry home) {
        if (PorchBeds.from(home)==null) return List.of();
        var door = home.cells().stream().filter(b -> b.role()==Blueprint.Role.DOOR).findFirst().orElseThrow();
        String wood = StudioTimber.species(door.item());
        // The lintel records the actual trim choice after site substitutions.
        // A single-species local frame therefore never requests a second wood.
        var lintel = home.receipt(home.x()+door.x(),home.y()+door.y()+2,home.z()+door.z());
        String accent = lintel!=null && HouseEnvelope.family(lintel.item(),"_planks")
                ? StudioTimber.species(lintel.item()) : wood;
        var plot = Townscape.Plot.at(home.x(),home.y(),home.z(),home.width(),home.depth(),door);
        int width = plot.dx()==0 ? home.width() : home.depth();
        Direction face = plot.dx()==0 ? (plot.dz()<0?Direction.NORTH:Direction.SOUTH)
                : plot.dx()<0?Direction.WEST:Direction.EAST;
        var fittings = new ArrayList<Mount>();
        for (var part : StudioFittings.parts(home.name(),width)) {
            if (!part.group().equals("trim")) continue;
            var tile = Courtyard.step(plot,1,part.across());
            var pos = new BlockPos(tile.x(),tile.y()+part.height(),tile.z());
            var anchor = pos.relative(face.getOpposite());
            var support = home.receipt(anchor.getX(),anchor.getY(),anchor.getZ());
            if (support==null || support.role()==Blueprint.Role.DOOR || support.role()==Blueprint.Role.WINDOW) continue;
            int side = Math.clamp(part.across(),1-width/2,width/2-1);
            var stand = Courtyard.step(plot,Math.abs(side)<=1 ? 2 : 3,side);
            String material = switch (part.job()) {
                case BASE -> "cobblestone";
                case BRACE -> wood+"_fence";
                case HOOD -> accent+"_slab";
                case BOX -> (List.of("crimson","warped","bamboo").contains(wood) ? "oak" : wood)+"_leaves";
                default -> throw new IllegalArgumentException("Expected porch fitting");
            };
            fittings.add(new Mount(part,pos,new BlockPos(stand.x(), stand.y(), stand.z()),anchor,support.item(),face,material));
        }
        // Work along the frontage. Put foliage on the wall before fitting the shelf below it.
        fittings.sort(Comparator.comparingInt((Mount m)->m.part().across())
                .thenComparingInt(m->-m.part().height()));
        return List.copyOf(fittings);
    }

    private static int slot(EntityPlayerMPFake p, String material) {
        for (int i=0;i<36;i++) {
            var stack=p.getInventory().getItem(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !(stack.getItem() instanceof BlockItem block)) continue;
            if (material.equals(BuiltInRegistries.BLOCK.getKey(block.getBlock()).getPath())
                    && (!material.endsWith("_leaves") || block.getBlock().defaultBlockState().is(BlockTags.LEAVES))) return i;
        }
        return -1;
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        var homes=settlement.completed();
        if (active!=null || homes.isEmpty() || !Farm.ready(p) || !p.onGround() || settlement.pending()>0
                || p.level()!=p.level().getServer().overworld()) return null;
        int now=p.level().getServer().getTickCount();
        if (archive!=homes) { archive=homes; next=0; frames.clear(); }
        if (next<homes.size() && checked!=now) {
            checked=now;
            var mounts=mounts(homes.get(next++));
            if (!mounts.isEmpty()) frames.add(new Frame(mounts));
        }
        for (var frame : frames) {
            if (now<frame.retry
                    || p.blockPosition().distSqr(frame.mounts.getFirst().stance())>20*20) continue;
            var receipts=FinishReceipt.archive(p.level());
            if (frame.revision!=receipts.revision()) {
                frame.done.clear();
                for (var mount : frame.mounts)
                    if (receipts.paid(mount.at,"trim",mount.material)) frame.done.add(mount);
                frame.revision=receipts.revision();
            }
            if (frame.done.size()==frame.mounts.size()) continue;
            var pack=MenuActions.inventory(p);
            if (frame.mounts.stream().filter(m->!frame.done.contains(m)).map(Mount::material).distinct()
                    .noneMatch(j->slot(p,j)>=0 || PorchBeds.trimRecipe(j,pack)!=null)) continue;
            active = new Shift(frame,tasks);
            return new Civilization.Decision(new Civilization.Goal("Finish the front porch",
                    List.of("Fit the entrance", "Trim the gallery windows"),0,
                    frame.done.size()+" of "+frame.mounts.size()+" details checked",""), active);
        }
        return null;
    }

    private final class Shift extends JobSteps {
        final PorchApproach approach = new PorchApproach();
        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return approach.retry(failed); }
        final Frame frame;
        final Tasks tasks;
        int index, crafted;
        boolean installed;
        Shift(Frame frame, Tasks tasks) { this.frame=frame; this.tasks=tasks; }

        @Override public String skillName() { return "road"; }
        @Override String name() { return "finishing the front porch"; }
        @Override Skill next(EntityPlayerMPFake p) {
            if (!Farm.ready(p) || p.level()!=p.level().getServer().overworld()) return fail("unsafe approach");
            if (!p.onGround()) return new BuildRow.Settle();
            while(index<frame.mounts.size()) {
                var mount=frame.mounts.get(index);
                if (frame.done.contains(mount)) {index++; continue;}
                if (slot(p,mount.material)<0) {
                    var cut=PorchBeds.trimRecipe(mount.material,MenuActions.inventory(p));
                    if (cut!=null && crafted<8) {crafted++; return tasks.craft(cut);}
                    index++;
                    continue;
                }
                var ray=Sight.ray(p,point(mount));
                if (!p.isWithinBlockInteractionRange(mount.anchor,0) || !p.isWithinBlockInteractionRange(mount.at,0)
                        || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(mount.at))
                        || !Sight.hits(ray,mount.anchor) || ray.getDirection()!=mount.face) {
                    // A visible obstruction at the fitting itself must stay in place.
                    if (!Sight.hits(ray,mount.at)) {
                        var walk=approach.walk(p,tasks.claims(),mount.at,mount.stance);
                        if (walk!=null) return walk;
                    }
                    index++;
                    continue;
                }
                return new Attach(tasks.claims(),mount);
            }
            return null;
        }
        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof Attach click) {
                if (click.verified) { frame.done.add(click.mount); installed=true; }
                index++;
            }
        }
        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            if (active!=this) return;
            active=null;
            frame.retry=p.level().getServer().getTickCount()+(installed ? 40 : 360);
        }
    }

    private static Vec3 point(Mount mount) {
        return Vec3.atCenterOf(mount.anchor).add(mount.face.getUnitVec3().scale(.48))
                .add(0,mount.part.job()==Job.HOOD?.27:0,0);
    }

    private static final class Attach implements Skill {
        private final Claims claims;
        private final Mount mount;
        private boolean verified;
        Attach(Claims claims, Mount mount) { this.claims=claims; this.mount=mount; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var at=mount.at;
            var anchor=mount.anchor;
            var face=mount.face;
            var job=mount.part.job();
            if (!PorchGardener.permitted(p,claims,at) || !Protection.permits(p,anchor)
                    || claims.inYard(anchor) || !p.isWithinBlockInteractionRange(at,0)
                    || !p.isWithinBlockInteractionRange(anchor,0) || p.isShiftKeyDown()
                    || Place.occupied(p,at) || !claims.acquire(p,at,this) || !claims.acquire(p,anchor,this))
                return Outcome.SUCCESS;
            var hit=Sight.aim(p,anchor,point(mount));
            if (hit==null || hit.getDirection()!=face) return Outcome.SUCCESS;
            var wall=p.level().getBlockState(anchor);
            if (!BuiltInRegistries.BLOCK.getKey(wall.getBlock()).getPath().equals(mount.backing)
                    || wall.hasBlockEntity() || !wall.isFaceSturdy(p.level(),anchor,face)
                    || !p.level().getBlockState(at).isAir() || !wall.getFluidState().isEmpty()) return Outcome.SUCCESS;
            int i=slot(p,mount.material);
            if (i<0 || !Craft.select(p,i) || !(p.getMainHandItem().getItem() instanceof BlockItem block)
                    || !p.mayUseItemAt(at,face,p.getMainHandItem())) return Outcome.FAILED;
            int before=p.getInventory().countItem(block);
            UseBlock.click(p,hit);
            var placed=p.level().getBlockState(at);
            if (!placed.is(block.getBlock()) || p.getInventory().countItem(block)!=before-1
                    || job==Job.HOOD && placed.getValue(BlockStateProperties.SLAB_TYPE)!=SlabType.TOP) return Outcome.FAILED;
            FinishReceipt.record(p,at,"trim");
            verified=true;
            return Outcome.SUCCESS;
        }
        @Override public String detail() { return "fitting porch trim"; }
        @Override public void stop(EntityPlayerMPFake p) { claims.release(this); }
    }
}
