package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Two fresh scouts, one fork and the same search history. Observe only the outbound legs. */
public final class NorthForkProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(240, SiteStage.FLOOR + 12, 240);
    private static final BlockPos TIP = START.north(70).below(2);
    private static final BlockPos LIP = TIP.south().above();
    private static final BlockPos RESTORED = LIP.above();
    private static final Agent FIRST = new Agent("Atlas", "Atlas"), NEXT = new Agent("Apollo", "Apollo");
    private final String scene = System.getProperty("olympus.test.labCase", "short");
    private final int phase = switch (scene) {
        case "phase4" -> 4;
        case "phase2" -> 2;
        case "short", "stoneLip", "through" -> -1;
        default -> throw new IllegalArgumentException("Use short, phase4, phase2, stoneLip or through");
    };
    private final boolean through = scene.equals("through");
    private final boolean grass = scene.equals("short") || phase >= 0;
    private Tasks tasks;
    private final List<BlockPos> spurGrass = new ArrayList<>();
    private int row = -3, staged;
    private Agent scout = FIRST;
    private Run run, first;

    @Override public int limit() { return 7500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty(), "Expected fresh SiteLab");
            server.tickRateManager().setTickRate(100);
        }
        if (row <= 152) {
            ridge(server.overworld(), row++);
            if (row > 152) spawn(command);
            return false;
        }
        int now = server.getTickCount();
        var p = SiteStage.player(server, scout);
        if (staged == 0) {
            if (p == null || !p.onGround() || first != null && SiteStage.player(server, FIRST) != null) return false;
            SiteStage.put(p, START);
            staged = now;
            return false;
        }
        boolean safe = p != null && Survival.allowed(scout, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0 && p.containerMenu.getCarried().isEmpty()
                && (run == null || !run.grassSpur ? p.getInventory().isEmpty() : run.account(p, now))
                && !p.isInLiquid() && p.getY() >= TIP.getY() - 0.01;
        if (!safe) throw new AssertionError("Unsafe or supplied scout " + trace(p, now));
        if (run == null) {
            if (now - staged < 25 || !p.onGround() || !p.level().isPositionEntityTicking(START.north(24))) return false;
            // Align only the initial launch to HoleWatch's ordinary five-tick sampling cadence.
            if (phase >= 0 && scout == FIRST && Math.floorMod(now + p.getId(), 5) != phase) return false;
            check(p.position().distanceToSqr(Vec3.atBottomCenterOf(START)) < 1e-6 && tasks.activeCount() == 0
                    && p.getFoodData().getFoodLevel() == 20 && Protection.permits(p, START), "Bad start " + p.position());
            run = new Run(p, now);
            return false;
        }
        if (!run.observe(p, now - run.started)) return false;
        // Only release at an observed turn or after the physical crossing. No simulated misses or returns.
        if (run.end == null) tasks.cancel(scout, p);
        if (first == null) {
            first = run;
            command.accept("remove " + scout.alias());
            scout = NEXT;
            staged = 0;
            run = null;
            spawn(command);
            return false;
        }
        boolean repeated = first.west() == run.west();
        Olympus.LOG.info("LAB_RESULT northFork through={} first={} next={} repeated={} firstTurn={} nextTurn={} first128={} next128={} scene={} firstEnd={} nextEnd={} grassMined={} dirtPicked={} dirtUsed={}",
                through, first.fork, run.fork, repeated, first.turn, run.turn, first.crossing, run.crossing,
                scene, first.previous, run.previous, first.cut, first.picked, first.used);
        // Keep both observations even if the first launch chose the unexpected lane.
        check(first.failure == null, "First scout failed on the short spur " + first.failure);
        check(Math.abs(first.fork.getX() - START.getX()) <= 1, "First scout missed the north spur");
        if (through) check(first.turn == null && first.crossing != null, "Missing straight control crossing");
        else if (first.turn == null) check(first.landed && first.crossing != null, "Neither a turn at the tip nor a way round it");
        else {
            check(first.landed && first.blocked && first.crossing == null && first.trip.farthest() < 128,
                    "Missing tip landing or natural blocked turn, last outbound stalls=" + first.lastStalls);
            if (first.grassSpur && first.cut > 0)
                check(first.recovered && RESTORED.equals(first.turn) && first.lipStarts >= 5,
                        "Missing paid recovery and blocked walks on the adjacent lip");
            else check(TIP.equals(first.turn) && first.tipStarts >= 5, "Missing blocked walks at the original tip");
        }
        check(!repeated && run.west() && run.turn == null && run.crossing != null
                && (!through || first.crossing.getX() - run.crossing.getX() > 16), "Missing distinct west crossing");
        return true;
    }

    private void spawn(Consumer<String> command) {
        command.accept("spawn " + scout.alias());
        command.accept("mode " + scout.alias() + " manual");
    }

    private String trace(EntityPlayerMPFake p, int now) {
        String context = "scene=" + scene + " scout=" + scout.alias() + " tick=" + now
                + " task=" + tasks.state(scout) + " recovery=" + tasks.climbsOut(scout)
                + (run == null ? " staging" : " age=" + (now - run.started) + " walk=" + run.walks
                + " leg=" + field(MaterialTrip.class, run.trip, "leg")
                + " lastMotion=" + run.motionAge + " " + run.from + "->" + run.previous
                + " step=" + (p == null ? null : p.position().subtract(run.previous))
                + " lastGround=" + run.ground + " unclaimedCuts=" + run.unclaimed);
        if (p == null) return context + " playerMissing=true";
        var stock = new StringJoiner(",", "[", "]");
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            var item = p.getInventory().getItem(i);
            if (!item.isEmpty()) stock.add(i + "=" + item.getItem() + "x" + item.getCount());
        }
        var damage = p.getLastDamageSource(20);
        return context + " feet=" + p.blockPosition() + " position=" + p.position() + " velocity=" + p.getDeltaMovement()
                + " grounded=" + p.onGround() + " fall=" + p.fallDistance + " belowTip=" + (p.getY() < TIP.getY() - .01)
                + " wet=" + p.isInLiquid() + " survival=" + Survival.allowed(scout, p) + " alive=" + p.isAlive()
                + " hp=" + p.getHealth() + "/" + p.getMaxHealth() + " damageStat=" + p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN)
                + " cause=" + (damage == null ? "none" : damage.getMsgId()) + " empty=" + p.getInventory().isEmpty() + " stock=" + stock
                + " grassMined=" + p.getStats().getValue(Stats.BLOCK_MINED, Blocks.GRASS_BLOCK)
                + " stoneMined=" + p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE)
                + " dirtPicked=" + p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIRT)
                + " dirtUsed=" + p.getStats().getValue(Stats.ITEM_USED, Items.DIRT);
    }

    // Disposable setup only. A common ridge opens onto two level grass spurs. The north spur narrows
    // to a visible two-block step down at its end. In the control it continues on the same level.
    private void ridge(ServerLevel level, int north) {
        if (through || north < 70) {
            int width = !through && north >= 58 ? 0 : 1;
            for (int x = -width; x <= width; x++) column(level, START.offset(x, 0, -north));
            // Only the one-wide grass treads in the short fixture can fund emergency recovery.
            if (grass && width == 0) spurGrass.add(START.north(north).below());
            if (scene.equals("stoneLip") && north == 69)
                level.setBlock(LIP, Blocks.COBBLESTONE.defaultBlockState(), 2);
        } else if (north == 70) column(level, TIP);
        if (north >= 8) {
            int west = (int) Math.round((north - 8) * 0.4);
            for (int x = -2; x <= 2; x++) column(level, START.offset(x - west, 0, -north));
        }
    }

    private static void column(ServerLevel level, BlockPos top) {
        level.getChunkAt(top);
        for (int y = SiteStage.FLOOR; y < top.getY(); y++)
            level.setBlock(top.atY(y), (y + 1 == top.getY() ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 2);
    }

    // Independent current-eye checks. Neither sampled cell is supplied to the search.
    private static boolean seen(EntityPlayerMPFake p, NavigationTerrain terrain, BlockPos top) {
        var hit = Sight.soil(p, Vec3.atBottomCenterOf(top).add(0, -.005, 0));
        return Sight.hits(hit, top.below()) && hit.getDirection() == Direction.UP
                && terrain.at(new NavigationRoute.Cell(top.getX(), top.getZ())).level(top.getY());
    }

    private final class Run {
        final UUID id = UUID.randomUUID();
        final boolean grassSpur = scout == FIRST && grass;
        final int started;
        final MaterialTrip trip;
        final float yaw;
        Tasks.Completion end;
        Walk prior;
        BlockPos witness, fork, crossing, turn;
        int walks, maxStalls, lastStalls, tipStarts, lipStarts;
        Vec3 previous, from, ground;
        int motionAge;
        boolean landed, recovering, lipCut, lipPaid, recovered, blocked;
        final List<BlockPos> unclaimed = new ArrayList<>();
        String failure;
        int cut, picked, used;
        int rescues;
        boolean sawMove, sawWork;
        Vec3 rescueEye;
        BlockPos nextCap;

        Run(EntityPlayerMPFake p, int now) {
            started = now;
            from = previous = ground = p.position();
            if (grassSpur && phase >= 0)
                Olympus.LOG.info("LAB_PROGRESS northFork scene={} launch={} entity={} phase={}",
                        scene, now, p.getId(), Math.floorMod(now + p.getId(), 5));
            // Model north as the only free quadrant. The first real dispatch spends its own angle.
            int occupied = 15 ^ (1 << Direction.NORTH.get2DDataValue());
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 46, START, START.offset(1, 1, 1), occupied);
            yaw = field(MaterialTrip.class, trip, "yaw");
            check(trip.heading() == Direction.NORTH && yaw == (first == null ? 180f : 157.5f),
                    "Unexpected sweep history " + yaw);
            tasks.start(scout, p, id, trip, result -> end = result);
        }

        /** On the short spur somebody may walk back to the fork and round by the west lane instead of turning for home. */
        int most() { return !through && scout == FIRST ? 4_200 : 2_100; }

        // At 32 north the west lane is 8–12 blocks west, the straight lane within one block.
        boolean west() { return fork.getX() <= START.getX() - 8; }

        // Only check staged cells on a real mining increment. Each cap can be opened once.
        boolean openings(EntityPlayerMPFake p, int expected) {
            if (!landed || !tasks.climbsOut(scout)) return false;
            int found = 0;
            for (var cells = spurGrass.iterator(); cells.hasNext();) {
                var cap = cells.next();
                if (!p.isWithinBlockInteractionRange(cap, 0)) continue;
                var ray = Sight.soil(p, Vec3.atCenterOf(cap));
                if (ray == null || ray.getType() != HitResult.Type.MISS || !p.level().getBlockState(cap).isAir()) continue;
                cells.remove();
                if (cap.equals(LIP)) lipCut = true;
                unclaimed.add(cap);
                found++;
            }
            return found == expected;
        }

        boolean account(EntityPlayerMPFake p, int now) {
            var stats = p.getStats();
            int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.GRASS_BLOCK);
            int received = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
            int spent = stats.getValue(Stats.ITEM_USED, Items.DIRT);
            if (mined < cut || received < picked || received > mined || spent < used || spent > picked
                    || stats.getValue(Stats.ITEM_DROPPED, Items.DIRT) != 0) return false;
            if (mined > cut && !openings(p, mined - cut)) return false;
            for (int i = picked; i < received; i++) {
                var nearest = unclaimed.stream().min(Comparator.comparingDouble(at -> at.distToCenterSqr(p.position()))).orElse(null);
                if (nearest == null || !nearest.closerToCenterThan(p.position(), 3)) return false;
                unclaimed.remove(nearest);
            }
            // Match the mid-jump debit to the opened tread below the scout. Check the
            // grounded landing separately after recovery releases.
            if (spent > used && lipCut && tasks.climbsOut(scout) && LIP.equals(BlockPos.containing(ground))
                    && RESTORED.equals(p.blockPosition()) && p.level().getBlockState(LIP).is(Blocks.DIRT))
                lipPaid = true;
            if (mined != cut || received != picked || spent != used) {
                cut = mined;
                picked = received;
                used = spent;
                Olympus.LOG.info("LAB_PROGRESS northFork dirt {}", trace(p, now));
            }
            if (picked == used) return p.getInventory().isEmpty();
            int held = 0;
            for (var slot : p.inventoryMenu.slots) {
                var stack = slot.getItem();
                if (stack.isEmpty()) continue;
                if (!stack.is(Items.DIRT) || !stack.getComponentsPatch().isEmpty()) return false;
                held += stack.getCount();
            }
            return held == picked - used;
        }

        // Read only the actual third rescue's first move and first physical work request.
        // HoleExit retains the cumulative footprint and queued steps after the planner returns.
        void third(EntityPlayerMPFake p, int age) {
            if (!recovering) {
                rescues++;
                if (rescues == 3) {
                    rescueEye = p.getEyePosition();
                    nextCap = spurGrass.isEmpty() ? null : spurGrass.getLast();
                }
            }
            if (rescues != 3 || sawWork) return;
            Map<UUID, ?> bodies = field(HoleWatch.class, null, "BODIES");
            Object body = bodies.get(p.getUUID());
            if (body == null || !(field(body.getClass(), body, "exit") instanceof HoleExit exit)) return;
            Object move = field(HoleExit.class, exit, "step");
            Skill work = field(HoleExit.class, exit, "work");
            if (move == null || sawMove && work == null) return;
            HoleWatch.Rounds rounds = field(body.getClass(), body, "rounds");
            Map<BlockPos, BlockState> known = field(HoleExit.class, exit, "remembered");
            Deque<HolePlan.Step> rest = field(HoleExit.class, exit, "rest");
            var nextCut = rest.stream().filter(step -> !step.cuts().isEmpty()).findFirst().orElse(null);
            Olympus.LOG.info("LAB_PROGRESS northFork third scene={} age={} again={} walk={} watch={} start={} entryEye={} eye={} footprint={} firstMove={} move={} tail={} nextCut={} last={} work={} at={} nextCap={} remembered={} south={} stock={}",
                    scene, age, rounds.count, walks, field(body.getClass(), body, "hole"), exit.start(),
                    rescueEye, p.getEyePosition(), exit.hole().size(), !sawMove, move, rest.size(), nextCut,
                    rest.peekLast(), work == null ? null : work.getClass().getSimpleName(), field(HoleExit.class, exit, "working"),
                    nextCap, nextCap == null ? null : known.get(nextCap), nextCap == null ? null : known.get(nextCap.south()),
                    p.getInventory().countItem(Items.DIRT));
            sawMove = true;
            sawWork = work != null;
        }

        boolean observe(EntityPlayerMPFake p, int age) {
            var feet = p.blockPosition();
            boolean tip = !landed && TIP.equals(feet) && p.onGround();
            boolean climbing = tasks.climbsOut(scout);
            if (phase >= 0 && grassSpur && climbing) third(p, age);
            if (lipPaid && !recovered && !climbing && p.onGround() && RESTORED.equals(feet)
                    && p.level().getBlockState(LIP).is(Blocks.DIRT)) recovered = true;
            if (tip || climbing != recovering) {
                landed |= tip;
                recovering = climbing;
                Olympus.LOG.info("LAB_PROGRESS northFork landed={} {}", landed, trace(p, started + age));
            }
            if (!p.position().equals(previous)) {
                from = previous;
                motionAge = age;
                previous = p.position();
            }
            if (p.onGround()) ground = p.position();
            int north = START.getZ() - feet.getZ();
            double distance = Math.hypot(feet.getX() - START.getX(), north);
            // A real failed first job stays red, but we can still measure the next ordinary launch.
            if (grassSpur && fork != null && landed && age <= most() && end != null && id.equals(end.id())
                    && end.status().equals("failed") && !tasks.busy(scout)) {
                failure = end.detail() + " at " + feet;
                Olympus.LOG.info("LAB_PROGRESS northFork failed={} {}", failure, trace(p, started + age));
                return true;
            }
            check(age <= most() && end == null && tasks.current(scout, id) && tasks.assigned(scout, trip),
                    "Incomplete fork run yaw=" + yaw + " at=" + feet + " end=" + end + " " + trip.detail());
            check((int) field(MaterialTrip.class, trip, "reports") == 0 && field(MaterialTrip.class, trip, "lead") == null
                    && field(MaterialTrip.class, trip, "target") == null && field(MaterialTrip.class, trip, "grove") == null,
                    "A sighting redirected the compass at " + feet);
            if (witness == null && p.onGround() && north >= 8 && north <= 13) {
                var view = new NavigationTerrain(p, true).onFoot().surfaceTrip();
                if (seen(p, view, START.north(23)) && seen(p, view, START.north(23).west(6))) witness = feet;
            }
            Skill child = field(MaterialTrip.class, trip, "child");
            int stalls = field(MaterialTrip.class, trip, "stalls");
            maxStalls = Math.max(maxStalls, stalls);
            // homeward clears stalls on the transition. Keep the last outbound sample.
            if (!trip.homebound()) lastStalls = stalls;
            if (!trip.homebound() && child instanceof Walk walk && walk != prior) {
                prior = walk;
                walks++;
                if (landed && p.onGround() && TIP.equals(feet)) tipStarts++;
                if (recovered && p.onGround() && RESTORED.equals(feet)) lipStarts++;
                BlockPos leg = field(MaterialTrip.class, trip, "leg");
                if (walks <= 12) Olympus.LOG.info("LAB_PROGRESS northFork yaw={} age={} walk={} at={} leg={} stalls={}",
                        yaw, age, walks, feet, leg, stalls);
            }
            if (fork == null && p.onGround() && north >= 32) {
                check(witness != null, "Setup miss, both fork treads were not witnessed from the shared approach");
                fork = feet;
                Olympus.LOG.info("LAB_PROGRESS northFork yaw={} age={} sightFrom={} fork={} repeated={}",
                        yaw, age, witness, fork, first != null && first.west() == west());
            }
            if (!trip.homebound() && p.onGround() && distance >= 128 && crossing == null) crossing = feet;
            boolean turned = trip.homebound();
            if (!turned && (crossing == null || trip.farthest() < 128 || north < 128 || !p.onGround())) return false;
            check(fork != null && walks > 0, "No measured fork selection");
            if (turned) {
                turn = feet;
                blocked = p.onGround() && !climbing && MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel())
                        && !(boolean) field(MaterialTrip.class, trip, "recalled") && !(boolean) field(MaterialTrip.class, trip, "spent")
                        && (int) field(MaterialTrip.class, trip, "failures") == 0
                        && MaterialTrip.Turn.noTarget(p.getInventory().countItem(Items.SPRUCE_LOG), lastStalls, false)
                            == MaterialTrip.Turn.BLOCKED_ROUTE;
            }
            Olympus.LOG.info("LAB_PROGRESS northFork yaw={} age={} at={} turned={} walks={} maxStalls={} tipStarts={} farthest={} crossing={} landed={} recovered={} lipStarts={} lastStalls={} blocked={}",
                    yaw, age, feet, turned, walks, maxStalls, tipStarts, trip.farthest(), crossing,
                    landed, recovered, lipStarts, lastStalls, blocked);
            return true;
        }
    }
}
