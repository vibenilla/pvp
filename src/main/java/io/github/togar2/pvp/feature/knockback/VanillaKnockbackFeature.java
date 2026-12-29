package io.github.togar2.pvp.feature.knockback;

import io.github.togar2.pvp.events.EntityKnockbackEvent;
import io.github.togar2.pvp.entity.projectile.CustomEntityProjectile;
import io.github.togar2.pvp.entity.projectile.FireworkRocket;
import io.github.togar2.pvp.entity.projectile.ThrownPotion;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.damage.VanillaDamageFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.CombatVersion;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityProjectile;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.network.packet.server.play.HitAnimationPacket;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link KnockbackFeature}
 */
public class VanillaKnockbackFeature implements KnockbackFeature {
    public static final DefinedFeature<VanillaKnockbackFeature> DEFINED = new DefinedFeature<>(
            FeatureType.KNOCKBACK, VanillaKnockbackFeature::new,
            FeatureType.VERSION
    );

    private final FeatureConfiguration configuration;

    private CombatVersion version;

    public VanillaKnockbackFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    private static double hurtAngle(double x, double z) {
        var lengthSquared = x * x + z * z;

        if (Double.isNaN(lengthSquared)) return Double.NaN;

        var steep = Math.abs(z) > Math.abs(x);
        var estimate = Double.longBitsToDouble(6910469410427058090L - (Double.doubleToRawLongBits(lengthSquared) >> 1));
        var inverseLength = estimate * (1.5 - 0.5 * lengthSquared * estimate * estimate);
        var majorAxis = Math.abs(steep ? z : x) * inverseLength;
        var minorAxis = Math.abs(steep ? x : z) * inverseLength;
        var sine = Math.rint(minorAxis * 256.0) / 256.0;
        var angle = Math.asin(sine);
        var difference = minorAxis * Math.cos(angle) - majorAxis * sine;
        angle += (6.0 + difference * difference) * difference * (1.0 / 6.0);

        if (steep) angle = Math.PI / 2.0 - angle;

        if (x < 0.0) angle = Math.PI - angle;

        return z < 0.0 ? -angle : angle;
    }

    @Override
    public void initDependencies() {
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    @Override
    public boolean applyDamageKnockback(Damage damage, LivingEntity target) {
        return this.applyDamageKnockback(damage, target, false);
    }

    @Override
    public boolean applyDamageKnockback(Damage damage, LivingEntity target, boolean blocked) {
        var attacker = damage.getAttacker();
        var source = damage.getSource();

        var direction = Vec.ZERO;

        if (source instanceof CustomEntityProjectile || source instanceof EntityProjectile) {
            direction = source instanceof FireworkRocket || source instanceof ThrownPotion || source.getEntityType() == EntityType.FIREWORK_ROCKET
                    || source.getEntityType() == EntityType.SPLASH_POTION || source.getEntityType() == EntityType.LINGERING_POTION
                    ? source.getPosition().asVec().sub(target.getPosition())
                    : source.getVelocity().div(-MinecraftServer.TICK_PER_SECOND);
        } else {
            var origin = damage.getSourcePosition();

            if (origin == null && source != null) origin = source.getPosition();
            if (origin != null) direction = origin.asVec().sub(target.getPosition());
        }

        return this.applyKnockback(
                target, attacker != null ? attacker : source, source,
                blocked ? EntityKnockbackEvent.KnockbackType.BLOCKED_DAMAGE : EntityKnockbackEvent.KnockbackType.DAMAGE, 0,
                direction.x(), direction.z(), this.version.legacy()
        );
    }

    @Override
    public boolean applyAttackKnockback(LivingEntity attacker, LivingEntity target, double knockback) {
        return this.applyAttackKnockback(attacker, (Entity) target, knockback);
    }

    @Override
    public boolean applyAttackKnockback(LivingEntity attacker, Entity target, double knockback) {
        if (knockback <= 0.0) return false;
        if (!(attacker instanceof Player) && !(target instanceof LivingEntity)) return false;

        if (this.version.legacy() && attacker instanceof CombatPlayer custom)
            custom.afterSprintAttack();

        var dx = Math.sin(Math.toRadians(attacker.getPosition().yaw()));
        var dz = -Math.cos(Math.toRadians(attacker.getPosition().yaw()));

        var applied = target instanceof LivingEntity living
                ? this.applyKnockback(living, attacker, attacker, EntityKnockbackEvent.KnockbackType.ATTACK,
                        knockback, dx, dz, this.version.legacy())
                : this.push(attacker, target, knockback, dx, dz);

        if (attacker instanceof CombatPlayer custom) {
            if (this.version.modern()) custom.afterSprintAttack();
        } else {
            attacker.setVelocity(attacker.getVelocity().mul(0.6, 1.0, 0.6));
        }

        if (attacker instanceof Player) attacker.setSprinting(false);

        return applied;
    }

    private boolean push(LivingEntity attacker, Entity target, double strength, double x, double z) {
        var event = new EntityKnockbackEvent(target, attacker, EntityKnockbackEvent.KnockbackType.ATTACK,
                EntityKnockbackEvent.AnimationType.FIXED);
        EventDispatcher.call(event);

        if (event.isCancelled()) return false;

        var horizontal = strength * (this.version.legacy() ? event.getSettings().extraHorizontal() : MinecraftServer.TICK_PER_SECOND);
        VehicleKnockback.setVelocity(target, VehicleKnockback.velocity(target).add(-x * horizontal, event.getSettings().extraVertical(), -z * horizontal));
        return true;
    }

    @Override
    public boolean applySweepingKnockback(LivingEntity attacker, LivingEntity target) {
        var dx = Math.sin(Math.toRadians(attacker.getPosition().yaw()));
        var dz = -Math.cos(Math.toRadians(attacker.getPosition().yaw()));

        return this.applyKnockback(target, attacker, null, EntityKnockbackEvent.KnockbackType.SWEEPING,
                0.0, dx, dz, this.version.legacy());
    }

    public record KnockbackValues(
            Vec horizontalModifier,
            double vertical, double verticalLimit,
            EntityKnockbackEvent.AnimationType animationType
    ) {}

    protected @Nullable KnockbackValues prepareKnockback(LivingEntity target, @Nullable Entity attacker, @Nullable Entity source,
                                                         EntityKnockbackEvent.KnockbackType type, double extraKnockback,
                                                         double dx, double dz, boolean legacy) {
        var animationType = legacy
                ? EntityKnockbackEvent.AnimationType.FIXED
                : type == EntityKnockbackEvent.KnockbackType.DAMAGE
                        ? EntityKnockbackEvent.AnimationType.DIRECTIONAL
                        : EntityKnockbackEvent.AnimationType.FIXED;
        var settings = KnockbackSettings.DEFAULT;
        var cause = source != null ? source : attacker;

        if (cause != null) {
            var knockbackEvent = new EntityKnockbackEvent(target, cause, type, animationType);
            EventDispatcher.call(knockbackEvent);

            if (knockbackEvent.isCancelled()) return null;

            settings = knockbackEvent.getSettings();
            animationType = knockbackEvent.getAnimationType();
        }

        var resistance = target.getAttributeValue(Attribute.KNOCKBACK_RESISTANCE);
        var horizontal = settings.horizontal();
        var vertical = settings.vertical();

        if (extraKnockback <= 0.0) {
            if (!legacy && settings == KnockbackSettings.DEFAULT) {
                horizontal = (double) 0.4F * MinecraftServer.TICK_PER_SECOND;
                vertical = horizontal;
            }
        } else if (legacy) {
            horizontal = settings.extraHorizontal() * extraKnockback;
            vertical = settings.extraVertical() * extraKnockback;
        } else {
            horizontal = extraKnockback * MinecraftServer.TICK_PER_SECOND;
            vertical = horizontal;
        }

        horizontal *= 1.0 - resistance;
        vertical *= 1.0 - resistance;

        if (horizontal <= 0.0 && vertical <= 0.0) {
            return new KnockbackValues(Vec.ZERO, 0.0, settings.verticalLimit(), animationType);
        }

        var random = ThreadLocalRandom.current();

        while (dx * dx + dz * dz < 1.0E-5F) {
            dx = (random.nextDouble() - random.nextDouble()) * 0.01;
            dz = (random.nextDouble() - random.nextDouble()) * 0.01;
        }

        var horizontalModifier = new Vec(dx, dz).normalize().mul(horizontal);
        return new KnockbackValues(horizontalModifier, vertical, settings.verticalLimit(), animationType);
    }

    protected boolean applyKnockback(LivingEntity target, @Nullable Entity attacker, @Nullable Entity source,
                                     EntityKnockbackEvent.KnockbackType type, double extraKnockback,
                                     double dx, double dz, boolean legacy) {
        var values = this.prepareKnockback(target, attacker, source, type, extraKnockback, dx, dz, legacy);

        if (values == null) return false;

        var velocity = VehicleKnockback.velocity(target);
        var resisted = values.horizontalModifier().isZero() && values.vertical() == 0.0;

        if (resisted) {
            if (type == EntityKnockbackEvent.KnockbackType.DAMAGE || type == EntityKnockbackEvent.KnockbackType.BLOCKED_DAMAGE) {
                VehicleKnockback.setVelocity(target, velocity);
            }
        } else if (legacy && type == EntityKnockbackEvent.KnockbackType.ATTACK) {
            VehicleKnockback.setVelocity(target, velocity.add(
                    -values.horizontalModifier().x(),
                    values.vertical(),
                    -values.horizontalModifier().z()
            ));
        } else {
            var result = new Vec(
                    velocity.x() / 2 - values.horizontalModifier().x(),
                    this.verticalVelocity(target, velocity.y(), values),
                    velocity.z() / 2 - values.horizontalModifier().z()
            );

            if (type == EntityKnockbackEvent.KnockbackType.SWEEPING && !VanillaDamageFeature.markedHurt(target)) {
                CombatPlayer.withoutVelocityUpdate(target, () -> target.setVelocity(result));
            } else {
                VehicleKnockback.setVelocity(target, result);
            }
        }

        if (values.animationType() == EntityKnockbackEvent.AnimationType.DIRECTIONAL) {
            if (target instanceof Player player) {
                this.sendDirectionalEvent(player, dx, dz);
            }
        }

        return !resisted;
    }

    protected double verticalVelocity(LivingEntity target, double velocity, KnockbackValues values) {
        return target.isOnGround() ? Math.min(values.verticalLimit(), velocity / 2.0 + values.vertical()) : velocity;
    }

    protected void sendDirectionalEvent(Player player, double x, double z) {
        var direction = (float) (hurtAngle(x, z) * 180.0F / (float) Math.PI - player.getPosition().yaw());
        player.sendPacket(new HitAnimationPacket(player.getEntityId(), direction));
    }
}
