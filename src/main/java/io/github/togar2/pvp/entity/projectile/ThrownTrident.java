package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.projectile.AbstractArrowMeta;
import net.minestom.server.entity.metadata.projectile.ThrownTridentMeta;
import net.minestom.server.event.entity.projectile.ProjectileCollideWithBlockEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.enchant.EffectComponent;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.utils.time.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

public class ThrownTrident extends AbstractArrow {
    private final ItemStack tridentItem;
    private boolean damageDone;
    private boolean hasStartedReturning;

    public ThrownTrident(@Nullable Entity shooter, ItemStack tridentItem, EnchantmentFeature enchantmentFeature) {
        super(shooter, EntityType.TRIDENT, enchantmentFeature);
        this.tridentItem = tridentItem;
        this.setWeaponItem(tridentItem);

        var meta = ((ThrownTridentMeta) this.getEntityMeta());
        var loyalty = (int) this.enchantmentFeature.modifyConditionalValue(
                tridentItem, EffectComponent.TRIDENT_RETURN_ACCELERATION, 0.0F
        );
        meta.setLoyaltyLevel((byte) Math.min(Math.max(loyalty, 0), 127));

        meta.setHasEnchantmentGlint(!Objects.requireNonNull(tridentItem.get(DataComponents.ENCHANTMENTS))
                .enchantments().isEmpty());
    }

    @Override
    protected void movementTick() {
        if (this.stuckTime > 4) this.damageDone = true;

        var shooter = this.getShooter();
        var loyalty = ((ThrownTridentMeta) this.getEntityMeta()).getLoyaltyLevel();
        if (loyalty > 0 && (this.damageDone || this.isNoClip()) && shooter != null) {
            if (shooter.isRemoved() || (shooter instanceof LivingEntity living && living.isDead())
                    || (shooter instanceof Player player && player.getGameMode() == GameMode.SPECTATOR)) {
                if (this.pickupMode == PickupMode.ALLOWED)
                    EntityUtil.spawnItemAtLocation(this, this.tridentItem, 0.1);
                this.discard();
                return;
            } else {
                var ownerEyePosition = shooter.getPosition().add(0, shooter.getEyeHeight(), 0);
                if (!(shooter instanceof Player) && this.getPosition().distance(ownerEyePosition) < shooter.getBoundingBox().width() + 1.0) {
                    this.discard();
                    return;
                }

                this.setNoClip(true);
                this.setNoGravity(true);
                this.collisionDirection = null;
                this.blockHit = null;
                ((AbstractArrowMeta) this.getEntityMeta()).setInGround(false);
                var vector = ownerEyePosition.asVec().sub(this.position);
                this.refreshPosition(this.position.add(0, vector.y() * 0.015 * loyalty, 0), true, false);
                var direction = vector.lengthSquared() < 1.0E-10 ? Vec.ZERO : vector.normalize();
                this.velocity = this.velocity.mul(0.95).add(direction.mul(0.05 * loyalty * MinecraftServer.TICK_PER_SECOND));

                if (!this.hasStartedReturning) {
                    this.getViewersAsAudience().playSound(Sound.sound(
                            SoundEvent.ITEM_TRIDENT_RETURN, Sound.Source.NEUTRAL,
                            10.0F, 1.0F
                    ), this.position.x(), this.position.y(), this.position.z());
                    this.hasStartedReturning = true;
                    this.synchronizeNextTick();
                }
            }
        }

        super.movementTick();
    }

    @Override
    protected boolean canHit(Entity entity) {
        return !this.damageDone && super.canHit(entity);
    }

    private void deflectBack() {
        this.setVelocity(this.velocity.mul(-0.01, -0.1, -0.01));
        var position = this.getPosition();
        this.refreshPosition(position.withYaw(position.yaw() + 170.0F + 20.0F * ThreadLocalRandom.current().nextFloat()));
    }

    @Override
    public boolean onHit(@NotNull Entity entity) {
        if (this.damageDone) return false;
        var shooter = this.getShooter();

        if (!(entity instanceof LivingEntity living)) {
            var damageObj = new Damage(DamageType.TRIDENT, this, shooter == null ? this : shooter, null, 8.0F);
            this.damageDone = true;
            this.damageTarget(entity, damageObj);

            this.deflectBack();
            this.getViewersAsAudience().playSound(Sound.sound(
                    SoundEvent.ITEM_TRIDENT_HIT, Sound.Source.NEUTRAL,
                    1.0F, 1.0F
            ), this.position.x(), this.position.y(), this.position.z());

            return false;
        }

        var damage = 8.0F + this.enchantmentFeature.getAttackDamage(this.tridentItem, living);
        var damageObj = new Damage(DamageType.TRIDENT, this, shooter == null ? this : shooter, null, damage);
        this.damageDone = true;
        var damaged = living.damage(damageObj);

        if (!damaged && entity.getEntityType() == EntityType.ENDERMAN) return false;

        if (damaged && shooter instanceof LivingEntity livingShooter) {
            this.enchantmentFeature.onProjectileHit(livingShooter, living, this.tridentItem);
        }

        if (damaged && this.canChannel(living)) {
            this.channelLightning(living.getPosition());
        }

        this.deflectBack();
        this.getViewersAsAudience().playSound(Sound.sound(
                SoundEvent.ITEM_TRIDENT_HIT, Sound.Source.NEUTRAL,
                1.0F, 1.0F
        ), this.position.x(), this.position.y(), this.position.z());

        return false;
    }

    @Override
    public boolean onStuck(ProjectileCollideWithBlockEvent event) {
        if (this.isLightningRod(event.getBlock()) && this.canChannel(event.getCollisionPosition())) {
            this.channelLightning(event.getCollisionPosition());
        }

        return super.onStuck(event);
    }

    @Override
    public boolean canBePickedUp(@Nullable Player player) {
        if (player == null) return true;
        if (this.getShooter() == player || this.getShooter() == null) {
            return super.canBePickedUp(player);
        } else return false;
    }

    @Override
    public boolean pickup(Player player) {
        return super.pickup(player)
                || (this.isNoClip() && this.getShooter() == player && player.getInventory().addItemStack(this.tridentItem));
    }

    @Override
    protected void tickRemoval() {
        var loyalty = ((ThrownTridentMeta) this.getEntityMeta()).getLoyaltyLevel();
        if (this.pickupMode != PickupMode.ALLOWED || loyalty <= 0)
            super.tickRemoval();
    }

    @Override
    protected SoundEvent getDefaultSound() {
        return SoundEvent.ITEM_TRIDENT_HIT_GROUND;
    }

    @Override
    protected double getWaterInertia() {
        return 0.99;
    }

    @Override
    protected ItemStack getPickupItem() {
        return this.tridentItem;
    }

    private boolean canChannel(Point point) {
        if (!this.hasChanneling()) return false;

        var instance = this.getInstance();

        if (instance == null) return false;
        if (instance.getWeather().thunderLevel() <= 0.0F) return false;
        if (!FluidUtil.hasOpenSky(instance)) return false;

        return FluidUtil.isRainingAt(instance, point.blockX(), point.blockY(), point.blockZ());
    }

    private boolean canChannel(Entity entity) {
        if (!this.hasChanneling()) return false;

        var instance = this.getInstance();

        if (instance == null) return false;
        if (instance.getWeather().thunderLevel() <= 0.0F) return false;
        if (!FluidUtil.hasOpenSky(instance)) return false;

        return FluidUtil.isInRain(entity);
    }

    private boolean hasChanneling() {
        return this.tridentItem.get(DataComponents.ENCHANTMENTS).level(Enchantment.CHANNELING) > 0;
    }

    private void channelLightning(Point point) {
        var instance = Objects.requireNonNull(this.getInstance());
        var lightning = new Entity(EntityType.LIGHTNING_BOLT);

        lightning.setInstance(instance, point);
        lightning.scheduleRemove(20, TimeUnit.SERVER_TICK);
        ViewUtil.viewersAndSelf(this).playSound(Sound.sound(
                SoundEvent.ITEM_TRIDENT_THUNDER, Sound.Source.WEATHER,
                5.0F, 1.0F
        ), point.x(), point.y(), point.z());

        this.damageLightningEntities(instance, point);
    }

    private void damageLightningEntities(Instance instance, Point point) {
        for (var entity : instance.getNearbyEntities(point, 10.0)) {
            this.damageLightningEntity(point, entity);
        }
    }

    private void damageLightningEntity(Point point, Entity entity) {
        if (!(entity instanceof LivingEntity livingEntity)) {
            return;
        }

        var position = entity.getPosition();

        if (Math.abs(position.x() - point.x()) > 3.0
                || position.y() - point.y() < -3.0
                || position.y() - point.y() > 9.0
                || Math.abs(position.z() - point.z()) > 3.0) {
            return;
        }

        this.setFireTicks(livingEntity, 8 * MinecraftServer.TICK_PER_SECOND);
        livingEntity.damage(DamageType.LIGHTNING_BOLT, 5.0F);
    }

    private boolean isLightningRod(Block block) {
        return block.key().value().endsWith("lightning_rod");
    }
}
