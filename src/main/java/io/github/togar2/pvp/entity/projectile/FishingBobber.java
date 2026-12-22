package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.feature.projectile.VanillaFishingRodFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.FluidUtil;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.other.FishingHookMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import org.jetbrains.annotations.Nullable;

public class FishingBobber extends CustomEntityProjectile {
    private final boolean legacy;
    private int stuckTime;
    private Entity hooked;
    private State state = State.IN_AIR;

    public FishingBobber(@Nullable Entity shooter, boolean legacy) {
        super(shooter, EntityType.FISHING_BOBBER);
        this.legacy = legacy;
        this.setOwnerEntity(shooter);

        this.setAerodynamics(this.getAerodynamics().withGravity(legacy ? 0.04 : 0.03)
                .withHorizontalAirResistance(0.92).withVerticalAirResistance(0.92));
        this.prepareLaunch();
    }

    @Override
    public void tick(long time) {
        if (!(this.getShooter() instanceof Player shooter)) {
            this.remove();
            return;
        }
        if (this.shouldStopFishing(shooter)) return;

        super.tick(time);
    }

    @Override
    protected void movementTick() {
        if (this.instance.isInVoid(this.position)) {
            this.discard();
            return;
        }

        if (this.onGround) {
            this.stuckTime++;
            if (this.stuckTime >= 1200) {
                this.discard();
                return;
            }
        } else {
            this.stuckTime = 0;
        }

        var instance = this.getInstance();
        if (instance == null) return;

        var liquidHeight = this.getWaterHeight(instance);
        var inWater = liquidHeight > 0.0;
        var ticksPerSecond = MinecraftServer.TICK_PER_SECOND;
        var movement = this.velocity.div(ticksPerSecond);

        switch (this.state) {
            case IN_AIR -> {
                if (this.hooked != null) {
                    this.velocity = Vec.ZERO;
                    this.state = State.HOOKED_ENTITY;
                    return;
                } else if (inWater) {
                    this.velocity = this.velocity.mul(0.3, 0.2, 0.3);
                    this.state = State.BOBBING;
                    return;
                }
            }
            case HOOKED_ENTITY -> {
                this.velocity = Vec.ZERO;

                if (this.hooked != null) {
                    if (this.hooked.isRemoved() || this.hooked.getInstance() != instance
                            || this.hooked instanceof LivingEntity living && living.isDead()) {
                        this.setHookedEntity(null);
                        this.state = State.IN_AIR;
                    } else {
                        var hookedPos = this.hooked.getPosition();
                        this.refreshPosition(hookedPos.withY(hookedPos.y() + this.hooked.getBoundingBox().height() * 0.8));
                    }
                }

                return;
            }
            case BOBBING -> {
                var force = this.position.y() + movement.y() - Math.floor(this.position.y()) - liquidHeight;
                if (Math.abs(force) < 0.01) force += Math.signum(force) * 0.1;

                movement = new Vec(movement.x() * 0.9,
                        movement.y() - force * ThreadLocalRandom.current().nextFloat() * 0.2, movement.z() * 0.9);
            }
        }

        this.velocity = movement.mul(ticksPerSecond);
        var blocks = new ChunkBlockGetter(instance, this.currentChunk, Block.AIR);
        this.movePhysicalProjectile(blocks, true, false, this.state == State.IN_AIR);
        var result = this.getPreviousPhysicsResult();

        if (this.state == State.IN_AIR && result != null && (this.onGround || result.collisionX() || result.collisionZ())) {
            this.velocity = Vec.ZERO;
        }
    }

    private double getWaterHeight(Instance instance) {
        var blockGetter = new ChunkBlockGetter(instance, this.currentChunk, Block.AIR);
        var block = blockGetter.getBlock(this.position);
        if (!FluidUtil.isWater(block)) return 0.0;

        var above = blockGetter.getBlock(this.position.add(0.0, 1.0, 0.0));

        return FluidUtil.isWater(above) ? 1.0 : FluidUtil.getOwnHeight(block);
    }

    @Override
    protected boolean canHit(Entity entity) {
        return super.canHit(entity) || entity instanceof ItemEntity && !entity.isRemoved();
    }

    @Override
    protected boolean sticksToBlocks() {
        return false;
    }

    @Override
    public boolean onHit(Entity entity) {
        if (this.hooked != null) return false;
        this.setHookedEntity(entity);

        if (this.legacy && entity instanceof LivingEntity living) {
            if (entity instanceof Player player
                    && (player == this.getShooter() || player.getGameMode() == GameMode.CREATIVE))
                return false;

            if (living.damage(new Damage(DamageType.GENERIC, null, null, null, 0))) {
                entity.setVelocity(this.calculateLegacyKnockback(entity.getVelocity(), entity.getPosition()));
            }
        }

        return false;
    }

    private void setHookedEntity(@Nullable Entity entity) {
        this.hooked = entity;
        ((FishingHookMeta) this.getEntityMeta()).setHookedEntity(entity);
    }

    private void setOwnerEntity(@Nullable Entity entity) {
        ((FishingHookMeta) this.getEntityMeta()).setOwnerEntity(entity);
    }

    private boolean shouldStopFishing(Player player) {
        var main = player.getItemInMainHand().material() == Material.FISHING_ROD;
        var off = player.getItemInOffHand().material() == Material.FISHING_ROD;
        if (player.isRemoved() || player.isDead() || (!main && !off)
                || (!this.legacy && this.getDistanceSquared(player) > 1024)) {
            this.setOwnerEntity(null);
            this.remove();
            return true;
        }

        return false;
    }

    public int retrieve() {
        if (!(this.getShooter() instanceof Player shooter)) return 0;
        if (this.shouldStopFishing(shooter)) return 0;

        var durability = 0;
        if (this.hooked != null) {
            if (!this.legacy) {
                this.pullEntity(this.hooked);
                this.triggerStatus((byte) 31);
            }
            durability = this.hooked instanceof ItemEntity ? 3 : 5;
        }

        if (this.onGround && !this.legacy) durability = 2;

        this.remove();

        return durability;
    }

    private void pullEntity(Entity entity) {
        var shooter = this.getShooter();
        if (shooter == null) return;

        var shooterPosition = shooter.getPosition();
        var position = this.getPosition();
        var velocity = new Vec(shooterPosition.x() - position.x(), shooterPosition.y() - position.y(),
                shooterPosition.z() - position.z()).mul(0.1);
        velocity = velocity.mul(MinecraftServer.TICK_PER_SECOND);

        if (entity instanceof Player) {
            var pullVelocity = velocity;
            if (entity instanceof CombatPlayer custom) custom.setVelocityNoUpdate(current -> current.add(pullVelocity));
            return;
        }

        entity.setVelocity(entity.getVelocity().add(velocity));
    }

    private Vec calculateLegacyKnockback(Vec currentVelocity, Pos entityPos) {
        currentVelocity = currentVelocity.div(MinecraftServer.TICK_PER_SECOND);

        var position = this.getPosition();
        var dx = position.x() - entityPos.x();
        var dz = position.z() - entityPos.z();

        while (dx * dx + dz * dz < 0.0001) {
            dx = (Math.random() - Math.random()) * 0.01;
            dz = (Math.random() - Math.random()) * 0.01;
        }

        var distance = Math.sqrt(dx * dx + dz * dz);

        var x = currentVelocity.x() / 2;
        var y = currentVelocity.y() / 2;
        var z = currentVelocity.z() / 2;

        x -= dx / distance * 0.4;
        y += 0.4;
        z -= dz / distance * 0.4;

        if (y > 0.4)
            y = 0.4;

        return new Vec(x, y, z).mul(MinecraftServer.TICK_PER_SECOND);
    }

    @Override
    public void remove() {
        var shooter = this.getShooter();
        if (shooter != null) {
            if (shooter.getTag(VanillaFishingRodFeature.FISHING_BOBBER) == this) {
                shooter.removeTag(VanillaFishingRodFeature.FISHING_BOBBER);
            }
        }

        super.remove();
    }

    private enum State {
        IN_AIR,
        HOOKED_ENTITY,
        BOBBING
    }

    @Override
    protected int getUpdateInterval() {
        return 5;
    }
}
