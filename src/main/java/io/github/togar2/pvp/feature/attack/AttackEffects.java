package io.github.togar2.pvp.feature.attack;

import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.entity.projectile.WindCharge;
import io.github.togar2.pvp.feature.damage.VanillaDamageFeature;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.enchantment.VanillaEnchantmentFeature;
import io.github.togar2.pvp.feature.knockback.KnockbackFeature;
import io.github.togar2.pvp.feature.knockback.VehicleKnockback;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.AttackRange;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.utils.PacketSendingUtils;

final class AttackEffects {
    private AttackEffects() {
    }

    static AttackRange getRange(Player player, ItemStack weapon) {
        var range = weapon.get(DataComponents.ATTACK_RANGE);

        if (range != null) return range;

        var reach = (float) player.getAttributeValue(Attribute.ENTITY_INTERACTION_RANGE);
        return new AttackRange(0.0F, reach, 0.0F, reach, 0.0F, 1.0F);
    }

    static boolean deflect(LivingEntity attacker, Entity target, boolean playSound) {
        if (!(target instanceof WindCharge charge) || !charge.deflect(attacker)) return false;

        if (playSound) {
            ViewUtil.viewersAndSelf(attacker).playSound(Sound.sound(
                SoundEvent.ENTITY_PLAYER_ATTACK_NODAMAGE, Sound.Source.PLAYER, 1.0F, 1.0F
            ), attacker);
        }

        return true;
    }

    static boolean hit(KnockbackFeature feature, LivingEntity attacker, Entity target, Damage damage, double strength) {
        var beforeHit = target.getVelocity();

        try (var vehicle = attacker instanceof Player ? VehicleKnockback.begin(target) : null) {
            if (!damage(target, damage)) return false;

            knockback(feature, attacker, target, strength, beforeHit, true);

            if (vehicle != null && (!(target instanceof LivingEntity living) || VanillaDamageFeature.markedHurt(living))) {
                vehicle.send();
            }

            return true;
        }
    }

    static boolean damage(Entity target, Damage damage) {
        if (target instanceof LivingEntity living) return living.damage(damage);

        return target instanceof DamageableEntity damageable && damageable.damage(damage);
    }

    static void knockback(KnockbackFeature feature, LivingEntity attacker, Entity target, double strength,
                          Vec beforeHit, boolean damaged) {
        if (!(target instanceof LivingEntity living)) {
            feature.applyAttackKnockback(attacker, target, strength);
            return;
        }

        if (damaged && VanillaDamageFeature.markedHurt(living)) {
            feature.applyAttackKnockback(attacker, living, strength);

            if (living instanceof CombatPlayer player) {
                player.sendAttackKnockback(beforeHit);
            }
        } else {
            CombatPlayer.withoutVelocityUpdate(living, () -> feature.applyAttackKnockback(attacker, living, strength));
        }
    }

    static void ignite(EnchantmentFeature feature, LivingEntity target, int fireAspect) {
        if (fireAspect <= 0) return;

        var fireTicks = feature.getFireDuration(target, fireAspect * 4 * ServerProperties.SERVER_TICKS_PER_SECOND.get());

        if (target.getFireTicks() < fireTicks) {
            VanillaEnchantmentFeature.setScaledFireTicks(target, fireTicks);
        }
    }

    static void showDamage(LivingEntity attacker, Entity target, float previousHealth, double previousHeight) {
        if (!(attacker instanceof Player) || !(target instanceof LivingEntity living)) return;

        var damage = previousHealth - living.getHealth();
        var instance = attacker.getInstance();

        if (instance == null || !(damage > 2.0F)) return;

        var height = living.isDead() ? previousHeight : living.getBoundingBox().height();
        var position = living.getPosition().add(0.0, height * 0.5, 0.0);
        var packet = new ParticlePacket(
            Particle.DAMAGE_INDICATOR, false, false,
            position.x(), position.y(), position.z(),
            0.1F, 0.0F, 0.1F, 0.2F, (int) (damage * 0.5)
        );
        PacketSendingUtils.sendGroupedPacket(instance.getPlayers(), packet, player -> player.getInstance() == instance
                && player.getPosition().asBlockVec().add(0.5).distanceSquared(position) < 32.0 * 32.0);
    }
}
