package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.entity.AreaEffectCloud;
import io.github.togar2.pvp.feature.CombatFeatures;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.potion.effect.CombatPotionEffects;
import io.github.togar2.pvp.potion.item.CombatPotionTypes;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.PotionContents;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.potion.PotionType;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
public final class ThrownPotionTest {
    @Test
    public void splashStrengthUsesTheGapToTheHitbox(Env env) {
        CombatPotionEffects.registerAll();
        CombatPotionTypes.registerAll();
        var effectFeature = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_EFFECT)
                .build()
                .get(FeatureType.EFFECT);

        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(8.0, 40.0, 8.0));
        player.setGameMode(GameMode.SURVIVAL);

        var potion = new ThrownPotion(null, effectFeature, false);
        potion.setItem(ItemStack.of(Material.SPLASH_POTION).with(
                DataComponents.POTION_CONTENTS, new PotionContents(PotionType.HARMING)
        ));
        potion.setInstance(instance, new Pos(8.0, 43.3, 8.0)).join();
        potion.splash(null);

        assertEquals(16.0F, player.getHealth());
    }

    @Test
    public void lingeringCloudSpawnsAtTheFeetOfTheHitEntity(Env env) {
        var featureSet = CombatFeatures.modernVanilla();
        var node = featureSet.createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var target = new LivingEntity(EntityType.ZOMBIE);
            target.setHealth(20.0F);
            target.setInstance(instance, new Pos(8.0, 40.0, 8.0)).join();

            var potion = new ThrownPotion(null, featureSet.get(FeatureType.EFFECT), true);
            potion.setItem(ItemStack.of(Material.LINGERING_POTION).with(DataComponents.POTION_CONTENTS, new PotionContents(PotionType.SLOWNESS)));
            potion.setInstance(instance, new Pos(8.0, 41.7, 6.8)).join();
            potion.setVelocity(new Vec(0.0, 0.0, 20.0));

            env.tick();
            env.tick();

            var cloud = instance.getEntities().stream()
                    .filter(AreaEffectCloud.class::isInstance)
                    .findFirst()
                    .orElseThrow();
            assertTrue(cloud.getPosition().samePoint(target.getPosition()));
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    @Test
    public void splashIgnoresDeadPlayers(Env env) {
        var featureSet = CombatFeatures.modernVanilla();
        var node = featureSet.createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var player = env.createPlayer(instance, new Pos(8.0, 40.0, 8.0));
            player.setGameMode(GameMode.SURVIVAL);
            player.kill();

            var potion = new ThrownPotion(null, featureSet.get(FeatureType.EFFECT), false);
            potion.setItem(ItemStack.of(Material.SPLASH_POTION).with(DataComponents.POTION_CONTENTS, new PotionContents(PotionType.SLOWNESS)));
            potion.setInstance(instance, new Pos(8.0, 41.0, 8.0)).join();
            potion.splash(null);

            assertFalse(player.hasEffect(PotionEffect.SLOWNESS));
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }
}
