package io.github.togar2.pvp.feature.block;

import java.util.concurrent.ThreadLocalRandom;

import io.github.togar2.pvp.events.DamageBlockEvent;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.cooldown.ItemCooldownFeature;
import io.github.togar2.pvp.feature.damage.VanillaDamageFeature;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.RegistryTags;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.metadata.LivingEntityMeta;
import net.minestom.server.entity.metadata.projectile.AbstractArrowMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.item.component.BlocksAttacks;
import org.jspecify.annotations.Nullable;

/**
 * Vanilla implementation of {@link BlockFeature}
 */
public class VanillaBlockFeature implements BlockFeature {
    private static final float BLOCK_KNOCKBACK = 0.5F;

    public static final DefinedFeature<VanillaBlockFeature> DEFINED = new DefinedFeature<>(
            FeatureType.BLOCK, VanillaBlockFeature::new,
            FeatureType.ITEM_DAMAGE, FeatureType.ITEM_COOLDOWN, FeatureType.VERSION
    );

    private final FeatureConfiguration configuration;

    private ItemDamageFeature itemDamageFeature;
    private ItemCooldownFeature itemCooldownFeature;
    private CombatVersion version;

    public VanillaBlockFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
        this.itemCooldownFeature = this.configuration.get(FeatureType.ITEM_COOLDOWN);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    protected boolean isPiercing(Damage damage) {
        var source = damage.getSource();
        if (source != null && source.getEntityMeta() instanceof AbstractArrowMeta) {
            return ((AbstractArrowMeta) source.getEntityMeta()).getPiercingLevel() > 0;
        }

        return false;
    }

    @Override
    public boolean isDamageBlocked(LivingEntity entity, Damage damage) {
        if (this.isPiercing(damage)) return false;
        if (!(entity.getEntityMeta() instanceof LivingEntityMeta meta) || !meta.isHandActive()) return false;

        var blockingStack = entity.getItemInHand(meta.getActiveHand());
        var blocksAttacks = blockingStack.get(DataComponents.BLOCKS_ATTACKS);
        if (blocksAttacks == null) return false;

        if (this.isBypassedBy(blocksAttacks, damage)) return false;

        if (entity instanceof Player blockingPlayer) {
            var blockDelayTicks = Math.round(blocksAttacks.blockDelaySeconds() * ServerProperties.SERVER_TICKS_PER_SECOND.get());

            if (blockDelayTicks > 0 && CombatRule.SHIELD_DELAY_COMPENSATION.on(blockingPlayer)) {
                var remaining = blocksAttacks.blockDelaySeconds() * 1000.0 - blockingPlayer.getLatency() * 0.5;
                blockDelayTicks = Math.clamp(Math.round(remaining / MinecraftServer.TICK_MS), 1, blockDelayTicks);
            }

            if (blockingPlayer.getCurrentItemUseTime() < blockDelayTicks) return false;
        }

        if (this.version.legacy()) return damage.getAmount() > 0.0F;

        var amount = damage.getAmount();

        if (amount <= 0.0F) {
            if (!VanillaDamageFeature.knocksBackWithoutDamage(damage)) return false;

            amount = 1.0F;
        }

        return this.resolveBlockedDamage(blocksAttacks, damage, amount, this.getBlockingAngle(entity, damage)) > 0.0F;
    }

    private boolean isBypassedBy(BlocksAttacks blocksAttacks, Damage damage) {
        var bypassedBy = blocksAttacks.bypassedBy();

        return bypassedBy != null && bypassedBy.contains(MinecraftServer.getDamageTypeRegistry(), damage.getType());
    }

    private float resolveBlockedDamage(BlocksAttacks blocksAttacks, Damage damage, float amount, double blockingAngle) {
        var damageTypeKey = damage.getType();
        var blocked = 0.0F;

        for (var reduction : blocksAttacks.damageReductions()) {
            if (blockingAngle > (float) (Math.PI / 180.0) * reduction.horizontalBlockingAngle()) continue;

            var typeFilter = reduction.type();

            if (typeFilter != null && !typeFilter.contains(MinecraftServer.getDamageTypeRegistry(), damageTypeKey)) continue;

            blocked += Math.clamp(reduction.base() + reduction.factor() * amount, 0.0F, amount);
        }

        return Math.clamp(blocked, 0.0F, amount);
    }

    private int computeShieldItemDamage(@Nullable BlocksAttacks blocksAttacks, float blockedDamage) {
        if (blockedDamage <= 0) return 0;

        var damageFunction = blocksAttacks == null ? BlocksAttacks.ItemDamageFunction.DEFAULT : blocksAttacks.itemDamage();
        if (blockedDamage < damageFunction.threshold()) return 0;

        return (int) Math.floor(damageFunction.base() + damageFunction.factor() * blockedDamage);
    }

    @Override
    public boolean applyBlock(LivingEntity entity, Damage damage) {
        var amount = Math.max(0.0F, damage.getAmount());
        var hand = ((LivingEntityMeta) entity.getEntityMeta()).getActiveHand();
        var blockingStack = entity.getItemInHand(hand);
        var blocksAttacks = blockingStack.get(DataComponents.BLOCKS_ATTACKS);

        var blockedDamage = amount;

        if (this.version.legacy()) {
            blockedDamage -= Math.max(0.0F, (amount + 1.0F) * 0.5F);
        } else if (blocksAttacks != null) {
            var blockingAngle = this.getBlockingAngle(entity, damage);
            blockedDamage = this.resolveBlockedDamage(blocksAttacks, damage, amount, blockingAngle);
        }

        var damageBlockEvent = new DamageBlockEvent(entity, amount, amount - blockedDamage, false);
        EventDispatcher.call(damageBlockEvent);

        if (damageBlockEvent.isCancelled()) return false;

        damage.setAmount(damageBlockEvent.getResultingDamage());
        blockedDamage = Math.max(0.0F, amount - damage.getAmount());

        var fullyBlocked = damage.getAmount() <= 0.0F;
        var shieldDamage = entity instanceof Player ? this.computeShieldItemDamage(blocksAttacks, blockedDamage) : 0;

        if (shieldDamage > 0) {
            this.itemDamageFeature.damageEquipment(
                    entity,
                    hand == PlayerHand.MAIN ?
                            EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND,
                    shieldDamage
            );

            if (entity.getItemInHand(hand).isAir()) {
                entity.refreshActiveHand(false, hand == PlayerHand.OFF, false);

                if (entity instanceof Player player) player.clearItemUse();
            }
        }

        var registry = MinecraftServer.getDamageTypeRegistry();
        var projectiles = registry.getTag(Key.key("minecraft:is_projectile"));

        if (blockedDamage > 0.0F && !RegistryTags.contains(projectiles, damage.getType())
                && damage.getSource() instanceof LivingEntity attacker) {
            this.takeShieldHit(entity, attacker, entity.getItemInHand(hand).get(DataComponents.BLOCKS_ATTACKS),
                fullyBlocked, damageBlockEvent.knockbackAttacker());
        }

        var bypassesCooldown = registry.getTag(Key.key("minecraft:bypasses_cooldown"));
        var canPlaySound = !VanillaDamageFeature.isInHurtWindow(entity)
            || RegistryTags.contains(bypassesCooldown, damage.getType());

        if (blocksAttacks != null && blocksAttacks.blockSound() != null && canPlaySound
                && !(fullyBlocked && CombatRule.SHIELD_STUNNING.on(entity))) {
            ViewUtil.viewersAndSelf(entity).playSound(Sound.sound(
                    blocksAttacks.blockSound(),
                    entity instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE,
                    1.0F, 0.8F + ThreadLocalRandom.current().nextFloat() * 0.4F
            ), entity);
        }

        return fullyBlocked;
    }

    private double getBlockingAngle(LivingEntity entity, Damage damage) {
        var origin = damage.getSourcePosition();

        if (origin == null) {
            var source = damage.getSource();

            if (source == null) return (float) Math.PI;

            origin = source.getPosition();
        }

        var position = entity.getPosition();
        var yaw = Math.toRadians(position.yaw());
        var entityRotation = new Vec(-Math.sin(yaw), 0.0, Math.cos(yaw));
        var direction = origin.asVec().sub(position.asVec()).withY(0.0);

        if (direction.lengthSquared() < 1.0E-8) return Math.PI / 2.0;

        var dotProduct = Math.clamp(direction.normalize().dot(entityRotation), -1.0, 1.0);

        return Math.acos(dotProduct);
    }

    protected void takeShieldHit(LivingEntity entity, LivingEntity attacker, @Nullable BlocksAttacks blocksAttacks,
                                 boolean fullyBlocked, boolean applyKnockback) {
        if (!fullyBlocked) {
            CombatPlayer.withoutVelocityUpdate(entity, () -> this.applyShieldKnockback(entity, attacker));
        }

        if (applyKnockback) {
            this.applyShieldKnockback(attacker, entity);
        }

        if (!(entity instanceof Player player) || blocksAttacks == null) {
            return;
        }

        if (attacker.getEntityMeta() instanceof LivingEntityMeta meta && meta.isHandActive() && meta.getActiveHand() == PlayerHand.OFF) return;

        var weapon = VanillaTridentFeature.attackWeapon(attacker).get(DataComponents.WEAPON);

        if (weapon != null && weapon.disableBlockingForSeconds() > 0.0F) {
            var disableScale = blocksAttacks.disableCooldownScale();
            var cooldownTicks = Math.round(weapon.disableBlockingForSeconds() * disableScale * ServerProperties.SERVER_TICKS_PER_SECOND.get());

            if (cooldownTicks > 0) {
                this.disableShield(player, blocksAttacks, cooldownTicks);
            }
        }
    }

    private void applyShieldKnockback(LivingEntity target, LivingEntity other) {
        var x = target.getPosition().x() - other.getPosition().x();
        var z = target.getPosition().z() - other.getPosition().z();
        var random = ThreadLocalRandom.current();

        while (x * x + z * z < 1.0E-5F) {
            x = (random.nextDouble() - random.nextDouble()) * 0.01;
            z = (random.nextDouble() - random.nextDouble()) * 0.01;
        }

        target.takeKnockback(BLOCK_KNOCKBACK, x, z);
    }

    protected void disableShield(Player player, @Nullable BlocksAttacks blocksAttacks, int cooldownTicks) {
        var hand = player.getPlayerMeta().getActiveHand();
        this.itemCooldownFeature.setCooldown(player, player.getItemInHand(hand), cooldownTicks);
        player.refreshActiveHand(false, hand == PlayerHand.OFF, false);
        player.clearItemUse();

        if (blocksAttacks != null && blocksAttacks.disableSound() != null) {
            ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
                    blocksAttacks.disableSound(), Sound.Source.PLAYER,
                    0.8F, 0.8F + ThreadLocalRandom.current().nextFloat() * 0.4F
            ), player);
        }

        if (CombatRule.SHIELD_RESYNC.on(player) || CombatRule.SHIELD_STUNNING.on(player)) {
            player.triggerStatus((byte) 9);
        }
    }
}
