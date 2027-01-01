package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.events.PickupEntityEvent;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.enchantment.VanillaEnchantmentFeature;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.FluidUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.projectile.AbstractArrowMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.play.ChangeGameStatePacket;
import net.minestom.server.network.packet.server.play.CollectItemPacket;
import net.minestom.server.sound.SoundEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public abstract class AbstractArrow extends CustomEntityProjectile {
    private static final double ARROW_BASE_DAMAGE = 2.0;

    protected int pickupDelay;
    protected int stuckTime;
    protected PickupMode pickupMode = PickupMode.DISALLOWED;
    protected int ticks;
    private double baseDamage = ARROW_BASE_DAMAGE;
    private double damageBonus = 0.0;
    private double knockback;
    private ItemStack weaponItem = ItemStack.AIR;
    private SoundEvent soundEvent = getDefaultSound();

    private final Set<Integer> piercingIgnore = new HashSet<>();
    private int fireTicksLeft = 0;

    protected final EnchantmentFeature enchantmentFeature;

    public AbstractArrow(@Nullable Entity shooter, @NotNull EntityType entityType,
                         EnchantmentFeature enchantmentFeature) {
        super(shooter, entityType);
        this.enchantmentFeature = enchantmentFeature;

        if (shooter instanceof Player) {
            pickupMode = ((Player) shooter).getGameMode() == GameMode.CREATIVE ? PickupMode.CREATIVE_ONLY : PickupMode.ALLOWED;
        }
    }

    @Override
    protected void movementTick() {
        if (this.pickupDelay > 0) this.pickupDelay--;

        if (this.isOnFire() && (FluidUtil.isInRain(this) || FluidUtil.isTouchingWater(this))) {
            this.setFireTicksLeft(0);
        }

        if (this.isStuck()) {
            this.stuckTime++;
            this.tickRemoval();

            if (this.isRemoved()) return;

            this.applyBlockEffects(this.position, this.position, new ChunkBlockGetter(this.instance, this.currentChunk, Block.AIR));
        } else {
            this.stuckTime = 0;
        }

        super.movementTick();
    }

    @Override
    public void update(long time) {
        if (this.isRemoved()) return;

        if (this.fireTicksLeft > 0) {
            if (this.entityMeta.isOnFire()) {
                this.fireTicksLeft--;
                if (this.fireTicksLeft == 0) {
                    this.entityMeta.setOnFire(false);
                }
            } else {
                this.fireTicksLeft = 0;
            }
        }

        // Pickup
        if (canBePickedUp(null)) {
            instance.getEntityTracker().nearbyEntities(position, 5, EntityTracker.Target.PLAYERS,
                    player -> {
                        if (!player.canPickupItem()) return;

                        // Do not pickup if not visible
                        if (!isViewer(player))
                            return;

                        if (isRemoved() || !canBePickedUp(player))
                            return;

                        if (player.getBoundingBox().growSymmetrically(1.0, 0.5, 1.0)
                                .intersectEntity(player.getPosition(), this)) {
                            var event = new PickupEntityEvent(player, this);
                            EventDispatcher.callCancellable(event, () -> {
                                if (pickup(player)) {
                                    player.sendPacketToViewersAndSelf(new CollectItemPacket(
                                            getEntityId(), player.getEntityId(), 1
                                    ));
                                    remove();
                                }
                            });
                        }
                    });
        }

    }

    public void setFireTicksLeft(int fireTicksLeft) {
        this.fireTicksLeft = fireTicksLeft;
        this.entityMeta.setOnFire(fireTicksLeft > 0);
    }

    void applyFireContact(Block block) {
        if (FluidUtil.isWater(block)) {
            this.setFireTicksLeft(0);
            return;
        }

        var duration = (FluidUtil.isLava(block) ? 15 : 8) * MinecraftServer.TICK_PER_SECOND;
        this.setFireTicksLeft(Math.max(duration, this.fireTicksLeft));
    }

    protected void tickRemoval() {
        ticks++;
        if (ticks >= 1200) {
            this.discard();
        }
    }

    @Override
    public void onUnstuck() {
        ((AbstractArrowMeta) getEntityMeta()).setInGround(false);
        var random = ThreadLocalRandom.current();
        setVelocity(velocity.mul(
                random.nextDouble() * 0.2,
                random.nextDouble() * 0.2,
                random.nextDouble() * 0.2
        ));
        ticks = 0;
    }

    @Override
    protected boolean canHit(Entity entity) {
        if (entity instanceof Player player && this.getShooter() instanceof Player shooter
                && !EntityUtil.canHarmPlayer(shooter, player)) return false;

        return super.canHit(entity) && !this.piercingIgnore.contains(entity.getEntityId());
    }

    @Override
    public boolean onHit(@NotNull Entity entity) {
        if (piercingIgnore.contains(entity.getEntityId())) return false;

        var random = ThreadLocalRandom.current();

        var movementSpeed = (float) (this.getVelocity().length() / MinecraftServer.TICK_PER_SECOND);
        var damage = (int) Math.ceil(Math.clamp(
                movementSpeed * baseDamage, 0.0, 2.147483647E9));

        if (getPiercingLevel() > 0) {
            if (piercingIgnore.size() >= getPiercingLevel() + 1) {
                return true;
            }

            piercingIgnore.add(entity.getEntityId());
        }

        if (isCritical()) {
            var randomDamage = (long) random.nextInt(damage / 2 + 2);
            damage = (int) Math.min(randomDamage + damage, Integer.MAX_VALUE);
        }

        damage = (int) Math.min(damage + this.damageBonus, 2.147483647E9);

        var shooter = getShooter();
        var damageObj = new Damage(
                DamageType.ARROW,
                this, Objects.requireNonNullElse(shooter, this),
                null, damage
        );
        var position = this.getPosition();

        var previousFire = entity instanceof LivingEntity target ? target.getFireTicks() : 0;

        if (this.isOnFire() && entity instanceof LivingEntity target) {
            this.setFireTicks(target, 5 * MinecraftServer.TICK_PER_SECOND);
        }

        var damaged = this.damageTarget(entity, damageObj);

        if (damaged && entity instanceof LivingEntity living) {

            if (getPiercingLevel() <= 0) {
                living.setArrowCount(living.getArrowCount() + 1);
            }

            if (knockback > 0) {
                var knockbackResistance = Math.max(0.0, 1.0 - living.getAttributeValue(Attribute.KNOCKBACK_RESISTANCE));
                var direction = this.getVelocity().withY(0.0).div(MinecraftServer.TICK_PER_SECOND);
                var horizontal = direction.length() < 1.0E-4 ? Vec.ZERO
                        : direction.normalize().mul(this.knockback * 0.6 * knockbackResistance);

                if (horizontal.lengthSquared() > 0) {
                    var knockbackVec = new Vec(horizontal.x(), 0.1, horizontal.z())
                            .mul(MinecraftServer.TICK_PER_SECOND);
                    living.setVelocity(living.getVelocity().add(knockbackVec));
                }
            }

            if (shooter instanceof LivingEntity livingShooter) {
                this.enchantmentFeature.onProjectileHit(livingShooter, living, this.weaponItem);
            }

            onHurt(living);

            if (living != shooter && living instanceof Player
                    && shooter instanceof Player shooterPlayer && !isSilent()) {
                shooterPlayer.sendPacket(new ChangeGameStatePacket(ChangeGameStatePacket.Reason.ARROW_HIT_PLAYER, 0.0F));
            }
        }

        if (damaged) {
            if (!isSilent()) {
                getViewersAsAudience().playSound(Sound.sound(
                        getSound(), Sound.Source.NEUTRAL,
                        1.0F, 1.2F / (random.nextFloat() * 0.2F + 0.9F)
                ), position.x(), position.y(), position.z());
            }

            return getPiercingLevel() <= 0;
        } else {
            if (entity.getEntityType() == EntityType.ENDERMAN) return false;

            if (entity instanceof LivingEntity target && target.getFireTicks() != previousFire) {
                VanillaEnchantmentFeature.setScaledFireTicks(target, previousFire);
            }

            setVelocity(getVelocity().mul(-0.1));
            refreshPosition(position.withYaw(position.yaw() + 170.0F + 20.0F * ThreadLocalRandom.current().nextFloat()));

            if (this.getVelocity().div(MinecraftServer.TICK_PER_SECOND).lengthSquared() < 1.0E-7) {
                if (pickupMode == PickupMode.ALLOWED) {
                    EntityUtil.spawnItemAtLocation(this, getPickupItem(), 0.1);
                }

                return true;
            }
        }

        return false;
    }

    @Override
    public boolean onStuck() {
        if (!isSilent()) {
            var random = ThreadLocalRandom.current();
            var position = this.getPosition();
            getViewersAsAudience().playSound(Sound.sound(
                    getSound(), Sound.Source.NEUTRAL,
                    1.0F, 1.2F / (random.nextFloat() * 0.2F + 0.9F)
            ), position.x(), position.y(), position.z());
        }

        pickupDelay = 7;
        ((AbstractArrowMeta) getEntityMeta()).setInGround(true);
        setCritical(false);
        setPiercingLevel((byte) 0);
        setSound(SoundEvent.ENTITY_ARROW_HIT);
        piercingIgnore.clear();

        return false;
    }

    public boolean canBePickedUp(@Nullable Player player) {
        if (!(onGround || hasNoGravity()) || pickupDelay > 0) {
            return false;
        }

        return switch (pickupMode) {
            case ALLOWED -> true;
            case CREATIVE_ONLY -> player == null || player.getGameMode() == GameMode.CREATIVE;
            default -> false;
        };
    }

    public boolean pickup(Player player) {
        return player.getGameMode() == GameMode.CREATIVE || player.getInventory().addItemStack(getPickupItem());
    }

    protected abstract ItemStack getPickupItem();

    public ItemStack getPickupItemStackOrigin() {
        return this.getPickupItem();
    }

    protected void onHurt(LivingEntity entity) {
    }

    public SoundEvent getSound() {
        return soundEvent;
    }

    public void setSound(SoundEvent soundEvent) {
        this.soundEvent = soundEvent;
    }

    protected SoundEvent getDefaultSound() {
        return SoundEvent.ENTITY_ARROW_HIT;
    }

    @Override
    protected double getWaterInertia() {
        return 0.6;
    }

    public double getKnockback() {
        return knockback;
    }

    public void setKnockback(double knockback) {
        this.knockback = knockback;
    }

    public ItemStack getWeaponItem() {
        return this.weaponItem;
    }

    public void setWeaponItem(ItemStack weaponItem) {
        this.weaponItem = weaponItem;
    }

    public double getBaseDamage() {
        return baseDamage;
    }

    public void setBaseDamage(double baseDamage) {
        this.baseDamage = baseDamage;
    }

    public double getDamageBonus() {
        return this.damageBonus;
    }

    public void setDamageBonus(double damageBonus) {
        this.damageBonus = damageBonus;
    }

    public boolean isCritical() {
        return ((AbstractArrowMeta) getEntityMeta()).isCritical();
    }

    public void setCritical(boolean critical) {
        ((AbstractArrowMeta) getEntityMeta()).setCritical(critical);
    }

    public byte getPiercingLevel() {
        return ((AbstractArrowMeta) getEntityMeta()).getPiercingLevel();
    }

    public void setPiercingLevel(byte piercingLevel) {
        ((AbstractArrowMeta) getEntityMeta()).setPiercingLevel(piercingLevel);
    }

    public boolean isNoClip() {
        return ((AbstractArrowMeta) getEntityMeta()).isNoClip();
    }

    public void setNoClip(boolean noClip) {
        ((AbstractArrowMeta) getEntityMeta()).setNoClip(noClip);
        super.hasPhysics = !noClip;
        super.noClip = noClip;
    }

    public PickupMode getPickupMode() {
        return pickupMode;
    }

    public void setPickupMode(PickupMode pickupMode) {
        this.pickupMode = pickupMode;
    }

    public enum PickupMode {
        DISALLOWED,
        ALLOWED,
        CREATIVE_ONLY
    }

    protected void setFireTicks(LivingEntity entity, int fireTicks) {
        var adjustedFireTicks = this.enchantmentFeature.getFireDuration(entity, fireTicks);

        if (entity.getFireTicks() < adjustedFireTicks) {
            VanillaEnchantmentFeature.setScaledFireTicks(entity, adjustedFireTicks);
        }
    }

}
