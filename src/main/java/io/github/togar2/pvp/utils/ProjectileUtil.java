package io.github.togar2.pvp.utils;

import io.github.togar2.pvp.collision.PhysicsResult;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.WorldBorder;
import net.minestom.server.instance.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// Copied from Minestom, added singleCollision parameter and removed velocity update
public final class ProjectileUtil {
    private static final double EPSILON = 1.0E-7;

    public static BoundingBox bounds(BoundingBox box, Point position) {
        return new BoundingBox(box.relativeStart().add(position), box.relativeEnd().add(position));
    }

    public static BoundingBox union(BoundingBox first, BoundingBox second) {
        return new BoundingBox(new Vec(Math.min(first.minX(), second.minX()), Math.min(first.minY(), second.minY()),
                Math.min(first.minZ(), second.minZ())), new Vec(Math.max(first.maxX(), second.maxX()),
                Math.max(first.maxY(), second.maxY()), Math.max(first.maxZ(), second.maxZ())));
    }

    public static boolean overlaps(BoundingBox first, BoundingBox second) {
        return first.minX() < second.maxX() && first.maxX() > second.minX()
                && first.minY() < second.maxY() && first.maxY() > second.minY()
                && first.minZ() < second.maxZ() && first.maxZ() > second.minZ();
    }

    public static BoundingBox inflate(BoundingBox box, double margin) {
        return new BoundingBox(box.relativeStart().sub(margin), box.relativeEnd().add(margin));
    }

    public static boolean contains(BoundingBox box, Point point) {
        return point.x() >= box.minX() && point.x() < box.maxX()
                && point.y() >= box.minY() && point.y() < box.maxY()
                && point.z() >= box.minZ() && point.z() < box.maxZ();
    }

    public static @Nullable Intersection clip(BoundingBox box, Point start, Vec movement) {
        var nearest = 1.0;
        var direction = Vec.ZERO;

        if (Math.abs(movement.x()) > EPSILON) {
            var fraction = ((movement.x() > 0.0 ? box.minX() : box.maxX()) - start.x()) / movement.x();

            if (fraction > 0.0 && fraction < nearest
                    && within(start.y() + movement.y() * fraction, box.minY(), box.maxY())
                    && within(start.z() + movement.z() * fraction, box.minZ(), box.maxZ())) {
                nearest = fraction;
                direction = new Vec(Math.signum(movement.x()), 0.0, 0.0);
            }
        }

        if (Math.abs(movement.y()) > EPSILON) {
            var fraction = ((movement.y() > 0.0 ? box.minY() : box.maxY()) - start.y()) / movement.y();

            if (fraction > 0.0 && fraction < nearest
                    && within(start.x() + movement.x() * fraction, box.minX(), box.maxX())
                    && within(start.z() + movement.z() * fraction, box.minZ(), box.maxZ())) {
                nearest = fraction;
                direction = new Vec(0.0, Math.signum(movement.y()), 0.0);
            }
        }

        if (Math.abs(movement.z()) > EPSILON) {
            var fraction = ((movement.z() > 0.0 ? box.minZ() : box.maxZ()) - start.z()) / movement.z();

            if (fraction > 0.0 && fraction < nearest
                    && within(start.x() + movement.x() * fraction, box.minX(), box.maxX())
                    && within(start.y() + movement.y() * fraction, box.minY(), box.maxY())) {
                nearest = fraction;
                direction = new Vec(0.0, 0.0, Math.signum(movement.z()));
            }
        }

        return nearest == 1.0 ? null : new Intersection(nearest, direction);
    }

    private static boolean within(double coordinate, double minimum, double maximum) {
        return coordinate > minimum - EPSILON && coordinate < maximum + EPSILON;
    }

    public static @Nullable BlockHit clipIncludingBorder(Block.Getter blocks, WorldBorder border, Pos start, Pos end) {
        var hit = clipBlocks(blocks, start, end);
        var destination = hit == null ? end : hit.point();

        if (!border.inBounds(start) || border.inBounds(destination)) return hit;

        var radius = border.diameter() * 0.5;
        var maximum = Math.max(-radius, radius - 1.0E-5F);
        var point = destination.withCoord(
                Math.clamp(destination.x(), border.centerX() - radius, border.centerX() + maximum), destination.y(),
                Math.clamp(destination.z(), border.centerZ() - radius, border.centerZ() + maximum));
        var direction = nearestAxis(destination.asVec().sub(start)).mul(-1.0);
        return new BlockHit(Block.AIR, point.asBlockVec(), point, direction);
    }

    private static Vec nearestAxis(Vec movement) {
        var x = Math.abs((float) movement.x());
        var y = Math.abs((float) movement.y());
        var z = Math.abs((float) movement.z());

        if (y >= x && y >= z) return new Vec(0.0, Math.signum(movement.y()), 0.0);

        return z >= x ? new Vec(0.0, 0.0, Math.signum(movement.z())) : new Vec(Math.signum(movement.x()), 0.0, 0.0);
    }

    public static @Nullable BlockHit clipBlocks(Block.Getter blocks, Pos start, Pos end) {
        var movement = end.asVec().sub(start);

        if (movement.lengthSquared() < EPSILON || !Double.isFinite(movement.lengthSquared())) return null;

        var origin = start.sub(movement.mul(EPSILON));
        var step = movement.mul(1.0 + 2.0 * EPSILON);
        var x = origin.blockX();
        var y = origin.blockY();
        var z = origin.blockZ();
        var nextX = boundary(origin.x(), step.x());
        var nextY = boundary(origin.y(), step.y());
        var nextZ = boundary(origin.z(), step.z());

        while (true) {
            var block = blocks.getBlock(x, y, z);

            if (!block.air()) {
                var hit = clipShape(block, new BlockVec(x, y, z), start, movement);

                if (hit != null) return hit;
            }

            if (Math.min(nextX, Math.min(nextY, nextZ)) > 1.0) return null;

            if (nextX < nextY && nextX < nextZ) {
                x += (int) Math.signum(step.x());
                nextX += 1.0 / Math.abs(step.x());
            } else if (nextY < nextZ) {
                y += (int) Math.signum(step.y());
                nextY += 1.0 / Math.abs(step.y());
            } else {
                z += (int) Math.signum(step.z());
                nextZ += 1.0 / Math.abs(step.z());
            }
        }
    }

    private static double boundary(double coordinate, double step) {
        if (step == 0.0) return Double.POSITIVE_INFINITY;

        return (Math.floor(coordinate) + (step > 0.0 ? 1.0 : 0.0) - coordinate) / step;
    }

    public static List<BlockContact> contacts(Block.Getter blocks, BoundingBox box, Pos start, Pos end, boolean includeFire) {
        var movement = end.asVec().sub(start);
        var sections = Math.max(1, (int) Math.ceil(movement.length()));
        var contacts = new ArrayList<BlockContact>();
        var previous = bounds(box, start);

        for (var section = 1; section <= sections; section++) {
            var current = bounds(box, start.add(movement.mul((double) section / sections)));
            var swept = union(previous, current);

            for (var x = swept.relativeStart().blockX(); x <= swept.relativeEnd().blockX(); x++) {
                for (var y = swept.relativeStart().blockY(); y <= swept.relativeEnd().blockY(); y++) {
                    for (var z = swept.relativeStart().blockZ(); z <= swept.relativeEnd().blockZ(); z++) {
                        var block = blocks.getBlock(x, y, z);

                        if (block.air()) continue;

                        var column = block.compare(Block.BUBBLE_COLUMN);

                        if (!column && !includeFire) continue;

                        var lava = FluidUtil.isLava(block);
                        var water = FluidUtil.isWater(block);

                        if (!lava && !water && !block.compare(Block.FIRE) && !block.compare(Block.SOUL_FIRE)) continue;

                        var height = 1.0;

                        if (!column && (lava || water)) {
                            var above = blocks.getBlock(x, y + 1, z);

                            if (!(lava ? FluidUtil.isLava(above) : FluidUtil.isWater(above))) {
                                height = FluidUtil.getOwnHeight(block);
                            }
                        }

                        var volume = new BoundingBox(new Vec(x, y, z).sub(box.relativeEnd()),
                                new Vec(x + 1.0, y + height, z + 1.0).sub(box.relativeStart()));
                        var fraction = 0.0;

                        if (!contains(volume, start)) {
                            var entry = clip(volume, start, movement);

                            if (entry == null) continue;

                            fraction = entry.fraction();
                        }

                        if (fraction > (double) section / sections || section > 1 && fraction <= (double) (section - 1) / sections) continue;

                        var precise = movement.lengthSquared() > 0.99998 || contains(volume, end);
                        contacts.add(new BlockContact(fraction, block, new BlockVec(x, y, z), precise));
                    }
                }
            }

            previous = current;
        }

        contacts.sort(Comparator.comparingDouble(BlockContact::fraction));
        return contacts;
    }

    private static @Nullable BlockHit clipShape(Block block, BlockVec position, Pos start, Vec movement) {
        var shape = block.collisionShape();
        var boxes = shape instanceof ShapeImpl composite ? composite.boundingBoxes()
                : shape instanceof BoundingBox box ? List.of(box) : List.<BoundingBox>of();
        var local = start.sub(position);
        var probe = local.add(movement.mul(0.001));
        Intersection closest = null;

        for (var box : boxes) {
            if (contains(box, probe)) {
                return new BlockHit(block, position, start.add(movement.mul(0.001)), nearestAxis(movement));
            }

            var hit = clip(box, local, movement);

            if (hit != null && (closest == null || hit.fraction() < closest.fraction())) {
                closest = hit;
            }
        }

        return closest == null ? null : new BlockHit(block, position, start.add(movement.mul(closest.fraction())), closest.direction());
    }

    public static @NotNull PhysicsResult simulateMovement(@NotNull Pos entityPosition, @NotNull Vec entityVelocityPerTick,
                                                          @NotNull BoundingBox entityBoundingBox, @NotNull WorldBorder worldBorder,
                                                          @NotNull Block.Getter blockGetter, boolean entityHasPhysics,
                                                          @Nullable PhysicsResult previousPhysicsResult,
                                                          boolean singleCollision) {
        var physicsResult = entityHasPhysics ?
                CollisionUtil.handlePhysics(blockGetter, entityBoundingBox, entityPosition, entityVelocityPerTick, previousPhysicsResult, singleCollision) :
                CollisionUtil.blocklessCollision(entityPosition, entityVelocityPerTick);

        var newPosition = physicsResult.newPosition();
        var newVelocity = physicsResult.newVelocity();

        var positionWithinBorder = CollisionUtil.applyWorldBorder(worldBorder, entityPosition, newPosition);
        return new PhysicsResult(positionWithinBorder, newVelocity, physicsResult.isOnGround(), physicsResult.collisionX(), physicsResult.collisionY(), physicsResult.collisionZ(),
                physicsResult.originalDelta(), physicsResult.collisionPoints(), physicsResult.collisionShapes(), physicsResult.collisionShapePositions(), physicsResult.hasCollision(), physicsResult.collisionFraction());
    }

    public record BlockContact(double fraction, Block block, BlockVec position, boolean precise) {}

    public record Intersection(double fraction, Vec direction) {}

    public record BlockHit(Block block, BlockVec position, Pos point, Vec direction) {}
}
