package io.github.togar2.pvp.feature.explosion;

import io.github.togar2.pvp.entity.CombatExperienceOrb;
import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.entity.projectile.AbstractArrow;
import io.github.togar2.pvp.entity.projectile.CustomEntityProjectile;
import io.github.togar2.pvp.events.ExplosionEvent;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.state.VanillaPlayerStateFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.CollisionUtil;
import io.github.togar2.pvp.utils.EntityUtil;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.other.ArmorStandMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.instance.Explosion;
import net.minestom.server.instance.ExplosionSupplier;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.EntityImpulsePacket;
import net.minestom.server.network.packet.server.play.ExplosionPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.utils.WeightedList;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class VanillaExplosionSupplier implements ExplosionSupplier {
    private static final WeightedList<ExplosionPacket.BlockParticleInfo> PARTICLES = WeightedList.of(
        new WeightedList.Entry<>(new ExplosionPacket.BlockParticleInfo(Particle.POOF, 0.5F, 1.0F), 1),
        new WeightedList.Entry<>(new ExplosionPacket.BlockParticleInfo(Particle.SMOKE, 1.0F, 1.0F), 1)
    );

    private final ExplosionFeature feature;
    private final EnchantmentFeature enchantments;
    private final FallFeature fall;
    private volatile @Nullable ExplosionLootProvider lootProvider;

    VanillaExplosionSupplier(ExplosionFeature feature, EnchantmentFeature enchantments, FallFeature fall) {
        this.feature = feature;
        this.enchantments = enchantments;
        this.fall = fall;
    }

    public static void windBurst(Instance instance, @Nullable Entity source, Point center, float radius,
        float multiplier, FallFeature fall) {
        var positions = ExplosionBlocks.collect(instance, center, radius, true, false, false);
        var entities = targets(instance, source, center, radius);

        for (var entity : entities) {
            impact(entity, center, radius, multiplier, source, null, EnchantmentFeature.NO_OP, fall);
        }

        Collections.shuffle(positions, ThreadLocalRandom.current());

        for (var position : positions) {
            WindTrigger.activate(instance, position);
        }

        var particle = radius < 2.0F ? Particle.GUST_EMITTER_SMALL : Particle.GUST_EMITTER_LARGE;
        var sound = source instanceof LivingEntity ? SoundEvent.ENTITY_BREEZE_WIND_BURST : SoundEvent.ENTITY_WIND_CHARGE_WIND_BURST;
        send(instance, center, radius, positions.size(), particle, sound, WeightedList.of(), source);
    }

    public static double getExposure(Point center, Entity entity) {
        var box = entity.getBoundingBox();
        var position = entity.getPosition();
        var offset = entity.getEntityType() == EntityType.WIND_CHARGE || entity.getEntityType() == EntityType.BREEZE_WIND_CHARGE ? -0.15F : 0.0;
        var minimum = position.add(box.minX(), box.minY() + offset, box.minZ());
        var size = position.add(box.maxX(), box.maxY() + offset, box.maxZ()).sub(minimum);
        var xStep = 1.0 / (size.x() * 2.0 + 1.0);
        var yStep = 1.0 / (size.y() * 2.0 + 1.0);
        var zStep = 1.0 / (size.z() * 2.0 + 1.0);

        if (xStep < 0.0 || yStep < 0.0 || zStep < 0.0) return 0.0;

        var xOffset = (1.0 - Math.floor(1.0 / xStep) * xStep) / 2.0;
        var zOffset = (1.0 - Math.floor(1.0 / zStep) * zStep) / 2.0;
        var ray = new ExposureRay(entity, center);
        var visible = 0;
        var total = 0;

        for (var x = 0.0; x <= 1.0; x += xStep) {
            for (var y = 0.0; y <= 1.0; y += yStep) {
                for (var z = 0.0; z <= 1.0; z += zStep) {
                    var sample = new Vec(minimum.x() + x * size.x() + xOffset, minimum.y() + y * size.y(),
                        minimum.z() + z * size.z() + zOffset);
                    total++;

                    if (ray.visible(sample)) visible++;
                }
            }
        }

        return (float) visible / total;
    }

    public static boolean noBlocking(Instance instance, Point start, Point end) {
        return CollisionUtil.hasLineOfSight(instance, start, end);
    }

    private static List<Entity> targets(Instance instance, @Nullable Entity source, Point center, float radius) {
        if (radius < 1.0E-5F) return new ArrayList<>();

        var extent = radius * 2.0F + 1.0;
        var minimum = center.asVec().sub(extent).apply(Vec.Operator.FLOOR);
        var maximum = center.asVec().add(extent).apply(Vec.Operator.FLOOR);
        return EntityUtil.intersecting(instance, new BoundingBox(minimum, maximum), source);
    }

    private static void impact(Entity entity, Point center, float radius, float multiplier, @Nullable Entity source,
        @Nullable Damage damage, EnchantmentFeature enchantments, FallFeature fall) {
        if (entity.isRemoved() || radius < 1.0E-5F) return;

        var diameter = radius * 2.0F;
        var position = entity.getPosition();
        var fraction = position.distance(center) / diameter;

        if (fraction > 1.0) return;

        var type = entity.getEntityType();
        var fromWind = source != null && (source.getEntityType() == EntityType.WIND_CHARGE
            || source.getEntityType() == EntityType.BREEZE_WIND_CHARGE);

        if (type == EntityType.WARDEN && (entity.getPose() == EntityPose.DIGGING || entity.getPose() == EntityPose.EMERGING)) return;
        if (type == EntityType.ARMOR_STAND && (fromWind || entity.isInvisible())) return;
        if (fromWind && (entity instanceof ItemEntity || type == EntityType.PAINTING
            || type == EntityType.ITEM_FRAME || type == EntityType.GLOW_ITEM_FRAME || type == EntityType.LEASH_KNOT)) return;

        var wind = type == EntityType.WIND_CHARGE || type == EntityType.BREEZE_WIND_CHARGE;
        var origin = type == EntityType.TNT ? position : position.add(0.0, entity.getEyeHeight(), 0.0);
        var direction = origin.asVec().sub(center);
        var exposure = (1.0 - fraction) * getExposure(center, entity);

        var team = source instanceof LivingEntity livingSource ? livingSource.getTeam() : null;

        if (damage != null && (team == null || team.isAllowFriendlyFire()
            || !(entity instanceof LivingEntity teammate) || teammate.getTeam() != team)) {
            var amount = (float) ((exposure * exposure + exposure) / 2.0 * 7.0 * diameter + 1.0);
            var hit = new Damage(damage.getType(), damage.getSource(), damage.getAttacker(), damage.getSourcePosition(), amount);

            if (entity instanceof LivingEntity living) {
                living.damage(hit);
            } else if (entity instanceof DamageableEntity damageable) {
                damageable.damage(hit);
            } else if (entity instanceof CombatExperienceOrb orb) {
                orb.damage(hit);
            } else if (entity instanceof ItemEntity item) {
                ExplosionItems.hurt(item, hit);
            }

            if (entity.isRemoved()) return;
        }

        if (entity instanceof Player player) {
            if (source != null && source.getEntityType() == EntityType.WIND_CHARGE) {
                fall.setIgnoreFallDamageFromCurrentImpulse(player, position.y());
            } else {
                fall.resetPostImpulseGraceTime(player);
            }

            if (player.getGameMode() == GameMode.SPECTATOR || player.isFlying() && player.getGameMode() == GameMode.CREATIVE) return;
            if (damage == null && player.isFlying()) multiplier = 0.0F;
        }

        if ((wind || type == EntityType.FIREBALL) && entity instanceof CustomEntityProjectile projectile) {
            var owner = source instanceof CustomEntityProjectile cause ? cause.getShooter() : null;
            projectile.setShooter(damage == null ? owner : damage.getAttacker());
        }

        if (wind || entity.getVehicle() != null || entity.getEntityMeta() instanceof ArmorStandMeta stand && stand.isMarker()) return;

        if (entity instanceof AbstractArrow arrow && arrow.isStuck()) return;

        var power = exposure * multiplier;

        if (entity instanceof LivingEntity living) {
            power = enchantments.getExplosionKnockback(living, power)
                * (1.0 - living.getAttributeValue(Attribute.EXPLOSION_KNOCKBACK_RESISTANCE));
        }

        var impulse = direction.length() < 1.0E-4 ? Vec.ZERO : direction.normalize().mul(power);
        var velocity = impulse.mul(MinecraftServer.TICK_PER_SECOND);

        if (entity instanceof Player player) {
            player.sendPacket(new EntityImpulsePacket(entity.getEntityId(), impulse));

            if (player instanceof CombatPlayer combatPlayer) {
                combatPlayer.setVelocityNoUpdate(current -> current.add(velocity));
            }
        } else {
            var driver = VanillaPlayerStateFeature.controllingPlayer(entity);

            if (driver != null) {
                driver.sendPacket(new EntityImpulsePacket(entity.getEntityId(), impulse));
            } else {
                entity.setVelocity(entity.getVelocity().add(velocity));
            }
        }
    }

    private static void send(Instance instance, Point center, float radius, int count, Particle particle,
        SoundEvent sound, WeightedList<ExplosionPacket.BlockParticleInfo> particles, @Nullable Entity source) {
        var packet = new ExplosionPacket(center, radius, count, particle, source != null && source.isSilent() ? null : sound, particles);

        for (var player : instance.getPlayers()) {
            if (player.getPosition().distanceSquared(center) < 4096.0) player.sendPacket(packet);
        }
    }

    private static @Nullable Entity resolve(Instance instance, CompoundBinaryTag data, String key, @Nullable Entity override) {
        if (override != null || !data.keySet().contains(key)) return override;

        return instance.getEntityByUuid(UUID.fromString(data.getString(key)));
    }

    public void setLootProvider(@Nullable ExplosionLootProvider provider) {
        this.lootProvider = provider;
    }

    public Explosion createMinecartExplosion(Entity minecart, float strength, boolean primed, @Nullable Entity attacker) {
        var data = CompoundBinaryTag.builder().putBoolean("protectRails", primed).build();
        return this.createExplosion(minecart.getPosition(), strength, data, minecart, attacker);
    }

    @Override
    public Explosion createExplosion(float centerX, float centerY, float centerZ, float strength, @Nullable CompoundBinaryTag data) {
        return this.createExplosion(centerX, centerY, centerZ, strength, data, null, null);
    }

    public Explosion createExplosion(float centerX, float centerY, float centerZ, float strength,
        @Nullable CompoundBinaryTag data, @Nullable Entity source, @Nullable Entity attacker) {
        return this.createExplosion(new Vec(centerX, centerY, centerZ), strength, data, source, attacker);
    }

    public Explosion createExplosion(Point center, float strength, @Nullable CompoundBinaryTag additionalData,
        @Nullable Entity sourceOverride, @Nullable Entity attackerOverride) {
        if (!Float.isFinite(strength)) throw new IllegalArgumentException("Explosion strength must be finite");

        var data = additionalData == null ? CompoundBinaryTag.empty() : additionalData;
        var destroy = data.getBoolean("breakBlocks", true);

        return new Explosion((float) center.x(), (float) center.y(), (float) center.z(), strength) {
            @Override
            protected List<Point> prepare(Instance instance) {
                return ExplosionBlocks.collect(instance, center, strength, false,
                    data.getBoolean("anchorWater"), data.getBoolean("protectRails"));
            }

            @Override
            public void apply(Instance instance) {
                var source = resolve(instance, data, "sourceEntity", sourceOverride);
                var attacker = resolve(instance, data, "causingEntity", attackerOverride);
                var damageType = source == null || attacker == null ? DamageType.EXPLOSION : DamageType.PLAYER_EXPLOSION;
                var damage = data.getBoolean("anchor") ? new Damage(DamageType.BAD_RESPAWN_POINT, null, null, center, 0.0F)
                    : new Damage(damageType, source, attacker, null, 0.0F);
                var positions = this.prepare(instance);
                var entities = targets(instance, source, center, strength);
                var event = new ExplosionEvent(instance, positions, entities, damage);
                EventDispatcher.call(event);

                if (event.isCancelled()) return;

                var supplier = VanillaExplosionSupplier.this;

                for (var entity : entities) {
                    impact(entity, center, strength, 1.0F, source, event.getDamageObject(), supplier.enchantments, supplier.fall);
                }

                if (destroy) {
                    Collections.shuffle(positions, ThreadLocalRandom.current());
                    ExplosionBlocks.destroy(instance, positions, data, strength, source, attacker, supplier.feature, supplier.lootProvider);
                }

                if (data.getBoolean("fire")) ExplosionBlocks.ignite(instance, positions);

                var particle = strength < 2.0F || !destroy ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER;
                send(instance, center, strength, positions.size(), particle, SoundEvent.ENTITY_GENERIC_EXPLODE, PARTICLES, source);
                this.postSend(instance, positions);
            }
        };
    }
}
