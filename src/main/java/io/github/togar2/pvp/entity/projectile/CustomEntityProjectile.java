package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.collision.PhysicsResult;
import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.ProjectileUtil;
import io.github.togar2.pvp.utils.ProjectileUtil.BlockHit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.Aerodynamics;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.RelativeFlags;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.projectile.ProjectileMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.projectile.ProjectileCollideWithBlockEvent;
import net.minestom.server.event.entity.projectile.ProjectileCollideWithEntityEvent;
import net.minestom.server.event.entity.projectile.ProjectileUncollideEvent;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

public class CustomEntityProjectile extends Entity {
    private static final int MAX_COMPENSATION_TICKS = 10;
    private static final BoundingBox UNSTUCK_BOX = new BoundingBox(0.12, 0.12, 0.12, new Vec(-0.06, -0.06, -0.06));

    private @Nullable Entity shooter;
    protected boolean noClip;
    protected @Nullable Vec collisionDirection;
    protected @Nullable BlockHit blockHit;
    protected @Nullable PhysicsResult previousPhysicsResult;
    private boolean leftOwner;
    private boolean pendingRemoval;
    private int compensationTicks;
    private float previousYaw;
    private float previousPitch;

    public CustomEntityProjectile(@Nullable Entity shooter, EntityType entityType) {
        super(entityType);
        this.collidesWithEntities = false;
        this.preventBlockPlacement = false;
        this.setAerodynamics(new Aerodynamics(this.getAerodynamics().gravity(), 0.99, 0.99));
        this.setShooter(shooter);
        this.setSynchronizationTicks(this.getUpdateInterval());
    }

    private static Entity rootVehicle(Entity entity) {
        while (entity.getVehicle() != null) {
            entity = entity.getVehicle();
        }

        return entity;
    }

    private static BoundingBox bounds(Entity entity) {
        var offset = entity instanceof CustomEntityProjectile projectile ? projectile.hitboxYOffset() : 0.0;
        return ProjectileUtil.bounds(entity.getBoundingBox(), entity.getPosition().add(0.0, offset, 0.0));
    }

    private static boolean intersectsPassengers(Entity entity, BoundingBox area) {
        if (ProjectileUtil.overlaps(area, bounds(entity))) return true;

        for (var passenger : entity.getPassengers()) {
            if (intersectsPassengers(passenger, area)) return true;
        }

        return false;
    }

    private static float lerpRotation(float previous, float target) {
        while (target - previous < -180.0F) {
            previous -= 360.0F;
        }

        while (target - previous >= 180.0F) {
            previous += 360.0F;
        }

        return previous + (target - previous) * 0.2F;
    }

    @Override
    public void tick(long time) {
        var extraTicks = this.compensationTicks;
        this.compensationTicks = 0;

        super.tick(time);

        if (this.isRemoved() || this.pendingRemoval) return;

        for (var tick = 0; tick < extraTicks; tick++) {
            if (this.isStuck()) return;

            this.tick(time);

            if (this.isRemoved() || this.pendingRemoval || this.isStuck()) return;
        }

        if (extraTicks > 0) {
            this.synchronizePosition();
            this.sendPacketToViewers(this.getVelocityPacket());
        }

        if (this.isStuck() && this.shouldUnstuck()) {
            EventDispatcher.call(new ProjectileUncollideEvent(this));
            this.collisionDirection = null;
            this.blockHit = null;
            this.setNoGravity(false);
            this.onUnstuck();
        }
    }

    @Override
    public void setView(float yaw, float pitch) {
        this.previousYaw = yaw;
        this.previousPitch = pitch;
        super.setView(yaw, pitch);
    }

    @Override
    public CompletableFuture<Void> teleport(Pos position) {
        this.previousYaw = position.yaw();
        this.previousPitch = position.pitch();
        return super.teleport(position);
    }

    public @Nullable Entity getShooter() {
        return this.shooter;
    }

    public void setShooter(@Nullable Entity shooter) {
        this.shooter = shooter;

        if (this.getEntityMeta() instanceof ProjectileMeta projectileMeta) {
            projectileMeta.setShooter(shooter);
        }
    }

    public boolean onStuck() {
        return false;
    }

    public boolean onStuck(ProjectileCollideWithBlockEvent event) {
        return this.onStuck();
    }

    public void onUnstuck() {}

    public boolean onHit(Entity entity) {
        return false;
    }

    public boolean isStuck() {
        return this.collisionDirection != null;
    }

    public void shootFrom(Pos from, double power, double spread) {
        this.shoot(from, from.add(Objects.requireNonNull(this.shooter).getPosition().direction()), power, spread);
    }

    @Deprecated
    public void shootTo(Point to, double power, double spread) {
        var owner = Objects.requireNonNull(this.shooter);
        this.shoot(owner.getPosition().add(0.0, owner.getEyeHeight(), 0.0), to, power, spread);
    }

    public void shootFromRotation(float pitch, float yaw, float yBias, double power, double spread) {
        var horizontal = Math.cos(Math.toRadians(pitch));
        this.shoot(-Math.sin(Math.toRadians(yaw)) * horizontal, -Math.sin(Math.toRadians(pitch + yBias)),
                Math.cos(Math.toRadians(yaw)) * horizontal, power, spread);
    }

    public void shoot(double dx, double dy, double dz, double power, double spread) {
        var length = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (length < 1.0E-5) return;

        if (this.shooter != null && CombatRule.PROJECTILE_ACCURACY.on(this.shooter)) spread = 0.0;

        this.prepareLaunch();

        var random = ThreadLocalRandom.current();
        var deviation = 0.0172275 * spread;
        dx = dx / length + (random.nextDouble() - random.nextDouble()) * deviation;
        dy = dy / length + (random.nextDouble() - random.nextDouble()) * deviation;
        dz = dz / length + (random.nextDouble() - random.nextDouble()) * deviation;
        this.velocity = new Vec(dx, dy, dz).mul(MinecraftServer.TICK_PER_SECOND * power);
        this.setView((float) Math.toDegrees(Math.atan2(dx, dz)),
                (float) Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
    }

    @Override
    protected SpawnEntityPacket getSpawnPacket() {
        var packet = super.getSpawnPacket();
        var data = packet.data() == 0 && this.shooter != null ? this.shooter.getEntityId() : packet.data();
        return new SpawnEntityPacket(packet.entityId(), packet.uuid(), packet.type(), packet.position(),
                packet.headRot(), data, this.getVelocityForPacket());
    }

    protected void prepareLaunch() {
        this.compensationTicks = 0;

        if (!(this.shooter instanceof Player player) || !CombatRule.SYNC_PROJECTILES.on(player)) return;

        if (this instanceof WindCharge && player.getPosition().pitch() > 0.0F) return;

        if (this instanceof AbstractArrow) {
            if (player.getItemInOffHand().material() == Material.TNT_MINECART) return;

            for (var slot = 0; slot < 9; slot++) {
                if (player.getInventory().getItemStack(slot).material() == Material.TNT_MINECART) return;
            }
        }

        this.compensationTicks = Math.min(CombatRule.latencyTicks(player), MAX_COMPENSATION_TICKS);
    }

    @Override
    protected void synchronizePosition() {
        if (!this.isStuck()) super.synchronizePosition();
    }

    @Override
    protected void movementTick() {
        this.gravityTickCount = this.isStuck() ? 0 : this.gravityTickCount + 1;

        if (this.vehicle != null || this.isStuck() || this.pendingRemoval) return;

        if (this.instance.isInVoid(this.position)) {
            this.discard();
            return;
        }

        var blocks = new ChunkBlockGetter(this.instance, this.currentChunk, Block.AIR);
        var box = ProjectileUtil.bounds(this.getBoundingBox(), new Vec(0.0, this.hitboxYOffset(), 0.0));
        var water = FluidUtil.getFluidHeights(blocks, this.position, box).water() > 0.0;
        var before = this.shouldUpdateVelocityBeforeMovement();

        if (before) {
            if (this.getAliveTicks() == 0L && water) this.applyBlockEffects(this.position, this.position, blocks);

            this.applyGravity();
            this.applyDrag(water);
        }

        var movement = this.velocity.div(MinecraftServer.TICK_PER_SECOND);

        if (!before && water) this.applyDrag(true);

        this.checkLeftOwner(movement);
        var end = this.position.add(movement);
        var chunk = this.instance.getChunkAt(end);

        if (chunk == null || !chunk.isLoaded()) return;

        this.updateRotation(movement);

        if (this.noClip) {
            this.moveTo(end, blocks);
        } else {
            this.moveAndHit(end, blocks);
        }

        if (this.pendingRemoval || this.isRemoved() || this.isStuck()) return;

        if (!before) {
            if (!water) this.applyDrag(false);

            if (!this.noClip) this.applyGravity();
        }
    }

    protected float computeMargin() {
        return Math.clamp((this.getAliveTicks() + 1L - 2L) / 20.0F, 0.0F, 0.3F);
    }

    protected @Nullable PhysicsResult getPreviousPhysicsResult() {
        return this.previousPhysicsResult;
    }

    protected double hitboxYOffset() {
        return 0.0;
    }

    protected boolean canHit(Entity entity) {
        if (entity.isRemoved()) return false;

        if (entity instanceof LivingEntity living) {
            return !living.isDead() && !(living instanceof Player player && player.getGameMode() == GameMode.SPECTATOR);
        }

        return entity instanceof WindCharge || entity instanceof DamageableEntity;
    }

    protected boolean damageTarget(Entity entity, Damage damage) {
        if (entity instanceof DamageableEntity damageable) return damageable.damage(damage);

        return entity instanceof LivingEntity living && living.damage(damage);
    }

    protected void dealThrownDamage(Entity entity, float amount) {
        this.damageTarget(entity, new Damage(DamageType.THROWN, this, this.shooter, null, amount));
    }

    protected void applyBlockEffects(Pos start, Pos end, Block.Getter blocks) {
        if (this.noClip) return;

        var offset = new Vec(0.0, this.hitboxYOffset(), 0.0);
        var box = ProjectileUtil.inflate(ProjectileUtil.bounds(this.getBoundingBox(), offset), -1.0E-5F);

        for (var contact : ProjectileUtil.contacts(blocks, box, start, end, this instanceof AbstractArrow)) {
            var block = contact.block();

            if (this instanceof AbstractArrow arrow) {
                arrow.applyFireContact(block);
            }

            if (block.compare(Block.BUBBLE_COLUMN) && contact.precise() && !this.isStuck()) {
                var position = contact.position();
                var above = blocks.getBlock(position.blockX(), position.blockY() + 1, position.blockZ());
                var surface = !FluidUtil.isWater(above) && !FluidUtil.isLava(above)
                        && above.collisionShape().relativeEnd().samePoint(Vec.ZERO);
                var lift = Boolean.parseBoolean(block.getProperty("drag")) ? -0.03 : surface ? 0.1 : 0.06;
                this.velocity = this.velocity.add(0.0, lift * MinecraftServer.TICK_PER_SECOND, 0.0);

                if (surface) this.sendSurfaceParticles(position.blockX(), position.blockY(), position.blockZ());
            }
        }
    }

    protected void movePhysicalProjectile(Block.Getter blocks, boolean fishing, boolean attached, boolean checkHits) {
        var movement = this.velocity.div(MinecraftServer.TICK_PER_SECOND);
        this.checkLeftOwner(movement);
        var start = this.position;
        var end = start.add(movement);
        var block = checkHits ? ProjectileUtil.clipIncludingBorder(blocks, this.instance.getWorldBorder(), start, end) : null;
        var hits = checkHits ? this.findHits(block == null ? end : block.point(), blocks) : List.<EntityHit>of();

        if (!fishing && !attached) this.moveWithPhysics(blocks, movement, false);

        var hitEntity = false;

        for (var hit : hits) {
            if (!this.acceptHit(hit)) continue;

            this.redirect(hit.entity());

            if (this.onHit(hit.entity())) this.discard();

            hitEntity = true;
            break;
        }

        if (!hitEntity && block != null && fishing && block.block().air()) {
            movement = movement.mul(-0.1);
        } else if (!hitEntity && block != null) {
            var event = new ProjectileCollideWithBlockEvent(this, block.point(), block.block());
            EventDispatcher.call(event);

            if (!event.isCancelled()) {
                if (fishing) {
                    movement = block.point().asVec().sub(start);
                } else if (this.onStuck(event)) {
                    this.discard();
                }
            }
        }

        if (fishing) {
            if (!hitEntity && !this.onGround && !FluidUtil.isWater(blocks.getBlock(start))) {
                movement = movement.sub(0.0, this.getAerodynamics().gravity(), 0.0);
            }

            this.moveWithPhysics(blocks, movement, true);
        }
    }

    private void moveWithPhysics(Block.Getter blocks, Vec movement, boolean fishing) {
        var start = this.position;
        var result = ProjectileUtil.simulateMovement(start, movement, this.getBoundingBox(),
                this.instance.getWorldBorder(), blocks, this.hasPhysics, this.previousPhysicsResult, false);
        this.previousPhysicsResult = result;
        this.onGround = movement.y() == 0.0 ? this.onGround : result.isOnGround();
        this.updateRotation(movement);
        this.refreshPosition(result.newPosition().withView(this.previousYaw, this.previousPitch));

        if (fishing) this.velocity = result.newVelocity().mul(MinecraftServer.TICK_PER_SECOND);

        this.applyBlockEffects(start, this.position, blocks);

        if (fishing) this.velocity = this.velocity.mul(0.92);
    }

    private void sendSurfaceParticles(int x, int y, int z) {
        var random = ThreadLocalRandom.current();

        for (var index = 0; index < 2; index++) {
            this.sendPacketToViewers(new ParticlePacket(Particle.SPLASH, false, false,
                    x + random.nextDouble(), y + 1.0, z + random.nextDouble(), 0.0F, 0.0F, 0.0F, 1.0F, 1));
            this.sendPacketToViewers(new ParticlePacket(Particle.BUBBLE, false, false,
                    x + random.nextDouble(), y + 1.0, z + random.nextDouble(), 0.0F, 0.01F, 0.0F, 0.2F, 1));
        }
    }

    protected int getUpdateInterval() {
        return 20;
    }

    protected boolean sticksToBlocks() {
        return true;
    }

    protected boolean shouldUpdateVelocityBeforeMovement() {
        return false;
    }

    protected double getWaterInertia() {
        return 1.0;
    }

    private void shoot(Pos from, Point to, double power, double spread) {
        var pitchDifference = -from.pitch() - 45.0F;

        if (pitchDifference == 0.0F) pitchDifference = 0.0001F;

        var dx = to.x() - from.x();
        var dy = to.y() - from.y() + pitchDifference * 0.002145329238474369;
        var dz = to.z() - from.z();

        if (!this.hasNoGravity()) dy += Math.sqrt(dx * dx + dz * dz) * 0.20000000298023224;

        this.shoot(dx, dy, dz, power, spread);
    }

    private void applyGravity() {
        if (!this.hasNoGravity()) {
            this.velocity = this.velocity.sub(0.0, this.getAerodynamics().gravity() * MinecraftServer.TICK_PER_SECOND, 0.0);
        }
    }

    private void applyDrag(boolean water) {
        var aerodynamics = this.getAerodynamics();
        var horizontal = aerodynamics.horizontalAirResistance();
        this.velocity = water ? this.velocity.mul(this.getWaterInertia())
                : this.velocity.mul(horizontal, aerodynamics.verticalAirResistance(), horizontal);
    }

    private void updateRotation(Vec movement) {
        if (movement.isZero()) return;

        var sign = this.noClip ? -1.0 : 1.0;
        var yaw = (float) Math.toDegrees(Math.atan2(sign * movement.x(), sign * movement.z()));
        var pitch = (float) Math.toDegrees(Math.atan2(movement.y(), Math.hypot(movement.x(), movement.z())));
        this.previousYaw = Pos.fixYaw(lerpRotation(this.previousYaw, yaw));
        this.previousPitch = lerpRotation(this.previousPitch, pitch);
    }

    private boolean shouldUnstuck() {
        if (this.blockHit == null) return true;

        var position = this.blockHit.position();
        var block = this.instance.getBlock(position);
        return !block.collisionShape().intersectBox(this.position.sub(position), UNSTUCK_BOX);
    }

    private BoundingBox searchArea(Vec movement) {
        var current = bounds(this);
        return ProjectileUtil.inflate(ProjectileUtil.union(current, ProjectileUtil.bounds(current, movement)), 1.0);
    }

    private void checkLeftOwner(Vec movement) {
        if (!this.leftOwner) {
            this.leftOwner = this.shooter == null || !intersectsPassengers(rootVehicle(this.shooter), this.searchArea(movement));
        }
    }

    private List<EntityHit> findHits(Pos end, Block.Getter blocks) {
        var start = this.position;
        var movement = end.asVec().sub(start);
        var area = this.searchArea(movement);
        var hits = new ArrayList<EntityHit>();
        var owner = this.leftOwner || this.shooter == null ? null : rootVehicle(this.shooter);
        var multiple = this instanceof AbstractArrow && !(this instanceof ThrownTrident);
        var range = 1 + (int) Math.ceil(Math.max(Math.abs(movement.x()), Math.abs(movement.z())) / 16.0);
        this.instance.getEntityTracker().nearbyEntitiesByChunkRange(start, range, EntityTracker.Target.ENTITIES, entity -> {
            if (entity == this || !this.canHit(entity) || owner != null && rootVehicle(entity) == owner) return;

            var target = bounds(entity);

            if (!ProjectileUtil.overlaps(area, target)) return;

            var hit = this.clipTarget(blocks, start, movement, target, multiple);

            if (hit != null) {
                hits.add(new EntityHit(entity, hit, start.distanceSquared(multiple ? entity.getPosition() : hit)));
            }
        });
        hits.sort(Comparator.comparingDouble(EntityHit::distanceSquared));
        return hits;
    }

    private @Nullable Pos clipTarget(Block.Getter blocks, Pos start, Vec movement, BoundingBox target, boolean multiple) {
        var margin = this.computeMargin();

        if (multiple) {
            var exact = ProjectileUtil.clip(target, start, movement);

            if (exact != null) return start.add(movement.mul(exact.fraction()));

            if (margin <= 0.0F) return null;
        }

        var hit = ProjectileUtil.clip(ProjectileUtil.inflate(target, margin), start, movement);

        if (hit == null) return null;

        var point = start.add(movement.mul(hit.fraction()));

        if (!multiple) return point;

        var center = target.relativeStart().add(target.relativeEnd()).mul(0.5).asPos();
        var obstruction = ProjectileUtil.clipIncludingBorder(blocks, this.instance.getWorldBorder(), point, center);
        var end = obstruction == null ? center : obstruction.point();
        return ProjectileUtil.clip(target, point, end.asVec().sub(point)) == null ? null : point;
    }

    private void moveAndHit(Pos end, Block.Getter blocks) {
        var block = this.hasPhysics ? ProjectileUtil.clipIncludingBorder(blocks, this.instance.getWorldBorder(), this.position, end) : null;
        var destination = block == null ? end : block.point();

        var moved = false;

        for (var hit : this.findHits(destination, blocks)) {
            if (!this.acceptHit(hit)) continue;

            if (!moved) {
                this.moveTo(hit.point(), blocks);
                moved = true;
            }

            this.redirect(hit.entity());

            var incoming = this.velocity;

            if (this.onHit(hit.entity())) {
                this.discard();
                return;
            }

            if (this.isRemoved() || this.velocity != incoming
                    || !(this instanceof AbstractArrow arrow) || arrow.getPiercingLevel() <= 0) return;
        }

        this.moveTo(destination, blocks);

        if (block == null) return;

        if (block.block().air() && this instanceof AbstractArrow) {
            this.setVelocity(this.velocity.mul(-0.1));
            return;
        }

        if (!this.sticksToBlocks()) return;

        var event = new ProjectileCollideWithBlockEvent(this, block.point(), block.block());
        EventDispatcher.call(event);

        if (event.isCancelled()) return;

        this.blockHit = block;
        this.collisionDirection = block.direction();
        this.onGround = this.collisionDirection.y() < 0.0;

        if (this instanceof AbstractArrow) {
            var offset = new Vec(Math.signum(this.velocity.x()), Math.signum(this.velocity.y()), Math.signum(this.velocity.z()));
            this.refreshPosition(this.position.sub(offset.mul(0.05F)), true, false);
        }

        this.setNoGravity(true);
        this.setVelocity(Vec.ZERO);

        if (this.onStuck(event)) {
            this.discard();
        } else {
            this.sendPacketToViewers(new EntityTeleportPacket(this.getEntityId(), this.position,
                    Vec.ZERO, RelativeFlags.NONE, this.isOnGround()));
        }
    }

    private boolean acceptHit(EntityHit hit) {
        var event = new ProjectileCollideWithEntityEvent(this, hit.point(), hit.entity());
        EventDispatcher.call(event);
        return !event.isCancelled();
    }

    private void redirect(Entity target) {
        if (target instanceof WindCharge charge) {
            charge.deflect(this.shooter);
        }
    }

    private void moveTo(Pos position, Block.Getter blocks) {
        var start = this.position;
        this.refreshPosition(position.withView(this.previousYaw, this.previousPitch), false, false);
        this.applyBlockEffects(start, position, blocks);
    }

    protected void discard() {
        if (this.pendingRemoval) return;

        this.pendingRemoval = true;
        this.scheduler().scheduleNextProcess(this::remove);
    }

    private record EntityHit(Entity entity, Pos point, double distanceSquared) {}
}
