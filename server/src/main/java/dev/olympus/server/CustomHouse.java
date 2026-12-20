package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Variable-size Studio hall. No user-supplied geometry, NBT or commands. See studio/custom.ts. */
record CustomHouse(String name, int width, int depth, String wood, Protocol.StudioDecor decor,
                   List<LiveSnapshot.Block> cells, Map<String,Integer> cost, int furniture, List<Integer> order,
                   Protocol.Finish finish,int fingerprint,Map<Local,String> beds) {
    record Local(int x,int y,int z) {}
    // Build working surfaces from the ground up. Start the roof from the ladder post.
    boolean hasSleepingBays() { return width>=9 && depth>=10; }
    int course(LiveSnapshot.Block b) { return course(b, hasSleepingBays()); }
    private static int course(LiveSnapshot.Block b,boolean hall) {
        // Keep the long aisles open until the ceiling and posts are in place.
        // A seat against the wall can obscure the foot of a vertical post.
        if (hall) {
            if (b.role().equals("furniture")) {
                // Light the wall bays from open floor before surrounding them with seats.
                if (b.y()==2) return 20;
                if (b.item().endsWith("_stairs") || b.item().endsWith("_slab")) return 22;
                if (b.item().equals("white_bed")) return 21;
                return 19;
            }
            if (b.role().equals("door")) return 23;
            if (b.y()>=5) return 20+b.y();
            // A post under a lintel hides the face needed for the next beam.
            // The ladder post is the sole support needed to start the deck.
            if (b.role().equals("wall") && !(b.x()==0 && b.z()==1))
                return (FramePalette.post(b.item())?12:15)+b.y();
            if (b.role().equals("detail") && b.x()!=0 && FramePalette.post(b.item())) return 12+b.y();
        }
        if (b.item().equals("ladder")) return 13-b.y();
        if (b.y()==4) return b.x()==0 && b.z()==1 ? 8 : 12;
        if (b.y()>=5) return b.y()+12;
        if (b.role().equals("detail") && b.x()!=0 && b.y()>1) return b.y()+4;
        if (b.role().equals("wall")) {
            if (b.y()==1) return 2;
            if (FramePalette.post(b.item())) return b.y()+1;
            if (b.z()==1 && b.y()==2) return 5;
            return b.y()+11;
        }
        if (b.role().equals("door")) return 15;
        return b.y();
    }
    static boolean accepts(String style, int width, int depth, String wood, int turns) {
        return StudioHouses.STYLES.contains(style) && !StudioHouses.accepts(style,width,depth)
                && width >= 7 && width <= 64 && depth >= 7 && depth <= 64
                && turns == 0 && CraftPlan.woods().contains(wood);
    }

    BlockPos origin(BlockPos center) {
        return center.offset(-((width-1)/2),0,-((depth-1)/2));
    }

    LiveSnapshot.Project snapshot(String state, List<String> workers, BlockPos origin, List<Integer> paid, int installed) {
        return new LiveSnapshot.Project(name,state,workers,paid.size(),cells.size(),origin==null?null:origin.getX(),
                origin==null?null:origin.getY(),origin==null?null:origin.getZ(),cost,cells,paid,false,null,null,
                null,null,decor,true,new LiveSnapshot.Room(furniture,installed),null);
    }

    LiveSnapshot.Project preview() { return snapshot("preview ready", List.of(),null,List.of(),0); }

    static CustomHouse create(String style, int w, int d, String wood, Protocol.Finish finish, Protocol.StudioDecor decor) {
        if (!accepts(style,w,d,wood,0)) throw new IllegalArgumentException("Invalid custom house");
        var layout = new Layout(w,d,style.endsWith("west"),wood);
        String panel = finish == null || finish.panel().equals("mixed") ? "stone_bricks" : finish.panel();
        String tile = finish == null || finish.tile().equals("mixed") ? "cobblestone" : finish.tile();
        layout.frame(panel, style.startsWith("tide") ? 5 : style.startsWith("briar") ? 3 : 4);
        layout.room();
        layout.gables(panel,tile,decor != null && decor.facade().equals("timber"));
        var name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        var order=java.util.stream.IntStream.range(0,layout.cells.size()).boxed()
                .sorted(java.util.Comparator.<Integer>comparingInt(i -> course(layout.cells.get(i),w>=9 && d>=10))
                        .thenComparingInt(i -> {
                            var b=layout.cells.get(i);
                            return b.y()==4 ? b.x()+Math.abs(b.z()-1) : 0;
                        })
                        .thenComparingInt(i -> layout.cells.get(i).z())
                        .thenComparingInt(i -> layout.cells.get(i).x())).toList();
        return new CustomHouse(name,w,d,wood,decor,List.copyOf(layout.cells),Map.copyOf(layout.cost),layout.furniture,order,
                finish,layout.cells.hashCode(),Map.copyOf(layout.beds));
    }

    private static final class Layout {
        final int w,d,mid,end;
        final boolean west;
        final String wood,log,board;
        final List<LiveSnapshot.Block> cells = new ArrayList<>();
        final Map<String,Integer> cost = new TreeMap<>();
        final Map<Local,String> beds = new java.util.HashMap<>();
        int furniture;

        Layout(int w,int d,boolean west,String wood) {
            this.w=w; this.d=d; this.west=west; this.wood=wood;
            mid=w/2; end=d-1;
            log=wood+switch (wood) {
                case "crimson","warped" -> "_stem";
                case "bamboo" -> "_block";
                default -> "_log";
            };
            board=wood+"_planks";
        }
        void add(int x,int y,int z,String state,String role) {
            int split=state.indexOf('[');
            String item=split<0?state:state.substring(0,split);
            cells.add(new LiveSnapshot.Block(x,y,z,item,role,state));
            if (item.equals("white_bed")) beds.put(new Local(x,y,z),state);
            cost.merge(item,1,Integer::sum);
        }
        void frame(String panel,int spacing) {
            for (int z=0;z<d;z++) for (int x=0;x<w;x++) {
                int edge=Math.min(x,w-1-x), rim=Math.min(edge,Math.min(z,end-z));
                boolean portico=z==0 && Math.abs(x-mid)<=1;
                boolean inlay=w>=12 && z>1 && (Math.abs(x-mid)==1 || x==mid && z%6==0);
                add(x,0,z,inlay || rim==0 && !portico || rim==1 && z>1 && x!=mid && d>9 ? panel:board,"floor");
                if (z==0) {
                    if (x==1) { /* step onto the ladder plinth */ }
                    else if (Math.abs(x-mid)==2) {
                        for(int y=1;y<=3;y++) add(x,y,z,y==1?panel:log,"detail");
                    } else if (Math.abs(x-mid)>2) {
                        add(x,1,z,edge==0?panel:wood+"_fence","detail");
                        if (x==0) for(int y=2;y<=4;y++) add(x,y,z,"ladder[facing=north]","detail");
                        else if (edge==0) add(x,2,z,"torch","detail");
                    }
                } else if (z==1 || z==end || edge==0) {
                    boolean post=(z==1 || z==end)?edge%spacing==0:Math.min(z-1,end-z)%spacing==0;
                    for (int y=1;y<=3;y++) {
                        if (z==1 && x==mid && y<=2) {
                            if (y==1) add(x,y,z,wood+"_door[facing=south,half=lower,hinge=left]","door");
                        } else if (z==1 && x==mid) add(x,y,z,board,"wall");
                        else add(x,y,z,post?log:y==1?panel:y==2||spacing==5?"glass":board,"wall");
                    }
                }
                if(x!=0 || z!=0) add(x,4,z,rim==0?panel:board,"roof");
            }
        }
        int side(int n) { return west?w-1-n:n; }
        void fit(int x,int z,String item) { fit(x,z,item,1); }
        void fit(int x,int z,String item,int y) {
            add(side(x),y,z,item,"furniture");
            furniture++;
        }
        void room() {
            fit(1,end-1,"crafting_table"); fit(2,end-1,"furnace");
            fit(w-2,end-1,"chest"); fit(w-3,end-1,"barrel");
            for(int z=2;z<end-2;z+=6) {
                for(int x:new int[]{1,w-2}) { fit(x,z,board); fit(x,z,"torch",2); }
                if(z+2<end-1) {
                    var seat=wood+"_stairs[facing="+(west?"east":"west")+",half=bottom]";
                    fit(1,z+1,seat); fit(1,z+2,seat); fit(w-2,z+1,"chest");
                }
                if(d>=10 && w>=9 && z+3<end-1) {
                    fit(2,z+3,"white_bed[facing="+(west?"east":"west")+",part=foot]");
                    if(z+4<end-1) {
                        fit(1,z+4,board); fit(2,z+4,log);
                        fit(1,z+4,wood+"_slab[type=bottom]",2);
                        fit(w-2,z+4,"barrel"); fit(w-3,z+4,"crafting_table");
                    }
                }
                // Paired bays on both sides of a continuous, three-wide center aisle.
                for(int inset=4;inset<=w/2-2;inset+=6) {
                    for(int x:new int[]{inset,w-1-inset}) {
                        if(Math.abs(side(x)-mid)<2) continue;
                        fit(x,z,log); fit(x,z,"torch",2);
                        if(z+2>=end-1) continue;
                        boolean dining=Math.abs(side(x)-mid)>=3 && (x==inset || z%12==2);
                        for(int dz=1;dz<=2;dz++) {
                            fit(x,z+dz,wood+"_slab[type=bottom]");
                            if(dining) {
                                fit(x-1,z+dz,wood+"_stairs[facing="+(west?"east":"west")+",half=bottom]");
                                fit(x+1,z+dz,wood+"_stairs[facing="+(west?"west":"east")+",half=bottom]");
                            }
                        }
                        if(!dining && z+4<end-1) {
                            fit(x,z+3,"barrel"); fit(x,z+4,log);
                            fit(x,z+4,wood+"_slab[type=bottom]",2);
                        }
                    }
                }
            }
        }
        void gables(String panel,String tile,boolean timber) {
            String cut=StudioPalette.cut(tile);
            int count=Math.max(1,(w+4)/9);
            for(int i=0;i<count;i++) {
                int a=i*w/count,b=(i+1)*w/count-1;
                for(int x=a;x<=b;x++) {
                    int rise=Math.min(x-a,b-x);
                    boolean cap=rise==(b-a)/2;
                    for(int z=0;z<d;z++) {
                        if (x==0 && z<=1) continue; // Ladder well and landing
                        for(int h=0;h<rise;h++) {
                            boolean gable=z==0||z==end;
                            add(x,5+h,z,gable&&cap&&h==1&&!timber?"glass":gable&&(h==0||cap)?panel:board,"roof");
                        }
                        // Full stone verge gives the crew a continuous stair-step across the valleys.
                        String top=rise==0 || z==2 || x==1 && z==0 ? tile : cut+(cap?"_slab[type=bottom]":"_stairs[facing="+
                                (x-a<b-x?"east":"west")+",half=bottom]");
                        add(x,5+rise,z,top,"roof");
                    }
                }
            }
        }
    }
}
