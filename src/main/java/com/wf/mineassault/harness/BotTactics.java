package com.wf.mineassault.harness;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Terrain reasoning for scripted soldiers on one floor level: walkable cells, exposure to known threats, cover cells
 * (a kneeling body hidden from every threat) with a firing option (stand up, or side-step to a cell that sees the
 * primary threat), and danger-weighted A* routes that prefer cells the threats cannot see.
 */
final class BotTactics {
    static final double KNEEL_LOW = 0.9, KNEEL_HIGH = 1.3, STAND_EYE = 1.62;
    private static final int MAX_NODES = 2500;
    private static final double EXPOSED_COST = 3.5;

    private BotTactics() {}

    /** Feet cell standable: support below (or a low block like a carpet/slab in the cell), feet low, head clear. */
    static boolean walkable(ServerLevel level, BlockPos feet) {
        VoxelShape here = level.getBlockState(feet).getCollisionShape(level, feet);
        if (!level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) return false;
        if (!here.isEmpty()) return here.max(Direction.Axis.Y) <= 0.6
                && level.getBlockState(feet.above(2)).getCollisionShape(level, feet.above(2)).isEmpty();
        BlockPos below = feet.below();
        VoxelShape floor = level.getBlockState(below).getCollisionShape(level, below);
        return !floor.isEmpty() && floor.max(Direction.Axis.Y) >= 0.5;     // full blocks, stairs, top slabs
    }

    static boolean sees(ServerLevel level, Vec3 from, Vec3 to, Entity viewer) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer))
                .getType() == HitResult.Type.MISS;
    }

    /** Some threat eye sees a body standing/kneeling at {@code cell} at height {@code h}. */
    static boolean exposed(ServerLevel level, BlockPos cell, List<Vec3> threats, double h, Entity viewer) {
        Vec3 at = Vec3.atBottomCenterOf(cell).add(0, h, 0);
        for (Vec3 t : threats) if (sees(level, t, at, viewer)) return true;
        return false;
    }

    /** A cover cell and how to shoot from it: {@code peek} is the cell to fire from (== cell: stand up in place). */
    record Cover(BlockPos cell, BlockPos peek, double score) {}

    /**
     * Best cover within {@code radius} of {@code center} (same floor as {@code from}) against {@code threats}
     * (eye positions, primary first). {@code toward} (nullable) rewards cells closer to an objective by at least
     * {@code minProgress}. {@code taken} = other soldiers' cover cells.
     */
    static Cover findCover(ServerLevel level, Entity viewer, BlockPos from, BlockPos center, int radius,
                           List<Vec3> threats, Vec3 toward, double minProgress, List<BlockPos> taken, boolean needPeek) {
        if (threats.isEmpty()) return null;
        Vec3 primary = threats.get(0);
        double startProgress = toward == null ? 0 : horizontal(Vec3.atBottomCenterOf(from), toward);
        Cover best = null;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                BlockPos cell = new BlockPos(center.getX() + dx, from.getY(), center.getZ() + dz);
                if (!walkable(level, cell) || near(cell, taken, 1.5)) continue;
                double progress = toward == null ? 0 : startProgress - horizontal(Vec3.atBottomCenterOf(cell), toward);
                if (toward != null && progress < minProgress) continue;
                if (exposed(level, cell, threats, KNEEL_LOW, viewer) || exposed(level, cell, threats, KNEEL_HIGH, viewer)) {
                    continue;
                }
                BlockPos peek = peekFrom(level, viewer, cell, primary);
                if (peek == null && needPeek) continue;
                double travel = Math.sqrt(from.distSqr(cell));
                double score = (peek == null ? 2 : peek.equals(cell) ? 8 : 6) - 0.35 * travel + 0.6 * progress
                        - 0.15 * Math.abs(horizontal(Vec3.atBottomCenterOf(cell), primary) - 22); // ~22 blocks is a good fight
                if (best == null || score > best.score) best = new Cover(cell, peek == null ? cell : peek, score);
            }
        }
        return best;
    }

    /** The cell to shoot from: stand up in place if that sees {@code target}, else a walkable side-step of 1-2. */
    static BlockPos peekFrom(ServerLevel level, Entity viewer, BlockPos cell, Vec3 target) {
        Vec3 chest = target.subtract(0, 0.6, 0);
        if (sees(level, Vec3.atBottomCenterOf(cell).add(0, STAND_EYE, 0), chest, viewer)) return cell;
        Vec3 d = chest.subtract(Vec3.atBottomCenterOf(cell));
        int sx = (int) Math.signum(-d.z), sz = (int) Math.signum(d.x);   // perpendicular to the threat line
        if (Math.abs(d.x) > Math.abs(d.z)) sx = 0; else sz = 0;
        if (sx == 0 && sz == 0) return null;
        for (int k : new int[]{1, -1, 2, -2}) {
            BlockPos side = cell.offset(sx * k, 0, sz * k);
            if (walkable(level, side) && sees(level, Vec3.atBottomCenterOf(side).add(0, STAND_EYE, 0), chest, viewer)) {
                return side;
            }
        }
        return null;
    }

    /**
     * Danger-weighted A* over walkable cells, stepping up or down one block between neighbours (stairs, slabs, kerbs),
     * so routes reach other floors through staircases. Smoothed waypoints (cell centers, feet height), or empty.
     */
    static List<Vec3> route(ServerLevel level, Entity viewer, BlockPos start, BlockPos goal, List<Vec3> threats) {
        if (start.equals(goal)) return List.of();
        Map<Long, Double> cost = new HashMap<>();
        Map<Long, Long> parent = new HashMap<>();
        Map<Long, Boolean> danger = new HashMap<>();
        PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        long s = start.asLong(), g = goal.asLong();
        cost.put(s, 0.0);
        open.add(new double[]{0, s});
        int expanded = 0;
        long found = Long.MIN_VALUE;
        while (!open.isEmpty() && expanded++ < MAX_NODES) {
            long k = (long) open.poll()[1];
            if (k == g) {
                found = k;
                break;
            }
            BlockPos at = BlockPos.of(k);
            double base = cost.get(k);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    for (int dy : new int[]{0, 1, -1}) {
                        BlockPos c = at.offset(dx, dy, dz);
                        if (!walkable(level, c)) continue;
                        if (dy != 0 && (dx != 0 && dz != 0
                                || dy > 0 && !clear(level, at.above(2))          // head room to step up
                                || dy < 0 && !clear(level, c.above(2)))) continue; // and to step down into
                        if (dy == 0 && dx != 0 && dz != 0 && (!walkable(level, at.offset(dx, 0, 0))
                                || !walkable(level, at.offset(0, 0, dz)))) continue;
                        long ck = c.asLong();
                        double step = (dx != 0 && dz != 0 ? 1.414 : 1) + (dy != 0 ? 0.6 : 0)
                                + (danger.computeIfAbsent(ck, q -> exposed(level, c, threats, KNEEL_HIGH, viewer)) ? EXPOSED_COST : 0);
                        double nc = base + step;
                        if (nc < cost.getOrDefault(ck, Double.MAX_VALUE)) {
                            cost.put(ck, nc);
                            parent.put(ck, k);
                            open.add(new double[]{nc + Math.sqrt(goal.distSqr(c)) + 2 * Math.abs(goal.getY() - c.getY()), ck});
                        }
                        break;                                         // one level per column
                    }
                }
            }
        }
        if (found == Long.MIN_VALUE) return List.of();
        List<BlockPos> cells = new ArrayList<>();
        for (long k = found; k != s; k = parent.get(k)) cells.add(BlockPos.of(k));
        cells.add(start);
        Collections.reverse(cells);
        // string-pull on a level; every change of level is kept as a waypoint
        List<Vec3> out = new ArrayList<>();
        int anchor = 0;
        for (int i = 2; i < cells.size(); i++) {
            BlockPos a = cells.get(anchor), b = cells.get(i);
            if (a.getY() != b.getY() || cells.get(i - 1).getY() != b.getY() || !straight(level, a, b)) {
                out.add(Vec3.atBottomCenterOf(cells.get(i - 1)));
                anchor = i - 1;
            }
        }
        out.add(Vec3.atBottomCenterOf(cells.get(cells.size() - 1)));
        return out;
    }

    private static boolean clear(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** Every cell a body (±0.35) crosses on the segment is walkable. */
    private static boolean straight(ServerLevel level, BlockPos a, BlockPos b) {
        double ax = a.getX() + 0.5, az = a.getZ() + 0.5, bx = b.getX() + 0.5, bz = b.getZ() + 0.5;
        int steps = (int) Math.ceil(Math.hypot(bx - ax, bz - az) * 3);
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps, x = ax + (bx - ax) * t, z = az + (bz - az) * t;
            for (double ox : new double[]{-0.35, 0.35}) {
                for (double oz : new double[]{-0.35, 0.35}) {
                    if (!walkable(level, BlockPos.containing(x + ox, a.getY(), z + oz))) return false;
                }
            }
        }
        return true;
    }

    private static boolean near(BlockPos cell, List<BlockPos> taken, double r) {
        for (BlockPos t : taken) if (t.distSqr(cell) < r * r) return true;
        return false;
    }

    static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    }
