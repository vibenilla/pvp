package io.github.togar2.pvp.feature.totem;

import io.github.togar2.pvp.events.TotemUseEvent;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.food.VanillaFoodFeature;
import io.github.togar2.pvp.utils.EntityUtil;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.EventDispatcher;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link TotemFeature}
 */
public final class VanillaTotemFeature implements TotemFeature {
    public static final DefinedFeature<VanillaTotemFeature> DEFINED = new DefinedFeature<>(
            FeatureType.TOTEM, configuration -> new VanillaTotemFeature()
    );

    @Override
    public boolean tryProtect(LivingEntity entity, DamageType type) {
        if (this.bypassesInvulnerability(type)) {
            return false;
        }

        for (var hand : PlayerHand.values()) {
            var stack = entity.getItemInHand(hand);
            var protection = stack.get(DataComponents.DEATH_PROTECTION);

            if (protection == null) {
                continue;
            }

            var event = new TotemUseEvent(entity, hand);
            EventDispatcher.call(event);

            if (event.isCancelled()) {
                continue;
            }

            entity.setItemInHand(hand, stack.withAmount(stack.amount() - 1));
            EntityUtil.setAbsorption(entity, 0.0F);
            entity.setHealth(1.0F);
            var random = ThreadLocalRandom.current();

            for (var effect : protection.deathEffects()) {
                VanillaFoodFeature.applyConsumeEffect(entity, effect, random);
            }

            entity.triggerStatus((byte) 35);
            return true;
        }

        return false;
    }

    private boolean bypassesInvulnerability(DamageType damageType) {
        var bypassesInvulnerability = MinecraftServer.process().damageType().getTag(Key.key("minecraft:bypasses_invulnerability"));

        return bypassesInvulnerability != null
                && bypassesInvulnerability.contains(MinecraftServer.getDamageTypeRegistry().getKey(damageType));
    }
}
