package io.github.togar2.pvp.player;

import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.fall.VanillaFallFeature;
import io.github.togar2.pvp.feature.state.VanillaPlayerStateFeature;
import io.github.togar2.pvp.utils.BlockUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.CollisionUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.FluidUtil.FluidHeights;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.Aerodynamics;
import io.github.togar2.pvp.collision.PhysicsResult;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityVelocityEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.UpdateHealthPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.sound.SoundEvent;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.function.Function;

public class CombatPlayerImpl extends Player implements CombatPlayer {
    private static final int DEATH_DURATION = 20;
    private static final ThreadLocal<LinkedHashSet<CombatPlayerImpl>> PACKET_UPDATES = new ThreadLocal<>();

    private volatile int deathTicks;
    private boolean swappingSlot;
    private @Nullable ItemStack appliedMainHand;
    private long nextPositionUpdate;
    private boolean positionPending;
    private boolean processingPackets;
    private boolean deferringHealth;
    private boolean velocityUpdate;
    private boolean horizontalCollision;
    private boolean skipExperienceScan;
    private @Nullable PhysicsResult previousPhysicsResult;
    private Vec stuckSpeedMultiplier;

    public CombatPlayerImpl(PlayerConnection playerConnection, GameProfile profile) {
        super(playerConnection, profile);
        this.stuckSpeedMultiplier = Vec.ZERO;
    }

    @Override
    public void refreshHeldSlot(byte slot) {
        this.swappingSlot = CombatRule.ATTRIBUTE_SWAP.on(this);

        try {
            super.refreshHeldSlot(slot);
        } finally {
            this.swappingSlot = false;
        }
    }

    @Override
    public void updateEquipmentAttributes(ItemStack previous, ItemStack current, EquipmentSlot slot) {
        if (slot == EquipmentSlot.MAIN_HAND && (this.swappingSlot || this.appliedMainHand != null)) {
            if (this.appliedMainHand == null) this.appliedMainHand = previous;

            return;
        }

        super.updateEquipmentAttributes(previous, current, slot);
    }

    @Override
    public void update(long time) {
        if (this.skipExperienceScan) {
            this.skipExperienceScan = false;
            this.experiencePickupCooldown.refreshLastUpdate(time);
        }

        super.update(time);

        if (this.isRemoved()) return;

        if (this.onGround && this.isFlyingWithElytra()) super.refreshOnGround(true);

        if (this.isDead()) {
            if (this.deathTicks < DEATH_DURATION && ++this.deathTicks == DEATH_DURATION) {
                this.triggerStatus((byte) 60);
                this.getViewers().forEach(this::updateOldViewer);
            }
        } else if (this.deathTicks > 0) {
            this.restoreBody();
        }

        if (this.positionPending && !this.isDead() && (this.getAliveTicks() >= this.nextPositionUpdate
                || CombatRule.POSITION_SYNC_EVERY_TICK.on(this))) {
            var previous = this.previousPosition;
            this.refreshPosition(this.position, false, true);
            this.previousPosition = previous;
        }
    }

    public void skipNextExperienceScan() {
        this.skipExperienceScan = true;
    }

    @Override
    public void updateNewViewer(Player player) {
        if (this.deathTicks < DEATH_DURATION) super.updateNewViewer(player);
    }

    @Override
    public void respawn() {
        super.respawn();

        if (!this.isDead()) this.restoreBody();
    }

    private void restoreBody() {
        var hidden = this.deathTicks == DEATH_DURATION;
        this.deathTicks = 0;

        if (hidden) this.getViewers().forEach(this::updateNewViewer);
    }

    @Override
    public boolean hasPredictableViewers() {
        return !CombatRule.FAST_TRACKING.on(this) && super.hasPredictableViewers();
    }

    @Override
    public void setHealth(float health) {
        if (this.deferringHealth || health >= this.getHealth() || PACKET_UPDATES.get() == null) {
            super.setHealth(health);
            return;
        }

        this.deferringHealth = true;

        try {
            super.setHealth(Math.max(0.0F, health));
        } finally {
            this.deferringHealth = false;
        }

        this.sendPacket(new UpdateHealthPacket(this.getHealth(), this.getFood(), this.getFoodSaturation()));
    }

    @Override
    public void sendPacket(SendablePacket packet) {
        if (this.deferringHealth && packet instanceof UpdateHealthPacket) return;

        super.sendPacket(packet);
    }

    @Override
    public void sendPacketToViewersAndSelf(SendablePacket packet) {
        if (packet instanceof EntityMetaDataPacket metadata && metadata.entityId() == this.getEntityId()) {
            this.nextPositionUpdate = 0L;
            var index = MetadataDef.LivingEntity.LIVING_ENTITY_FLAGS.index();
            var hand = metadata.entries().get(index);

            if (hand != null && hand.value() instanceof Byte flags && (flags & 1) != 0 && CombatRule.SHIELD_RESYNC.on(this)) {
                this.sendPacketToViewers(packet);
                var remaining = new HashMap<>(metadata.entries());
                remaining.remove(index);

                if (!remaining.isEmpty()) this.sendPacket(new EntityMetaDataPacket(this.getEntityId(), remaining));

                return;
            }
        }

        super.sendPacketToViewersAndSelf(packet);
    }

    @Override
    public void refreshPosition(Pos newPosition, boolean ignoreView, boolean sendPackets) {
        if (this.isDead()) return;

        if (sendPackets) {
            var tick = this.getAliveTicks();
            this.positionPending = this.processingPackets
                    || tick < this.nextPositionUpdate && !CombatRule.POSITION_SYNC_EVERY_TICK.on(this);
            sendPackets = !this.positionPending;

            if (sendPackets) this.nextPositionUpdate = tick + 2L;
        }

        var destination = ignoreView ? this.position.withCoord(newPosition) : newPosition;

        if (destination.equals(this.lastSyncedPosition) && !destination.equals(this.position)) {
            this.previousPosition = this.position;
            this.setPositionInternal(destination, ignoreView ? this.headRotation : destination.yaw());

            if (!destination.samePoint(this.previousPosition)) this.refreshCoordinate(destination);

            this.positionPending = false;
            return;
        }

        super.refreshPosition(newPosition, ignoreView, sendPackets);
    }

    @Override
    public void refreshOnGround(boolean onGround) {
        if (this.isDead()) return;

        this.onGround = onGround;

        AcceptedMovement.finish(this);
    }

    void acceptFlags(AcceptedMovement movement) {
        this.onGround = movement.grounded();
        this.horizontalCollision = movement.horizontalCollision();
    }

    @Override
    public void interpretPacketQueue() {
        var outer = PACKET_UPDATES.get();
        var affected = outer == null ? new LinkedHashSet<CombatPlayerImpl>() : outer;

        if (outer == null) PACKET_UPDATES.set(affected);

        var processing = this.processingPackets;
        this.processingPackets = true;

        try {
            super.interpretPacketQueue();
            this.finishPacketQueue();
        } finally {
            this.processingPackets = processing;

            if (outer == null) {
                PACKET_UPDATES.remove();

                for (var target : affected) {
                    if (!target.isRemoved()) target.sendImmediateVelocityUpdate();
                }
            }
        }
    }

    private void finishPacketQueue() {
        AcceptedMovement.finish(this);

        if (this.isRemoved() || this.appliedMainHand == null) return;

        var previous = this.appliedMainHand;
        var current = this.getItemInMainHand();
        this.appliedMainHand = null;

        if (!previous.equals(current)) super.updateEquipmentAttributes(previous, current, EquipmentSlot.MAIN_HAND);
    }

    @Override
    public void setVelocity(Vec velocity) {
        var entityVelocityEvent = new EntityVelocityEvent(this, velocity);
        EventDispatcher.callCancellable(entityVelocityEvent, () -> {
            this.velocity = entityVelocityEvent.getVelocity();
            this.velocityUpdate = true;
            this.nextPositionUpdate = 0L;
            var affected = PACKET_UPDATES.get();

            if (affected != null) affected.add(this);
        });
    }

    @Override
    public void setVelocityNoUpdate(Function<Vec, Vec> function) {
        this.velocity = function.apply(this.velocity);
        this.nextPositionUpdate = 0L;
    }

    @Override
    public void withoutVelocityUpdate(Runnable action) {
        var pending = this.velocityUpdate;

        try {
            action.run();
        } finally {
            this.velocityUpdate = pending;
        }
    }

    @Override
    public void sendAttackKnockback(Vec beforeHit) {
        if (!this.velocityUpdate) return;

        this.velocityUpdate = false;

        try {
            this.sendPacket(this.getVelocityPacket());
        } finally {
            this.velocity = beforeHit;
        }
    }

    @Override
    public void sendImmediateVelocityUpdate() {
        if (this.velocityUpdate) {
            this.velocityUpdate = false;
            this.sendPacketToViewersAndSelf(this.getVelocityPacket());
        }
    }

    @Override
    public boolean hasHorizontalCollision() {
        return this.horizontalCollision;
    }

    public boolean isOnGroundAfterTicks(int ticks) {
        if (this.vehicle != null) return false;

        var ticksPerSecond = MinecraftServer.TICK_PER_SECOND;
        var velocity = this.velocity.div(ticksPerSecond);
        var position = this.position;

        var knownMovement = this.getTag(VanillaPlayerStateFeature.KNOWN_MOVEMENT);

        if (knownMovement != null && knownMovement.lengthSquared() > velocity.lengthSquared()) velocity = knownMovement;

        var aerodynamics = this.getAerodynamics();
        var previousResult = this.previousPhysicsResult;
        var stuckSpeedMultiplier = this.stuckSpeedMultiplier;
        var blockGetter = new ChunkBlockGetter(this.instance, this.currentChunk, Block.STONE);

        for (var tick = 0; tick < ticks; tick++) {
            var movementResult = this.simulateMovement(position, velocity, stuckSpeedMultiplier,
                    aerodynamics, tick == 0 && this.onGround, blockGetter, previousResult);
            var physicsResult = movementResult.physicsResult();
            previousResult = physicsResult;
            stuckSpeedMultiplier = movementResult.stuckSpeedMultiplier();

            if (physicsResult.isOnGround()) return true;

            velocity = physicsResult.newVelocity();
            position = physicsResult.newPosition();
        }

        return false;
    }

    @Override
    protected void movementTick() {
        this.sendImmediateVelocityUpdate();
        this.gravityTickCount = this.onGround ? 0 : this.gravityTickCount + 1;
        this.horizontalCollision = false;

        if (this.vehicle != null) return;

        var ticksPerSecond = MinecraftServer.TICK_PER_SECOND;

        var aerodynamics = this.getAerodynamics();
        var blockGetter = new ChunkBlockGetter(this.instance, this.currentChunk, Block.STONE);
        var movementResult = this.simulateMovement(this.position, this.velocity.div(ticksPerSecond), this.stuckSpeedMultiplier,
                aerodynamics, this.onGround, blockGetter, this.previousPhysicsResult);
        var physicsResult = movementResult.physicsResult();
        this.previousPhysicsResult = physicsResult;
        this.stuckSpeedMultiplier = movementResult.stuckSpeedMultiplier();

        var finalChunk = this.instance.getChunkAt(physicsResult.newPosition());

        if (finalChunk == null || !finalChunk.isLoaded()) return;

        this.horizontalCollision = physicsResult.collisionX() || physicsResult.collisionZ();
        var oldHorizontalSpeed = this.velocity.div(ticksPerSecond).withY(0.0).length();
        var newHorizontalSpeed = physicsResult.newVelocity().withY(0.0).length();
        this.velocity = physicsResult.newVelocity().mul(ticksPerSecond);

        this.handleFallFlyingCollision(physicsResult, oldHorizontalSpeed, newHorizontalSpeed);

        this.sendImmediateVelocityUpdate();
    }

    private record MovementResult(PhysicsResult physicsResult, Vec stuckSpeedMultiplier) {}

    private MovementResult simulateMovement(Pos position, Vec velocity, Vec stuckSpeedMultiplier,
                                            Aerodynamics aerodynamics, boolean onGround,
                                            Block.Getter blockGetter, @Nullable PhysicsResult previousPhysicsResult) {
        var fluidHeights = this.isFlying()
                ? new FluidHeights(0.0, 0.0) : FluidUtil.getFluidHeights(blockGetter, position, this.boundingBox);

        if (velocity.x() * velocity.x() + velocity.z() * velocity.z() < 9.0E-6) velocity = new Vec(0.0, velocity.y(), 0.0);

        if (Math.abs(velocity.y()) < 0.003) velocity = velocity.withY(0.0);

        var gravity = this.hasNoGravity() ? 0.0 : this.getAttributeValue(Attribute.GRAVITY);
        var isFalling = velocity.y() <= 0.0;

        if (gravity == Attribute.GRAVITY.defaultValue()) gravity = aerodynamics.gravity();

        if (isFalling && this.hasEffect(PotionEffect.SLOW_FALLING)) gravity = Math.min(gravity, 0.01);

        var stuck = stuckSpeedMultiplier.lengthSquared() > 1.0E-7;
        var delta = stuck ? velocity.mul(stuckSpeedMultiplier) : velocity;

        var gliding = this.isFlyingWithElytra() && fluidHeights.water() <= 0.0 && fluidHeights.lava() <= 0.0
                && !BlockUtil.isClimbable(blockGetter, position);

        if (gliding) delta = this.updateFallFlyingMovement(delta, gravity);

        var physicsResult = this.hasPhysics
                ? CollisionUtil.handlePhysics(blockGetter, this.boundingBox, position, delta, previousPhysicsResult, false)
                : CollisionUtil.blocklessCollision(position, delta);

        var newPosition = CollisionUtil.applyWorldBorder(this.instance.getWorldBorder(),
                position, physicsResult.newPosition());
        var movedVelocity = stuck ? Vec.ZERO : physicsResult.newVelocity();

        Vec newVelocity;

        if (fluidHeights.water() > 0.0) {
            var collidedHorizontally = physicsResult.collisionX() || physicsResult.collisionZ();
            var climbable = collidedHorizontally && BlockUtil.isClimbable(blockGetter, newPosition);
            newVelocity = this.travelInWater(movedVelocity, gravity, isFalling, onGround, climbable);
        } else if (fluidHeights.lava() > 0.0) {
            newVelocity = this.travelInLava(movedVelocity, gravity, isFalling, fluidHeights.lava());
        } else if (gliding) {
            newVelocity = movedVelocity;
        } else {
            newVelocity = this.travelInAir(position, movedVelocity, velocity.y(), blockGetter, aerodynamics, onGround, gravity);
        }

        if (physicsResult == previousPhysicsResult && newVelocity.samePoint(physicsResult.newVelocity())
                && newPosition.samePoint(physicsResult.newPosition())) {
            return new MovementResult(physicsResult, this.collectStuckSpeedMultiplier(blockGetter, newPosition));
        }

        var newPhysicsResult = new PhysicsResult(newPosition, newVelocity, physicsResult.isOnGround(),
                physicsResult.collisionX(), physicsResult.collisionY(), physicsResult.collisionZ(),
                physicsResult.originalDelta(), physicsResult.collisionPoints(), physicsResult.collisionShapes(),
                physicsResult.collisionShapePositions(), physicsResult.hasCollision(), physicsResult.collisionFraction());

        return new MovementResult(newPhysicsResult, this.collectStuckSpeedMultiplier(blockGetter, newPosition));
    }

    private static float modifiedFriction(float friction, float modifier) {
        return Math.clamp(1.0F - (1.0F - friction) * modifier, 0.0F, 1.0F);
    }

    private Vec travelInAir(Pos position, Vec movement, double originalVertical, Block.Getter blocks,
                            Aerodynamics aerodynamics, boolean grounded, double gravity) {
        var modifier = (float) this.getAttributeValue(Attribute.AIR_DRAG_MODIFIER);
        var horizontal = modifiedFriction((float) aerodynamics.horizontalAirResistance(), modifier);

        if (grounded && (movement.x() != 0.0 || movement.z() != 0.0)) {
            var support = VanillaFallFeature.getOnPos(this, this.previousPosition, position, true, 0.500001F);
            horizontal *= modifiedFriction((float) blocks.getBlock(support).friction(), (float) this.getAttributeValue(Attribute.FRICTION_MODIFIER));
        }

        var vertical = movement.y();
        var levitation = this.getEffect(PotionEffect.LEVITATION);

        if (this.isFlying()) {
            vertical = originalVertical * 0.6;
        } else {
            vertical += levitation == null ? -gravity : (0.05 * (levitation.potion().amplifier() + 1) - vertical) * 0.2;
            vertical *= modifiedFriction((float) aerodynamics.verticalAirResistance(), modifier);
        }

        return new Vec(movement.x() * horizontal, vertical, movement.z() * horizontal);
    }

    private Vec updateFallFlyingMovement(Vec movement, double gravity) {
        var look = this.position.direction();
        var lean = Math.toRadians(this.position.pitch());
        var lookHorizontal = Math.sqrt(look.x() * look.x() + look.z() * look.z());
        var moveHorizontal = Math.sqrt(movement.x() * movement.x() + movement.z() * movement.z());
        var lift = Math.cos(lean) * Math.cos(lean);

        movement = movement.add(0.0, gravity * (-1.0 + lift * 0.75), 0.0);
        if (movement.y() < 0.0 && lookHorizontal > 0.0) {
            var convert = movement.y() * -0.1 * lift;
            movement = movement.add(look.x() * convert / lookHorizontal, convert, look.z() * convert / lookHorizontal);
        }

        if (lean < 0.0 && lookHorizontal > 0.0) {
            var convert = moveHorizontal * -Math.sin(lean) * 0.04;
            movement = movement.add(-look.x() * convert / lookHorizontal, convert * 3.2, -look.z() * convert / lookHorizontal);
        }

        if (lookHorizontal > 0.0) {
            movement = movement.add(
                    (look.x() / lookHorizontal * moveHorizontal - movement.x()) * 0.1, 0.0,
                    (look.z() / lookHorizontal * moveHorizontal - movement.z()) * 0.1
            );
        }

        return movement.mul(0.99F, 0.98F, 0.99F);
    }

    private Vec travelInWater(Vec movement, double gravity, boolean isFalling, boolean onGround, boolean climbable) {
        var slowDown = this.isSprinting() ? 0.9F : 0.8F;
        var waterWalker = (float) this.getAttributeValue(Attribute.WATER_MOVEMENT_EFFICIENCY);

        if (!onGround) waterWalker *= 0.5F;

        if (waterWalker > 0.0F) slowDown += (0.54600006F - slowDown) * waterWalker;

        if (this.hasEffect(PotionEffect.DOLPHINS_GRACE)) slowDown = 0.96F;

        if (climbable) movement = movement.withY(0.2);

        return this.applyFluidFallingAdjustment(movement.mul(slowDown, 0.8F, slowDown), gravity, isFalling);
    }

    private Vec travelInLava(Vec movement, double gravity, boolean isFalling, double lavaHeight) {
        var jumpThreshold = this.getEyeHeight() < 0.4 ? 0.0 : 0.4;

        if (lavaHeight <= jumpThreshold) {
            movement = this.applyFluidFallingAdjustment(movement.mul(0.5, 0.8F, 0.5), gravity, isFalling);
        } else {
            movement = movement.mul(0.5);
        }

        if (gravity != 0.0) movement = movement.sub(0.0, gravity / 4.0, 0.0);

        return movement;
    }

    private Vec applyFluidFallingAdjustment(Vec movement, double gravity, boolean isFalling) {
        if (gravity == 0.0 || this.isSprinting()) return movement;

        double verticalMovement;

        if (isFalling && Math.abs(movement.y() - 0.005) >= 0.003
                && Math.abs(movement.y() - gravity / 16.0) < 0.003) {
            verticalMovement = -0.003;
        } else {
            verticalMovement = movement.y() - gravity / 16.0;
        }

        return movement.withY(verticalMovement);
    }

    private Vec collectStuckSpeedMultiplier(Block.Getter blockGetter, Pos position) {
        if (this.isFlying()) return Vec.ZERO;

        return BlockUtil.getStuckSpeedMultiplier(blockGetter, position, this.boundingBox, this.hasEffect(PotionEffect.WEAVING));
    }

    private void handleFallFlyingCollision(PhysicsResult physicsResult, double oldHorizontalSpeed, double newHorizontalSpeed) {
        if (!this.isFlyingWithElytra()) return;
        if (!physicsResult.collisionX() && !physicsResult.collisionZ()) return;

        var speedDifference = oldHorizontalSpeed - newHorizontalSpeed;
        var damage = (float) (speedDifference * 10.0 - 3.0);
        if (!(damage > 0.0F)) return;

        ViewUtil.viewersAndSelf(this).playSound(Sound.sound(
                damage > 4.0F ? SoundEvent.ENTITY_PLAYER_BIG_FALL : SoundEvent.ENTITY_PLAYER_SMALL_FALL,
                Sound.Source.PLAYER,
                1.0F,
                1.0F
        ), this);

        this.damage(DamageType.FLY_INTO_WALL, damage);
    }
}
