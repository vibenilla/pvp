package io.github.togar2.pvp.feature.projectile;

import io.github.togar2.pvp.entity.projectile.CustomEntityProjectile;
import io.github.togar2.pvp.entity.projectile.FireworkRocket;
import io.github.togar2.pvp.entity.projectile.ItemHoldingProjectile;
import io.github.togar2.pvp.entity.projectile.Snowball;
import io.github.togar2.pvp.entity.projectile.ThrownEgg;
import io.github.togar2.pvp.entity.projectile.ThrownEnderpearl;
import io.github.togar2.pvp.entity.projectile.WindCharge;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.cooldown.ItemCooldownFeature;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import io.github.togar2.pvp.utils.RegistryTags;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerUseItemOnBlockEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.Material;
import net.minestom.server.sound.SoundEvent;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link MiscProjectileFeature}
 */
public class VanillaMiscProjectileFeature implements MiscProjectileFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaMiscProjectileFeature> DEFINED = new DefinedFeature<>(
            FeatureType.MISC_PROJECTILE, VanillaMiscProjectileFeature::new,
            FeatureType.ITEM_COOLDOWN, FeatureType.FALL, FeatureType.PLAYER_STATE, FeatureType.ENCHANTMENT
    );

    private final FeatureConfiguration configuration;

    private PlayerStateFeature playerStateFeature;

    private ItemCooldownFeature itemCooldownFeature;
    private FallFeature fallFeature;

    public VanillaMiscProjectileFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.playerStateFeature = this.configuration.get(FeatureType.PLAYER_STATE);
        this.itemCooldownFeature = this.configuration.get(FeatureType.ITEM_COOLDOWN);
        this.fallFeature = this.configuration.get(FeatureType.FALL);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerUseItemOnBlockEvent.class, event -> {
            if (event.getItemStack().material() != Material.FIREWORK_ROCKET) return;
            if (event.getPlayer().isFlyingWithElytra()) return;

            this.useFireworkRocketOnBlock(event);
        });

        node.addListener(PlayerUseItemEvent.class, event -> {
            var player = event.getPlayer();
            var stack = event.getItemStack();
            var material = stack.material();

            if (player.getGameMode() == GameMode.SPECTATOR) return;

            if (material == Material.FIREWORK_ROCKET && player.isFlyingWithElytra()) {
                this.useFireworkRocket(event);
                return;
            }

            var snowball = material == Material.SNOWBALL;
            var enderpearl = material == Material.ENDER_PEARL;
            var windCharge = material == Material.WIND_CHARGE;

            if (!snowball && !enderpearl && !windCharge && !this.isEgg(material)) return;

            SoundEvent soundEvent;
            CustomEntityProjectile projectile;
            if (snowball) {
                soundEvent = SoundEvent.ENTITY_SNOWBALL_THROW;
                projectile = new Snowball(player, this.configuration.get(FeatureType.ENCHANTMENT));
            } else if (enderpearl) {
                soundEvent = SoundEvent.ENTITY_ENDER_PEARL_THROW;
                projectile = new ThrownEnderpearl(player, this.fallFeature);
            } else if (windCharge) {
                soundEvent = SoundEvent.ENTITY_WIND_CHARGE_THROW;
                projectile = new WindCharge(player, this.fallFeature, this.configuration.get(FeatureType.ENCHANTMENT));
            } else {
                soundEvent = SoundEvent.ENTITY_EGG_THROW;
                projectile = new ThrownEgg(player);
            }

            if (projectile instanceof ItemHoldingProjectile itemHoldingProjectile) {
                itemHoldingProjectile.setItem(stack.withAmount(1));
            }

            var random = ThreadLocalRandom.current();
            ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
                    soundEvent,
                    snowball || enderpearl || windCharge ? Sound.Source.NEUTRAL : Sound.Source.PLAYER,
                    0.5F, 0.4F / (random.nextFloat() * 0.4F + 0.8F)
            ), player);

            if (enderpearl || windCharge) {
                this.itemCooldownFeature.setCooldown(player, stack);
            }

            var position = player.getPosition().add(0.0, player.getEyeHeight() - (windCharge ? 0.0 : 0.1), 0.0);
            projectile.shootFromRotation(position.pitch(), position.yaw(), 0.0F, 1.5, 1.0);
            var movement = this.playerStateFeature.getKnownMovement(player);
            projectile.setVelocity(projectile.getVelocity().add(player.isOnGround() ? movement.withY(0.0) : movement));
            projectile.setInstance(Objects.requireNonNull(player.getInstance()), position.withView(projectile.getPosition()));

            if (player.getGameMode() != GameMode.CREATIVE) {
                player.setItemInHand(event.getHand(), stack.withAmount(stack.amount() - 1));
            }
        });
    }

    private void useFireworkRocket(PlayerUseItemEvent event) {
        var player = event.getPlayer();
        var stack = event.getItemStack();
        var rocket = new FireworkRocket(player, stack);

        rocket.setInstance(Objects.requireNonNull(player.getInstance()), player.getPosition());

        if (player.getGameMode() != GameMode.CREATIVE) {
            player.setItemInHand(event.getHand(), stack.withAmount(stack.amount() - 1));
        }
    }

    private void useFireworkRocketOnBlock(PlayerUseItemOnBlockEvent event) {
        var player = event.getPlayer();
        var stack = event.getItemStack();
        var direction = event.getBlockFace().toDirection();
        var clickPosition = event.getPosition().add(event.getCursorPosition());
        var rocketPosition = clickPosition.add(direction.mul(0.15));
        var rocket = new FireworkRocket(player, stack, false);

        rocket.setInstance(Objects.requireNonNull(player.getInstance()), rocketPosition);

        if (player.getGameMode() != GameMode.CREATIVE) {
            player.setItemInHand(event.getHand(), stack.withAmount(stack.amount() - 1));
        }
    }

    private boolean isEgg(Material material) {
        return RegistryTags.contains(RegistryTags.EGGS, material);
    }
}
