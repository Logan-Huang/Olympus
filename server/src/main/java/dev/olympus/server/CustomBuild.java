package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;

/** Builders and passing residents share one Studio queue. Only confirmed clicks retire cells. */
final class CustomBuild extends ConstructionJob {
    private final CustomHouse plan;
    private final BlockPos origin;
    private final List<String> workers;
    private final Tasks tasks;
    private final List<Integer> paid=new ArrayList<>();
    private final BitSet open=new BitSet(), busy=new BitSet();
    private final HashMap<Integer,Integer> tried=new HashMap<>();
    private final HashMap<Integer,Integer> blockedAt=new HashMap<>();
    private final List<Builder> members=new ArrayList<>();
    private final java.util.Set<Agent> helpers=new java.util.LinkedHashSet<>();
    private final java.util.Set<String> relieved=new java.util.HashSet<>();
    private final int[][] height, indoor;
    private final HashMap<String,Integer> remaining;
    private int installed,finished;
    private Agent climber;
    private Agent exiting;
    private int roofProgress;
    private String failure;

    CustomBuild(CustomHouse plan, BlockPos center, List<Agent> crew, Tasks tasks) {
        this.plan=plan;
        this.tasks=tasks;
        origin=plan.origin(center);
        workers=new ArrayList<>(crew.stream().map(Agent::alias).toList());
        height=new int[plan.width()][plan.depth()];
        indoor=new int[plan.width()][plan.depth()];
        remaining=new HashMap<>(plan.cost());
        open.set(0,plan.cells().size());
        var saved=tasks.claims().halls().check(plan,origin);
        if (!saved.isEmpty()) {
            var confirmed=new BitSet();
            for(int id:saved) {
                confirmed.set(id);
                account(plan.cells().get(id));
            }
            paid.addAll(saved);
            for(int i=0;i<plan.order().size();i++) if(confirmed.get(plan.order().get(i))) open.clear(i);
        }
    }

    @Override int width() { return plan.width(); }
    @Override int depth() { return plan.depth(); }
    @Override BlockPos rally() { return origin.offset((width()-1)/2,0,(depth()-1)/2); }
    @Override boolean working(Agent agent) {
        return active() && workers.contains(agent.alias()) && !relieved.contains(agent.alias());
    }
    @Override void releaseExtra(Agent agent) {
        workers.remove(agent.alias());
        members.removeIf(member -> member.agent.equals(agent));
    }
    @Override void transfer(Agent from, Agent to) {
        workers.set(workers.indexOf(from.alias()), to.alias());
        vacancies.remove(from);
        relieved.remove(from.alias());
        relieved.remove(to.alias());
        members.removeIf(member -> member.agent.equals(from));
    }

    @Override boolean accepts(Agent prior, Agent candidate) {
        return prior.equals(candidate) || !workers.contains(candidate.alias());
    }

    boolean active() { return finished<workers.size(); }
    boolean built() { return !active() && open.isEmpty(); }
    /** Every custom plan has its front door in the middle of the north side. */
    PortalCourt court() {
        return new PortalCourt(origin.getX(),origin.getY(),origin.getZ(),plan.width(),plan.depth(),
                origin.getX()+plan.width()/2,origin.getZ());
    }
    private String state() { return active()?"build":open.isEmpty()?"built":"stopped"; }
    String status() {
        return plan.name()+" "+plan.width()+"x"+plan.depth()+" | "+state()+" | "+paid.size()+"/"+plan.cells().size()
                +(failure==null?"":" | "+failure);
    }
    LiveSnapshot.Project snapshot() {
        var roster=new ArrayList<>(workers);
        if (active()) roster.removeAll(relieved);
        for (var helper:helpers) roster.add(helper.alias());
        return plan.snapshot(state(),roster,origin,paid,installed);
    }

    /** Claim a small funded run in the current course. A missed approach releases the cell. */
    Skill volunteer(Agent agent,EntityPlayerMPFake p) {
        if (!active() || open.isEmpty() || failure!=null || workers.contains(agent.alias()) && !relieved.contains(agent.alias())
                || helpers.contains(agent))
            return null;
        var helper=new Builder(agent,true);
        helper.select(p);
        if (helper.index<0) return null;
        helpers.add(agent);
        return helper;
    }
    Skill member(Agent agent) {
        var member=new Builder(agent,false);
        members.add(member);
        return member;
    }
    void teammateLost(Agent agent) {
        if (active() && workers.contains(agent.alias())) relieved.add(agent.alias());
    }

    void finished(Tasks.Completion result) {
        if (!workers.contains(result.agent().alias())) return;
        if (commissioned && !result.status().equals("succeeded")) {
            relieved.add(result.agent().alias());
            members.removeIf(m -> m.agent.equals(result.agent()));
            vacancies.put(result.agent(), 0);
            for (var member : members) member.deferred.clear();
            tried.clear();
            blockedAt.clear();
            tasks.claims().halls().record(plan, origin, paid);
            return;
        }
        if (!result.status().equals("succeeded") && failure==null) {
            if (finished+1<workers.size() && result.status().equals("cancelled")
                    && (result.detail().startsWith("safety interruption during ") || relieved.contains(result.agent().alias()))) {
                relieved.add(result.agent().alias());
                for (var member:members) member.deferred.clear();
                tried.clear();
                blockedAt.clear();
            } else failure=result.agent().alias()+" "+result.detail();
        }
        if (++finished==workers.size()) {
            tasks.claims().releaseYard(this);
            tasks.claims().halls().record(plan,origin,paid);
        }
    }

    // Keys in the work queue are sorted by support dependency. Receipts keep the original preview indices.
    private LiveSnapshot.Block cell(int i) { return plan.cells().get(plan.order().get(i)); }
    private BlockPos at(LiveSnapshot.Block b) { return origin.offset(b.x(),b.y(),b.z()); }
    private boolean connected(LiveSnapshot.Block b) {
        int x=b.x(),z=b.z();
        return x>0 && height[x-1][z]>=5 || z>0 && height[x][z-1]>=5
                || x+1<plan.width() && height[x+1][z]>=5 || z+1<plan.depth() && height[x][z+1]>=5;
    }
    private void confirm(int index) {
        var b=cell(index);
        open.clear(index);
        busy.clear(index);
        tried.remove(index);
        blockedAt.remove(index);
        paid.add(plan.order().get(index));
        account(b);
        tasks.claims().halls().confirmed(at(b),b.item());
        if (paid.size()%32==0 || open.isEmpty()) tasks.claims().halls().record(plan,origin,paid);
    }
    private void account(LiveSnapshot.Block b) {
        remaining.merge(b.item(),-1,Integer::sum);
        if (b.role().equals("furniture")) installed++;
        if (!b.item().equals("torch") && !b.item().equals("ladder")) {
            int h=b.y()+(b.role().equals("door")?2:1);
            height[b.x()][b.z()]=Math.max(height[b.x()][b.z()],h);
            if (b.y()<4) indoor[b.x()][b.z()]=h;
        }
    }

    private final class Builder implements Skill {
        private final Agent agent;
        private final BitSet deferred=new BitSet();
        private Skill child;
        private int index=-1,approach,attempts,settle,walking;
        private String reason="checking the floor plan";
        private boolean fetching, reposition;
        private boolean leaving;
        private boolean yielded;
        private int exitAttempts, contributions;
        private final boolean helper;
        Builder(Agent agent,boolean helper) { this.agent=agent; this.helper=helper; }

        @Override public String detail() {
            return "building "+plan.width()+"x"+plan.depth()+" "+(child==null?reason:child.detail());
        }
        @Override public void stop(EntityPlayerMPFake p) {
            if(helper) helpers.remove(agent);
            if(agent==climber) climber=null;
            if(agent==exiting) exiting=null;
            if (child!=null) child.stop(p);
            if (index>=0) busy.clear(index);
        }
        @Override public boolean canResumeAway() { return child == null || child.canResumeAway(); }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            return child==null || child.yieldForRetreat(p);
        }

        private void select(EntityPlayerMPFake p) {
            int first=open.nextSetBit(0), checked=0;
            var stock=new java.util.HashSet<String>();
            for (var s:MenuActions.inventory(p)) if (s.count()>0) stock.add(s.id());
            boolean mill = helper && contributions == 0 && p.getInventory().getFreeSlot() >= 0
                    && stock.contains(StudioTimber.log(plan.wood()));
            int probes=0;
            double best=Double.POSITIVE_INFINITY;
            for(int i=first;i>=0 && checked++<48;i=open.nextSetBit(i+1)) {
                var b=cell(i);
                if(plan.course(b)!=plan.course(cell(first))) break;
                if(busy.get(i) || deferred.get(i) || plan.course(b)==12 && !connected(b)) continue;
                if(b.y()>=5 && climber!=null && climber!=agent && p.getBlockY()<origin.getY()+5) continue;
                // The worker who hung the door is already outside. Let that
                // worker take the ladder before asking someone to come out.
                if (plan.hasSleepingBays() && b.y()>=5 && roofProgress>0 && !tried.containsKey(i)
                        && p.getBlockY()<origin.getY()+5 && inside(p.blockPosition())) continue;
                double score=p.blockPosition().distSqr(at(b));
                boolean held=stock.contains(b.item());
                // Leave the ladder, door, and single climber's approach to the assigned roofers.
                if(helper && (!held && !(mill && b.item().equals(plan.wood()+"_planks"))
                        || score>48*48 || b.y()>=5 || b.role().equals("door") || b.item().equals("ladder")
                        || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at(b))))) continue;
                // Work around our own feet before moving to a different stance.
                if (workers.size()-finished>1 && b.y()<4 && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at(b)))) score+=400;
                if(!held) score+=20000;
                if (workers.size()-finished>1 && held && score<=20 && b.y()<5 && probes++<6 && readyHere(p,b)) score-=500;
                if (score<best) { index=i; best=score; }
            }
            // If the last cell belongs to a teammate struggling to reach it,
            // claim it from this side of the wall before that teammate clicks.
            if (index<0 && !helper) for (var worker:members) {
                int n=worker.index;
                if(worker==this || n<0 || !busy.get(n) || deferred.get(n) || worker.fetching
                        || !(worker.child instanceof Walk) || worker.walking<8 || worker.yielded) continue;
                var b=cell(n);
                if (b.y()>=5 || !stock.contains(b.item()) || !readyHere(p,b)) continue;
                worker.yielded=true;
                worker.index=-1;
                index=n;
                break;
            }
            if(index>=0) busy.set(index);
        }

        private boolean readyHere(EntityPlayerMPFake p, LiveSnapshot.Block b) {
            var target=at(b);
            return !b.item().equals("ladder") && !b.item().equals("white_bed") && !b.role().equals("door")
                    && !b.item().endsWith("_stairs") && p.isWithinBlockInteractionRange(target,0)
                    && !p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target))
                    && !Place.occupied(p,target) && Place.support(p,target,FramePalette.post(b.item())
                    || b.item().equals("torch") || b.item().endsWith("_slab"))!=null;
        }

        private boolean inside(BlockPos pos) {
            int x=pos.getX()-origin.getX(),z=pos.getZ()-origin.getZ();
            return x>0 && x<plan.width()-1 && z>1 && z<plan.depth()-1;
        }

        // A free worker should not leave a teammate trying to put a board under
        // their feet. Step onto the nearest completed part of this same floor.
        private boolean clearFloor(EntityPlayerMPFake p) {
            if (!p.onGround() || p.getBlockY()>origin.getY()+4) return false;
            for (int i=busy.nextSetBit(0);i>=0;i=busy.nextSetBit(i+1)) {
                var b=cell(i);
                if (!p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at(b)))) continue;
                for(var side : Direction.Plane.HORIZONTAL) {
                    int x=b.x()+side.getStepX(),z=b.z()+side.getStepZ();
                    if(x<0 || x>=plan.width() || z<0 || z>=plan.depth() || height[x][z]<1
                            || height[x][z]>2 || Math.abs(origin.getY()+height[x][z]-p.getBlockY())>1) continue;
                    var pos=origin.offset(x,height[x][z],z);
                    if (Place.occupied(p,pos)) continue;
                    fetching=false;
                    child=new Walk(pos,0.23).surfaceTrip(p.blockPosition());
                    return true;
                }
            }
            return false;
        }

        // A builder caught outside a finished wall can hand that cell to a teammate indoors.
        private Outcome handOff() {
            if(helper) return Outcome.FAILED;
            if(agent==climber) climber=null;
            deferred.set(index);
            blockedAt.putIfAbsent(index,paid.size());
            if(tried.merge(index,1,Integer::sum)>=workers.size()-finished) {
                // Other roof placements may have opened a new approach. Retry
                // only when the actual support geometry has changed.
                if (cell(index).y()<5 || blockedAt.get(index)==paid.size()) return Outcome.FAILED;
                for (var member:members) member.deferred.clear(index);
                tried.remove(index);
                blockedAt.remove(index);
            }
            busy.clear(index);
            index=-1;
            approach=attempts=settle=0;
            reposition=false;
            return Outcome.RUNNING;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if(failure!=null || helper && !active()) return Outcome.FAILED;
            if (yielded) {
                child.stop(p);
                child=null;
                yielded=reposition=false;
                walking=approach=settle=0;
            }
            if(!helper && roofProgress>0) roofProgress--;
            for (int clicks=0; clicks<Place.MAX_PER_TICK;) {
                if (child==null) {
                    var prepared=advance(p);
                    if (prepared!=Outcome.RUNNING || !(child instanceof Place)) return prepared;
                }
                var before=paid.size();
                var result=advance(p);
                if (result!=Outcome.RUNNING || paid.size()==before || !p.onGround()) return result;
                clicks++;
            }
            return Outcome.RUNNING;
        }

        private Outcome advance(EntityPlayerMPFake p) {
            if(child!=null) {
                var outcome=child instanceof Walk && !fetching && ++walking>(workers.size()-finished>1 && index>=0 && cell(index).y()<5
                        && p.blockPosition().distSqr(at(cell(index)))<100 ? 50 : 180) ? Outcome.FAILED:child.tick(p);
                if(outcome==Outcome.RUNNING) return outcome;
                var step=child;
                child=null;
                step.stop(p);
                walking=0;
                if (leaving) return outcome;
                if(step instanceof CustomExit) exiting=null;
                if(step instanceof CustomClimb && outcome==Outcome.SUCCESS) climber=null;
                if(index<0) return Outcome.RUNNING;
                if(outcome==Outcome.FAILED) {
                    reason=step.detail()+" for "+cell(index).item()+" at "+at(cell(index)).toShortString();
                    if(step instanceof Place && (step.detail().contains("unconfirmed")
                            || step.detail().contains("incorrect") || step.detail().contains("vertical"))) return Outcome.FAILED;
                    if(fetching || approach>=16) return handOff();
                    reposition=step instanceof Place;
                    settle=3;
                } else if(!fetching && (step instanceof Place || step instanceof FurnitureFit)) {
                    boolean ladder=cell(index).item().equals("ladder");
                    if (cell(index).role().equals("door") || cell(index).y()>=5) roofProgress=1800;
                    confirm(index);
                    index=-1;
                    if(helper) {
                        Olympus.LOG.info("event=studio_contribution agent={} confirmed={} total={}",agent.alias(),paid.size(),plan.cells().size());
                        if (++contributions < 4 && !open.isEmpty()) {
                            approach=attempts=settle=0;
                            select(p);
                            if (index >= 0) return Outcome.RUNNING;
                        }
                        // A volunteer may become idle immediately after a contribution.
                        // Clear the footprint before releasing their movement inputs.
                        if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(origin.getX(),origin.getY(),origin.getZ(),
                                origin.getX()+plan.width(),origin.getY()+5,origin.getZ()+plan.depth()))) {
                            int x=Math.clamp(p.getBlockX()-origin.getX(),0,plan.width()-1);
                            int z=Math.clamp(p.getBlockZ()-origin.getZ(),0,plan.depth()-1);
                            var exit=List.of(origin.offset(-2,0,z),origin.offset(plan.width()+1,0,z),
                                    origin.offset(x,0,-2),origin.offset(x,0,plan.depth()+1)).stream()
                                    .min(java.util.Comparator.comparingDouble(p.blockPosition()::distSqr)).orElseThrow();
                            leaving=true;
                            child=new Walk(exit,0.38).surfaceTrip(p.blockPosition());
                            return Outcome.RUNNING;
                        }
                        return Outcome.SUCCESS;
                    }
                    if(ladder && !open.isEmpty() && cell(open.nextSetBit(0)).item().equals("ladder")) {
                        index=open.nextSetBit(0);
                        busy.set(index);
                    }
                    approach=attempts=0;
                    settle=0;
                } else if(!fetching) settle=2;
                return Outcome.RUNNING;
            }
            if(open.isEmpty()) return Outcome.SUCCESS;
            if(index<0 && (plan.hasSleepingBays() || workers.size()-finished==1) && cell(open.nextSetBit(0)).y()>=5 && p.getBlockY()<origin.getY()+5
                    && inside(p.blockPosition()) && exiting==null && exitAttempts<2) {
                exiting=agent;
                exitAttempts++;
                child=new CustomExit(tasks.claims(),origin.offset(plan.width()/2,1,1),plan.wood());
                return Outcome.RUNNING;
            }
            if(index<0) select(p);
            if(index<0) {
                reason="waiting for the next course";
                if(clearFloor(p)) return Outcome.RUNNING;
                var feet=p.blockPosition();
                if (feet.equals(origin.above(2)) || feet.equals(origin.north(2)) || feet.equals(origin.north())) {
                    fetching=false;
                    child=new Walk(origin.east(2).north(2),0.3);
                }
                return Outcome.RUNNING;
            }
            if(!p.onGround() || settle-->0) return Outcome.RUNNING;
            var b=cell(index);
            var target=at(b);
            fetching=MenuActions.inventory(p).stream().noneMatch(s->s.id().equals(b.item()));
            if(fetching) {
                if(helper) {
                    if (!b.item().equals(plan.wood()+"_planks") || attempts++ > 0
                            || p.getInventory().getFreeSlot() < 0) return Outcome.FAILED;
                    child=tasks.craft(new FrameKit.Batch("planks", b.item(), 1, java.util.Map.of()));
                    return Outcome.RUNNING;
                }
                child=CustomSupply.fetch(tasks,agent,p,b.item(),Math.min(32,remaining.get(b.item())),attempts++);
                if(child==null) { reason="needs "+b.item()+" at "+target.toShortString(); return handOff(); }
                return Outcome.RUNNING;
            }
            if(b.y()>=5 && p.getBlockY()<origin.getY()+5) {
                if (climber!=null && climber!=agent) { reason="waiting for the roof ladder"; return Outcome.RUNNING; }
                climber=agent;
                if(++approach>8) { reason="cannot reach the roof ladder, "+reason; return handOff(); }
                var foot=origin.above(2);
                var step=origin.east().above();
                child=p.blockPosition().equals(step) || p.blockPosition().equals(foot)
                        ? new CustomClimb(foot) : new Walk(step,0.21);
                return Outcome.RUNNING;
            }
            if(agent==climber) climber=null;
            if (tasks.claims().buildingExceptCustom(target)) {
                reason="another building occupies "+target.toShortString();
                return Outcome.FAILED;
            }
            if (b.item().equals("white_bed")) {
                var direction=b.state().contains("facing=east")?Direction.EAST:Direction.WEST;
                var stance=target.relative(direction.getOpposite());
                if(++approach>10) { reason="need a clear bedside aisle"; return handOff(); }
                child=p.blockPosition().equals(stance)
                        ? FurnitureFit.forCustomBed(tasks.claims(),target,direction,plan.wood())
                        : new Walk(stance,0.18).surfaceTrip(p.blockPosition());
                return Outcome.RUNNING;
            }
            boolean ladder=b.item().equals("ladder");
            boolean floor=b.item().endsWith("_stairs") || b.item().endsWith("_slab") || b.item().equals("torch")
                    || FramePalette.post(b.item()) || b.role().equals("door");
            boolean jump=target.getY()==p.getBlockY()+2 && p.isWithinBlockInteractionRange(target,0)
                    && Sight.sees(p,target.below());
            Direction facing=b.role().equals("door") ? Direction.SOUTH : !b.item().endsWith("_stairs") ? null
                    : b.state().contains("facing=east")?Direction.EAST:Direction.WEST;
            if(!reposition && !p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target)) &&
                    (ladder ? p.blockPosition().equals(origin.north(2)) || p.blockPosition().equals(origin.north())
                                && b.y()>=3
                            : Place.support(p,target,floor)!=null && (facing==null || p.getDirection()==facing)
                                || jump && facing==null)) {
                var place=tasks.place(b.item(),target).timber(false);
                if(b.role().equals("door")) place.southEntry();
                if(b.y()==3) place.underBeam();
                if(ladder) place.ladder(Direction.SOUTH);
                if(b.item().endsWith("_stairs")) place.slope(facing);
                child=place;
                return Outcome.RUNNING;
            }
            if(++approach>(helper?4:16)) {
                reason="obstructed "+b.item()+" at "+target.toShortString();
                return handOff();
            }
            reposition=false;
            var pos=stance(b,approach-1);
            // A completed porch post can hide the takeoff block immediately
            // behind it. Walk around the post via the front of the house.
            if (approach>1 && b.y()==4 && b.x()==0 && b.z()==1 && p.getBlockX()>=origin.getX()+2)
                pos=p.getBlockZ()>=origin.getZ() ? origin.east(plan.width()/2).north(2) : origin.east().north();
            if(!p.blockPosition().equals(pos) || b.y()==4 && plan.hasSleepingBays()
                    && Vec3.atBottomCenterOf(pos).subtract(p.position()).horizontalDistance()>0.24) {
                var walk = new Walk(pos,0.22);
                child = b.y()>=5 ? walk.roofTrip(p.blockPosition()) : walk.surfaceTrip(p.blockPosition());
            }
            else settle=3;
            return Outcome.RUNNING;
        }

        private BlockPos stance(LiveSnapshot.Block b,int attempt) {
            // The deck hides the floor in the height map even for a small
            // house. Price indoor approaches from the actual walkable room.
            boolean room=b.y()<4;
            var floor=room ? indoor : height;
            if(b.item().equals("ladder")) return origin.north(2);
            if(b.role().equals("door")) return at(b).north();
            if(b.item().endsWith("_stairs")) {
                int nx=b.x()+(b.state().contains("facing=east")?-1:1);
                return origin.offset(nx,floor[nx][b.z()],b.z());
            }
            if(b.x()==0 && b.z()==1 && b.y()==4) return origin.above(2);
            int x=b.x(),z=b.z();
            // Work from the inside of each wall. Try the other sides when a neighbor occupies a stance.
            Direction dir=z<=1?Direction.SOUTH:z==plan.depth()-1?Direction.NORTH:
                    x<plan.width()/2?Direction.EAST:Direction.WEST;
            var choices=new ArrayList<BlockPos>();
            if(b.y()==4) {
                // Work from below the advancing edge. The face of the neighboring beam
                // is visible from this column, even after its own floor is covered.
                int base=x==0||x==plan.width()-1||z<=1||z==plan.depth()-1 ? 0:1;
                if(plan.hasSleepingBays() ? indoor[x][z]==1 : base==1) choices.add(origin.offset(x,1,z));
            }
            for(int distance=1;distance<=3;distance++) for(int i=0;i<4;i++,dir=dir.getClockWise()) {
                for(int along=0;along<distance;along++) {
                    var offset=at(b).relative(dir,distance-along).relative(dir.getClockWise(),along);
                    int nx=offset.getX()-origin.getX(),nz=offset.getZ()-origin.getZ();
                    int h=nx<0||nx>=plan.width()||nz<0||nz>=plan.depth()?0:floor[nx][nz];
                    if(b.y()==4 && h>=5 && nx>0 && nx<plan.width()-1 && nz>1 && nz<plan.depth()-1) h=1;
                    if(b.y()>=5 ? h<5 || h<b.y()-1 : h>2 || b.y()<4 && h<b.y()-2) continue;
                    choices.add(origin.offset(nx,h,nz));
                }
            }
            return choices.isEmpty()?at(b).relative(dir):choices.get(attempt%choices.size());
        }
    }
}
