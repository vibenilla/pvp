package io.github.togar2.pvp.feature.attack;

import io.github.togar2.pvp.enums.Tool;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.explosion.VanillaExplosionSupplier;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.fall.VanillaFallFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.EffectUtil;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.other.ArmorStandMeta;
import net.minestom.server.entity.metadata.animal.tameable.TameableAnimalMeta;
import net.minestom.server.item.enchant.EffectComponent;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.worldevent.WorldEvent;
import net.minestom.server.sound.SoundEvent;

/**
 * Vanilla implementation of {@link SmashAttackFeature}
 */
public final class VanillaSmashAttackFeature implements SmashAttackFeature {
    public static final DefinedFeature<VanillaSmashAttackFeature> DEFINED = new DefinedFeature<>(
            FeatureType.SMASH_ATTACK, VanillaSmashAttackFeature::new,
            FeatureType.FALL, FeatureType.ENCHANTMENT
    );

    private static final float SMASH_ATTACK_FALL_THRESHOLD = 1.5F;
    private static final float WIND_BURST_FALL_THRESHOLD = 1.5F;
    private static final float SMASH_ATTACK_HEAVY_THRESHOLD = 5.0F;
    private static final double SMASH_ATTACK_KNOCKBACK_RADIUS = 3.5;
    private static final float SMASH_ATTACK_KNOCKBACK_POWER = 0.7F;
    private static final float SMASH_ATTACK_VERTICAL_KNOCKBACK = 0.7F;
    private static final float[] WIND_BURST_POWER_BY_LEVEL = {1.2F, 1.75F, 2.2F};
    private static final float WIND_BURST_FALLBACK_BASE_POWER = 1.5F;
    private static final float WIND_BURST_FALLBACK_POWER_PER_LEVEL = 0.35F;
    private static final float WIND_BURST_RADIUS = 3.5F;
    private static final int SMASH_ATTACK_PARTICLE_COUNT = 750;

    private final FeatureConfiguration configuration;

    private FallFeature fallFeature;
    private EnchantmentFeature enchantmentFeature;

    public VanillaSmashAttackFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.fallFeature = this.configuration.get(FeatureType.FALL);
        this.enchantmentFeature = this.configuration.get(FeatureType.ENCHANTMENT);
    }

    @Override
    public boolean canSmashAttack(LivingEntity attacker) {
        var tool = Tool.fromMaterial(attacker.getItemInMainHand().material());
        if (tool == null || !tool.isMace()) return false;

        var fallDistance = this.fallFeature.getFallDistance(attacker);
        return fallDistance > SMASH_ATTACK_FALL_THRESHOLD && !attacker.isFlyingWithElytra();
    }

    @Override
    public float getDamageBonus(LivingEntity attacker, LivingEntity target) {
        if (!this.canSmashAttack(attacker)) return 0.0F;

        var fallDistance = this.fallFeature.getFallDistance(attacker);
        double damage;

        if (fallDistance <= 3.0) {
            damage = 4.0 * fallDistance;
        } else if (fallDistance <= 8.0) {
            damage = 12.0 + 2.0 * (fallDistance - 3.0);
        } else {
            damage = 22.0 + (fallDistance - 8.0);
        }

        var densityDamage = this.enchantmentFeature.modifyConditionalValue(
                attacker.getItemInMainHand(), EffectComponent.SMASH_DAMAGE_PER_FALLEN_BLOCK, 0.0F
        );
        damage += densityDamage * fallDistance;

        return (float) damage;
    }

    @Override
    public void applySmashAttack(LivingEntity attacker, LivingEntity target) {
        if (!this.canSmashAttack(attacker)) return;

        var ticksPerSecond = MinecraftServer.TICK_PER_SECOND;
        var fallDistance = this.fallFeature.getFallDistance(attacker);

        var velocity = attacker.getVelocity();
        attacker.setVelocity(new Vec(velocity.x(), 0.01F * ticksPerSecond, velocity.z()));
        this.fallFeature.setIgnoreFallDamageFromCurrentImpulse(attacker);

        if (attacker instanceof CombatPlayer combatPlayer) {
            combatPlayer.sendImmediateVelocityUpdate();
        }

        var heavySmash = fallDistance > SMASH_ATTACK_HEAVY_THRESHOLD;
        if (target.isOnGround() && attacker instanceof Player) {
            this.fallFeature.setExtraFallParticles(attacker, true);
        }

        if (!attacker.isSilent()) {
            var sound = !target.isOnGround() ? SoundEvent.ITEM_MACE_SMASH_AIR
                    : heavySmash ? SoundEvent.ITEM_MACE_SMASH_GROUND_HEAVY : SoundEvent.ITEM_MACE_SMASH_GROUND;
            ViewUtil.viewersAndSelf(attacker).playSound(Sound.sound(
                    sound, attacker instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE,
                    1.0F, 1.0F
            ), attacker);
        }

        this.applySmashKnockback(attacker, target, heavySmash);
        this.applyWindBurst(attacker);
        this.fallFeature.resetFallDistance(attacker);
    }

    @Override
    public void applyWindBurst(LivingEntity attacker) {
        var windBurstLevel = this.enchantmentFeature.getEquipmentLevel(attacker, Enchantment.WIND_BURST);
        if (windBurstLevel <= 0) return;
        if (attacker instanceof Player player && player.isFlying()) return;
        if (this.fallFeature.getFallDistance(attacker) < WIND_BURST_FALL_THRESHOLD) return;

        var instance = attacker.getInstance();

        if (instance == null) return;

        VanillaExplosionSupplier.windBurst(instance, null, attacker.getPosition(), WIND_BURST_RADIUS,
            this.getWindBurstPower(windBurstLevel), this.fallFeature);
    }

    private float getWindBurstPower(int windBurstLevel) {
        if (windBurstLevel <= WIND_BURST_POWER_BY_LEVEL.length) {
            return WIND_BURST_POWER_BY_LEVEL[windBurstLevel - 1];
        }

        return WIND_BURST_FALLBACK_BASE_POWER + WIND_BURST_FALLBACK_POWER_PER_LEVEL * (windBurstLevel - 1);
    }

    private void applySmashKnockback(LivingEntity attacker, LivingEntity target, boolean heavySmash) {
        var instance = attacker.getInstance();

        if (instance == null) return;

        var onPosition = VanillaFallFeature.getOnPos(target, target.getPreviousPosition(), target.getPosition(),
            target.isOnGround(), 1.0E-5F);
        EffectUtil.sendNearby(instance, WorldEvent.PARTICLES_SMASH_ATTACK, onPosition.blockX(), onPosition.blockY(),
                onPosition.blockZ(), SMASH_ATTACK_PARTICLE_COUNT, 64.0, false);

        for (var nearbyEntity : instance.getNearbyEntities(target.getPosition(), SMASH_ATTACK_KNOCKBACK_RADIUS)) {
            this.applySmashKnockbackToEntity(attacker, target, heavySmash, nearbyEntity);
        }
    }

    private void applySmashKnockbackToEntity(LivingEntity attacker, LivingEntity target, boolean heavySmash, Entity nearbyEntity) {
        if (nearbyEntity == attacker || nearbyEntity == target) return;
        if (!(nearbyEntity instanceof LivingEntity nearbyLiving)) return;
        if (attacker.getTeam() != null && attacker.getTeam() == nearbyLiving.getTeam()) return;
        if (nearbyEntity.getEntityMeta() instanceof TameableAnimalMeta animal && animal.isTamed()
            && target.getUuid().equals(animal.getOwner())) return;
        if (this.isMarkerArmorStand(nearbyEntity)) return;
        if (nearbyEntity instanceof Player nearbyPlayer && nearbyPlayer.getGameMode() == GameMode.SPECTATOR) return;
        if (nearbyEntity instanceof Player nearbyPlayer && nearbyPlayer.getGameMode() == GameMode.CREATIVE && nearbyPlayer.isFlying()) return;
        if (target.getPosition().distanceSquared(nearbyEntity.getPosition()) > SMASH_ATTACK_KNOCKBACK_RADIUS * SMASH_ATTACK_KNOCKBACK_RADIUS) return;

        var direction = nearbyEntity.getPosition().asVec().sub(target.getPosition().asVec());
        var directionLength = direction.length();

        var knockbackResistance = nearbyLiving.getAttributeValue(Attribute.KNOCKBACK_RESISTANCE);
        var knockbackPower = (SMASH_ATTACK_KNOCKBACK_RADIUS - directionLength)
                * SMASH_ATTACK_KNOCKBACK_POWER
                * (heavySmash ? 2 : 1)
                * (1.0 - knockbackResistance);

        if (knockbackPower <= 0) return;

        var knockbackVector = directionLength < 1.0E-4 ? Vec.ZERO : direction.normalize().mul(knockbackPower);
        var ticksPerSecond = MinecraftServer.TICK_PER_SECOND;
        var nearbyVelocity = nearbyLiving.getVelocity();
        nearbyLiving.setVelocity(new Vec(
                nearbyVelocity.x() + knockbackVector.x() * ticksPerSecond,
                nearbyVelocity.y() + SMASH_ATTACK_VERTICAL_KNOCKBACK * ticksPerSecond,
                nearbyVelocity.z() + knockbackVector.z() * ticksPerSecond
        ));

        if (nearbyLiving instanceof CombatPlayer combatPlayer) {
            combatPlayer.sendImmediateVelocityUpdate();
        }
    }

    private boolean isMarkerArmorStand(Entity entity) {
        return entity.getEntityType() == EntityType.ARMOR_STAND
                && entity.getEntityMeta() instanceof ArmorStandMeta armorStandMeta
                && armorStandMeta.isMarker();
    }
}
