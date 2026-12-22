package io.github.togar2.pvp.entity;

import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.utils.BlockUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.ProjectileUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.ExperienceOrb;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.metadata.other.ExperienceOrbMeta;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

public final class CombatExperienceOrb extends ExperienceOrb {
    private static final int[] VALUES = {2477, 1237, 617, 307, 149, 73, 37, 17, 7, 3, 1};
    private static final List<Vec> DIRECTIONS = List.of(new Vec(0.0, 0.0, -1.0), new Vec(0.0, 0.0, 1.0),
            new Vec(-1.0, 0.0, 0.0), new Vec(1.0, 0.0, 0.0), new Vec(0.0, 1.0, 0.0));
    private int count = 1;
    private int health = 5;
    private int age;
    private @Nullable Player target;

    public CombatExperienceOrb(short value) {
        super(value);
        ((ExperienceOrbMeta) this.getEntityMeta()).setValue(value);
        var random = ThreadLocalRandom.current();
        this.velocity = new Vec(random.nextDouble(-0.2, 0.2), random.nextDouble(0.4), random.nextDouble(-0.2, 0.2))
                .mul(MinecraftServer.TICK_PER_SECOND);
    }

    public static void award(Instance instance, Pos position, int amount) {
        award(instance, position, Vec.ZERO, amount);
    }

    public static void award(Instance instance, Pos position, Vec direction, int amount) {
        var random = ThreadLocalRandom.current();
        var area = new BoundingBox(position.asVec().sub(0.5), position.asVec().add(0.5));

        for (var value : VALUES) {
            while (amount >= value) {
                amount -= value;
                var group = random.nextInt(40);
                var nearby = nearby(instance, position, area);
                var match = nearby.stream().filter(orb -> orb.matches(group, value)).findFirst();

                if (match.isPresent()) {
                    var orb = match.get();
                    orb.count++;
                    orb.age = 0;
                    continue;
                }

                var orb = new CombatExperienceOrb((short) value);

                if (direction.dot(orb.velocity) < 0.0) orb.velocity = orb.velocity.mul(-1.0);

                var offset = direction.lengthSquared() < 1.0E-10 ? Vec.ZERO : direction.normalize().mul(0.25);
                var spawn = position.add(offset).withView(random.nextFloat() * 360.0F, 0.0F);
                var blocks = new ChunkBlockGetter(instance, instance.getChunkAt(spawn), Block.AIR);
                orb.setInstance(instance, orb.freePosition(blocks, spawn)).thenRun(orb::mergeValues);
            }
        }
    }

    private static List<CombatExperienceOrb> nearby(Instance instance, Pos center, BoundingBox area) {
        var result = new ArrayList<CombatExperienceOrb>();
        var radius = area.relativeEnd().distance(center) + 1.0;
        instance.getEntityTracker().nearbyEntities(center, radius, EntityTracker.Target.EXPERIENCE_ORBS, candidate -> {
            if (candidate instanceof CombatExperienceOrb orb && !orb.isRemoved()
                    && ProjectileUtil.overlaps(area, ProjectileUtil.bounds(orb.getBoundingBox(), orb.getPosition()))) {
                result.add(orb);
            }
        });

        return result;
    }

    private Pos freePosition(Block.Getter blocks, Pos origin) {
        if (!BlockUtil.hasCollision(blocks, origin, this.getBoundingBox())) return origin;

        var coordinatesX = new HashSet<>(List.of(origin.x()));
        var coordinatesY = new HashSet<>(List.of(origin.y()));
        var coordinatesZ = new HashSet<>(List.of(origin.z()));

        for (var x = origin.blockX() - 1; x <= origin.blockX() + 1; x++) {
            for (var y = origin.blockY() - 1; y <= origin.blockY() + 1; y++) {
                for (var z = origin.blockZ() - 1; z <= origin.blockZ() + 1; z++) {
                    var shape = blocks.getBlock(x, y, z).collisionShape();
                    var parts = shape instanceof ShapeImpl composite ? composite.boundingBoxes()
                            : shape instanceof BoundingBox box ? List.of(box) : List.<BoundingBox>of();

                    for (var part : parts) {
                        coordinatesX.add(x + part.minX() - 0.25);
                        coordinatesX.add(x + part.maxX() + 0.25);
                        coordinatesY.add(y + part.minY() - 0.5);
                        coordinatesY.add(y + part.maxY());
                        coordinatesZ.add(z + part.minZ() - 0.25);
                        coordinatesZ.add(z + part.maxZ() + 0.25);
                    }
                }
            }
        }

        var closest = origin;
        var bestDistance = Double.POSITIVE_INFINITY;

        for (var x : coordinatesX) {
            if (Math.abs(x - origin.x()) > 0.25) continue;

            for (var y : coordinatesY) {
                if (Math.abs(y - origin.y()) > 0.25) continue;

                for (var z : coordinatesZ) {
                    if (Math.abs(z - origin.z()) > 0.25) continue;

                    var candidate = origin.withCoord(x, y, z);
                    var distance = origin.distanceSquared(candidate);

                    if (distance >= bestDistance || BlockUtil.hasCollision(blocks, candidate, this.getBoundingBox())) continue;

                    closest = candidate;
                    bestDistance = distance;
                }
            }
        }

        return closest;
    }

    private boolean matches(int group, int value) {
        return (this.getEntityId() - group) % 40 == 0 && this.getExperienceCount() == value;
    }

    private void mergeValues() {
        if (this.instance == null || !CombatRule.EXP_ORB_MERGING.on(this)) return;

        var area = ProjectileUtil.inflate(ProjectileUtil.bounds(this.getBoundingBox(), this.position), 3.0);

        for (var orb : nearby(this.instance, this.position, area)) {
            if (orb == this || orb.count != this.count) continue;

            var sum = this.getExperienceCount() + orb.getExperienceCount();

            if (sum > Short.MAX_VALUE) continue;

            orb.remove();
            this.setExperienceCount((short) sum);
        }
    }

    @Override
    public short getExperienceCount() {
        return (short) ((ExperienceOrbMeta) this.getEntityMeta()).getValue();
    }

    @Override
    public void setExperienceCount(short value) {
        ((ExperienceOrbMeta) this.getEntityMeta()).setValue(value);
    }

    public void consume() {
        if (--this.count <= 0) this.remove();
    }

    public boolean damage(Damage damage) {
        if (this.isRemoved()) return false;

        this.health = (int) (this.health - damage.getAmount());

        if (this.health <= 0) this.remove();

        return true;
    }

    @Override
    protected SpawnEntityPacket getSpawnPacket() {
        return new SpawnEntityPacket(this.getEntityId(), this.getUuid(), this.getEntityType(), this.position,
                this.position.yaw(), 0, this.getVelocityForPacket());
    }

    @Override
    protected void movementTick() {
        var instance = this.getInstance();

        if (instance == null || this.getVehicle() != null) return;

        var blocks = new ChunkBlockGetter(instance, this.getChunk(), Block.STONE);
        var movement = this.velocity.div(MinecraftServer.TICK_PER_SECOND);
        var colliding = BlockUtil.hasCollision(blocks, this.position, this.getBoundingBox());
        var synchronize = false;

        if (FluidUtil.isEyeInWater(blocks, this.position, this.getEyeHeight())) {
            movement = new Vec(movement.x() * 0.99F, Math.min(movement.y() + 5.0E-4F, 0.06F), movement.z() * 0.99F);
        } else if (!colliding && !this.hasNoGravity()) {
            movement = movement.sub(0.0, 0.03, 0.0);
        }

        if (FluidUtil.isLava(blocks.getBlock(this.position))) {
            var random = new Random(this.getUuid().getLeastSignificantBits() ^ instance.getWorldAge());
            movement = new Vec((random.nextFloat() - random.nextFloat()) * 0.2F, 0.2F,
                    (random.nextFloat() - random.nextFloat()) * 0.2F);
            synchronize = true;
        }

        if (this.getAliveTicks() % 20L == 0L) {
            var area = ProjectileUtil.inflate(ProjectileUtil.bounds(this.getBoundingBox(), this.position), 0.5);

            for (var orb : nearby(instance, this.position, area)) {
                if (orb == this || !orb.matches(this.getEntityId(), this.getExperienceCount())) continue;

                this.count += orb.count;
                this.age = Math.min(this.age, orb.age);
                orb.remove();
            }
        }

        this.findTarget(instance);

        if (this.target != null) {
            var offset = this.target.getPosition().asVec().add(0.0, this.target.getEyeHeight() * 0.5, 0.0).sub(this.position);
            var power = 1.0 - offset.length() / 8.0;

            if (offset.lengthSquared() > 1.0E-10) movement = movement.add(offset.normalize().mul(power * power * 0.1));
        } else if (colliding && BlockUtil.hasCollision(blocks, this.position.add(movement), this.getBoundingBox())) {
            movement = this.escape(blocks, movement);
            synchronize = true;
        }

        var result = CollisionUtils.handlePhysics(blocks, instance.getWorldBorder(), this.getBoundingBox(),
                this.position, movement, null, false);

        if (!instance.isChunkLoaded(result.newPosition())) return;

        this.onGround = result.isOnGround();
        this.refreshPosition(result.newPosition(), true, false);
        var friction = 0.98F;

        if (this.onGround) friction *= blocks.getBlock(this.position.sub(0.0, 0.999999F, 0.0)).friction();

        var next = result.newVelocity().mul(friction);

        if (this.onGround && movement.y() < -0.03) next = next.withY(-movement.y() * 0.4);

        this.velocity = next.mul(MinecraftServer.TICK_PER_SECOND);

        if (synchronize) this.sendPacketToViewers(this.getVelocityPacket());
    }

    private void findTarget(Instance instance) {
        if (this.target != null && !this.target.isRemoved() && this.target.getInstance() == instance
                && this.target.getGameMode() != GameMode.SPECTATOR && this.getDistanceSquared(this.target) <= 64.0) return;

        this.target = null;
        instance.getEntityTracker().nearbyEntities(this.position, 8.0, EntityTracker.Target.PLAYERS, player -> {
            if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) return;

            if (this.target == null || this.getDistanceSquared(player) < this.getDistanceSquared(this.target)) {
                this.target = player;
            }
        });
    }

    private Vec escape(Block.Getter blocks, Vec movement) {
        var center = this.position.add(0.0, 0.25, 0.0);
        var offset = center.asVec().sub(center.asBlockVec()).sub(0.5);
        var closest = new Vec(0.0, 1.0, 0.0);
        var distance = Double.POSITIVE_INFINITY;

        for (var direction : DIRECTIONS) {
            var shape = blocks.getBlock(center.add(direction)).collisionShape();
            var full = true;

            for (var face : BlockFace.values()) {
                if (!shape.isFaceFull(face)) {
                    full = false;
                    break;
                }
            }

            if (full) continue;

            var toFace = 0.5 - direction.dot(offset);

            if (toFace < distance) {
                closest = direction;
                distance = toFace;
            }
        }

        var speed = ThreadLocalRandom.current().nextFloat() * 0.2F + 0.1F;
        return movement.sub(closest.mul(closest.dot(movement))).mul(0.75).add(closest.mul(speed));
    }

    @Override
    public void update(long time) {
        if (++this.age >= 6000) this.remove();
    }
}
