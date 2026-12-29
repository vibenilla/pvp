package io.github.togar2.pvp.feature.attack;

import io.github.togar2.pvp.events.FinalAttackEvent;
import io.github.togar2.pvp.events.PrepareAttackEvent;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.cooldown.AttackCooldownFeature;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.enchantment.VanillaEnchantmentFeature;
import io.github.togar2.pvp.feature.food.ExhaustionFeature;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import io.github.togar2.pvp.feature.knockback.KnockbackFeature;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.ExperienceOrb;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.network.packet.server.play.EntityAnimationPacket;
import net.minestom.server.sound.SoundEvent;
import org.jspecify.annotations.Nullable;

/**
 * Vanilla implementation of {@link AttackFeature}
 * <p>
 * Listens on {@link EntityAttackEvent}
 */
public class VanillaAttackFeature implements AttackFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaAttackFeature> DEFINED = new DefinedFeature<>(
        FeatureType.ATTACK, VanillaAttackFeature::new,
        FeatureType.ATTACK_COOLDOWN, FeatureType.EXHAUSTION, FeatureType.ITEM_DAMAGE,
        FeatureType.ENCHANTMENT, FeatureType.CRITICAL, FeatureType.SWEEPING, FeatureType.KNOCKBACK,
        FeatureType.SMASH_ATTACK, FeatureType.VERSION
    );

    private static final double ATTACK_RANGE_MARGIN = 3.0;
    private static final double ATTACK_CHARGE_TOLERANCE_TICKS = 5.0;

    private final FeatureConfiguration configuration;

    private AttackCooldownFeature cooldownFeature;
    private ExhaustionFeature exhaustionFeature;
    private ItemDamageFeature itemDamageFeature;
    private EnchantmentFeature enchantmentFeature;

    private CriticalFeature criticalFeature;
    private SweepingFeature sweepingFeature;
    private KnockbackFeature knockbackFeature;
    private SmashAttackFeature smashAttackFeature;

    private CombatVersion version;

    public VanillaAttackFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.cooldownFeature = this.configuration.get(FeatureType.ATTACK_COOLDOWN);
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
        this.enchantmentFeature = this.configuration.get(FeatureType.ENCHANTMENT);
        this.criticalFeature = this.configuration.get(FeatureType.CRITICAL);
        this.sweepingFeature = this.configuration.get(FeatureType.SWEEPING);
        this.knockbackFeature = this.configuration.get(FeatureType.KNOCKBACK);
        this.smashAttackFeature = this.configuration.get(FeatureType.SMASH_ATTACK);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player && player.getGameMode() != GameMode.SPECTATOR && !player.isDead()) {
                var mainHand = player.getItemInMainHand();
                if (mainHand.has(DataComponents.PIERCING_WEAPON)) return;
                if (this.cooldownFeature.cannotAttackWith(player, mainHand, ATTACK_CHARGE_TOLERANCE_TICKS)) return;

                var target = event.getTarget();
                var range = AttackEffects.getRange(player, mainHand);
                var eyePosition = player.getPosition().add(0.0, player.getEyeHeight(), 0.0);
                var distance = Math.sqrt(this.distanceSquaredToBox(eyePosition, target.getBoundingBox(), target.getPosition()));

                if (distance >= range.effectiveMinReach(player) - range.hitboxMargin() - ATTACK_RANGE_MARGIN
                        && distance <= range.effectiveMaxReach(player) + range.hitboxMargin() + ATTACK_RANGE_MARGIN) {
                    this.performAttack(player, target);
                }
            }
        });
    }

    private double distanceSquaredToBox(Point point, BoundingBox boundingBox, Point position) {
        var minX = position.x() + boundingBox.minX();
        var maxX = position.x() + boundingBox.maxX();
        var minY = position.y() + boundingBox.minY();
        var maxY = position.y() + boundingBox.maxY();
        var minZ = position.z() + boundingBox.minZ();
        var maxZ = position.z() + boundingBox.maxZ();
        var distanceX = point.x() < minX ? minX - point.x() : Math.max(point.x() - maxX, 0.0);
        var distanceY = point.y() < minY ? minY - point.y() : Math.max(point.y() - maxY, 0.0);
        var distanceZ = point.z() < minZ ? minZ - point.z() : Math.max(point.z() - maxZ, 0.0);

        return distanceX * distanceX + distanceY * distanceY + distanceZ * distanceZ;
    }

    @Override
    public boolean performAttack(LivingEntity attacker, Entity target) {
        if (target == attacker || target.isRemoved() || target instanceof ExperienceOrb || target instanceof ItemEntity) return false;

        if (attacker instanceof Player && target.getEntityMeta() instanceof InteractionMeta interaction && !interaction.getResponse()) return false;

        var prepareAttackEvent = new PrepareAttackEvent(attacker, target);
        EventDispatcher.call(prepareAttackEvent);

        if (prepareAttackEvent.isCancelled()) return false;

        var spinning = VanillaTridentFeature.isSpinning(attacker);
        var attackingItem = VanillaTridentFeature.attackWeapon(attacker);
        var slot = spinning && Boolean.TRUE.equals(attacker.getTag(VanillaTridentFeature.RIPTIDE_OFF_HAND))
                ? EquipmentSlot.OFF_HAND : EquipmentSlot.MAIN_HAND;
        var attack = this.prepareAttack(attacker, target);

        if (attack == null) return false;

        if (AttackEffects.deflect(attacker, target, attack.sounds() && attack.playSoundsOnFail())) return true;

        if (attack.baseDamage() <= 0.0F && !attack.magical()) return false;

        if (attack.sounds() && attack.sprint()) {
            ViewUtil.viewersAndSelf(attacker).playSound(Sound.sound(
                SoundEvent.ENTITY_PLAYER_ATTACK_KNOCKBACK, Sound.Source.PLAYER, 1.0F, 1.0F
            ), attacker);
        }

        var smashAttack = !spinning && target instanceof LivingEntity
                && this.smashAttackFeature.canSmashAttack(attacker);

        var originalHealth = target instanceof LivingEntity living ? living.getHealth() : 0.0F;
        var originalHeight = target.getBoundingBox().height();
        var damageType = attackingItem.get(DataComponents.DAMAGE_TYPE, smashAttack ? DamageType.MACE_SMASH
            : attacker instanceof Player ? DamageType.PLAYER_ATTACK : DamageType.MOB_ATTACK);
        var damageSucceeded = AttackEffects.hit(this.knockbackFeature, attacker, target,
                new Damage(damageType, attacker, attacker, null, attack.damage()), attack.knockback());

        if (!damageSucceeded) {
            if (attack.sounds() && attack.playSoundsOnFail()) {
                ViewUtil.viewersAndSelf(attacker).playSound(Sound.sound(
                    SoundEvent.ENTITY_PLAYER_ATTACK_NODAMAGE, Sound.Source.PLAYER,
                    1.0F, 1.0F
                ), attacker);
            }
            return false;
        }

        if (attack.sweeping()) {
            if (attack.sounds()) {
                ViewUtil.viewersAndSelf(attacker).playSound(Sound.sound(
                    SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, Sound.Source.PLAYER, 1.0F, 1.0F
                ), attacker);
            }

            var affected = this.sweepingFeature.applySweeping(attacker, target, attack.baseDamage(), attack.cooldownProgress());

            for (var secondary : affected) {
                this.applyEnchantments(attacker, secondary, attack, attackingItem);
            }
        }

        this.playAttackSounds(attacker, attack);

        if (attack.critical()) attacker.sendPacketToViewersAndSelf(new EntityAnimationPacket(
            target.getEntityId(),
            EntityAnimationPacket.Animation.CRITICAL_EFFECT
        ));
        if (attack.magical()) attacker.sendPacketToViewersAndSelf(new EntityAnimationPacket(
            target.getEntityId(),
            EntityAnimationPacket.Animation.MAGICAL_CRITICAL_EFFECT
        ));

        if (smashAttack && target instanceof LivingEntity living) {
            this.smashAttackFeature.applySmashAttack(attacker, living);
        } else if (!spinning) {
            this.smashAttackFeature.applyWindBurst(attacker);
        }

        if (target instanceof LivingEntity living) {
            this.applyEnchantments(attacker, living, attack, attackingItem);
            var weapon = attackingItem.get(DataComponents.WEAPON);

            if (weapon != null && attacker.getEquipment(slot).equals(attackingItem)) {
                this.itemDamageFeature.damageEquipment(attacker, slot, weapon.itemDamagePerAttack());
            }

            AttackEffects.showDamage(attacker, living, originalHealth, originalHeight);
        } else {
            this.enchantmentFeature.onTargetDamaged(attacker, target, attackingItem);
        }

        if (attacker instanceof Player player)
            this.exhaustionFeature.addAttackExhaustion(player);

        return true;
    }

    private void applyEnchantments(LivingEntity attacker, LivingEntity target, AttackValues.Final attack, ItemStack weapon) {
        this.enchantmentFeature.onUserDamaged(target, attacker);
        this.enchantmentFeature.onTargetDamaged(attacker, target, weapon);

        if (attack.fireAspect() <= 0) return;

        var fireTicks = attack.fireAspect() * 4 * ServerProperties.SERVER_TICKS_PER_SECOND.get();
        var adjustedFireTicks = this.enchantmentFeature.getFireDuration(target, fireTicks);

        if (target.getFireTicks() < adjustedFireTicks) {
            VanillaEnchantmentFeature.setScaledFireTicks(target, adjustedFireTicks);
        }
    }

    private void playAttackSounds(LivingEntity attacker, AttackValues.Final attack) {
        if (!attack.sounds()) return;

        var audience = ViewUtil.viewersAndSelf(attacker);

        if (attack.critical()) audience.playSound(Sound.sound(
                SoundEvent.ENTITY_PLAYER_ATTACK_CRIT, Sound.Source.PLAYER,
                1.0F, 1.0F
        ), attacker);

        if (!attack.critical() && !attack.sweeping()) audience.playSound(Sound.sound(
                attack.strong() ?
                        SoundEvent.ENTITY_PLAYER_ATTACK_STRONG :
                        SoundEvent.ENTITY_PLAYER_ATTACK_WEAK,
                Sound.Source.PLAYER, 1.0F, 1.0F
        ), attacker);
    }

    protected AttackValues.@Nullable Final prepareAttack(LivingEntity attacker, Entity target) {
        var spinning = VanillaTridentFeature.isSpinning(attacker);
        var weapon = VanillaTridentFeature.attackWeapon(attacker);
        var damage = spinning ? VanillaTridentFeature.RIPTIDE_SPIN_ATTACK_DAMAGE : (float) attacker.getAttributeValue(Attribute.ATTACK_DAMAGE);
        var magicalDamage = this.enchantmentFeature.getAttackDamage(weapon, target);

        var cooldownProgress = 1.0;
        if (attacker instanceof Player player) {
            cooldownProgress = this.cooldownFeature.getAttackCooldownProgress(player);
            this.cooldownFeature.resetCooldownProgress(player);
        }

        var strength = (float) cooldownProgress;
        damage *= 0.2F + strength * strength * 0.8F;
        magicalDamage *= strength;

        if (!spinning && target instanceof LivingEntity livingTarget) {
            damage += this.smashAttackFeature.getDamageBonus(attacker, livingTarget);
        }

        var strongAttack = strength > 0.9F;
        var sprintAttack = attacker.isSprinting() && strongAttack;
        var knockback = this.enchantmentFeature.getKnockback(attacker, weapon);
        var fireAspect = spinning && this.enchantmentFeature != EnchantmentFeature.NO_OP
                ? weapon.get(DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY).level(Enchantment.FIRE_ASPECT)
                : this.enchantmentFeature.getFireAspect(attacker);

        var preCritical = new AttackValues.PreCritical(
            damage, magicalDamage, cooldownProgress,
            strongAttack, sprintAttack, knockback, fireAspect
        );
        var preSweeping = preCritical.withCritical(
                target instanceof LivingEntity && this.criticalFeature.shouldCrit(attacker, preCritical)
        );
        var preSounds = preSweeping.withSweeping(this.sweepingFeature.shouldSweep(attacker, preSweeping));

        var critical = preSounds.critical();
        var sweeping = preSounds.sweeping();

        var sounds = this.version.modern();

        var finalAttackEvent = new FinalAttackEvent(
            attacker, target, sprintAttack, critical, sweeping, damage,
            magicalDamage, sounds, sounds
        );
        EventDispatcher.call(finalAttackEvent);
        if (finalAttackEvent.isCancelled()) return null;

        sprintAttack = finalAttackEvent.isSprint();
        critical = finalAttackEvent.isCritical();
        sweeping = finalAttackEvent.isSweeping();
        damage = finalAttackEvent.getBaseDamage();
        magicalDamage = finalAttackEvent.getEnchantsExtraDamage();

        if (critical) damage = this.criticalFeature.applyToDamage(damage);
        var baseDamage = damage;
        damage += magicalDamage;

        if (sprintAttack) knockback += this.version.legacy() ? 1.0 : 0.5;

        return new AttackValues.Final(
            damage, baseDamage, cooldownProgress, strongAttack, sprintAttack, knockback, critical,
            magicalDamage > 0, fireAspect, sweeping,
            finalAttackEvent.hasAttackSounds(),
            finalAttackEvent.playSoundsOnFail()
        );
    }
}
