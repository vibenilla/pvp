package io.github.togar2.pvp.feature.potion;

import io.github.togar2.pvp.entity.projectile.ThrownPotion;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.effect.EffectFeature;
import io.github.togar2.pvp.feature.food.ExhaustionFeature;
import io.github.togar2.pvp.feature.food.FoodFeature;
import io.github.togar2.pvp.feature.food.VanillaFoodFeature;
import io.github.togar2.pvp.potion.effect.CombatPotionEffects;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.PlayerBeginItemUseEvent;
import net.minestom.server.event.item.PlayerFinishItemUseEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.potion.Potion;
import net.minestom.server.sound.SoundEvent;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link PotionFeature}
 */
public class VanillaPotionFeature implements PotionFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaPotionFeature> DEFINED = new DefinedFeature<>(
            FeatureType.POTION, VanillaPotionFeature::new,
            FeatureType.EFFECT, FeatureType.EXHAUSTION, FeatureType.FOOD, FeatureType.PLAYER_STATE, FeatureType.ITEM_COOLDOWN
    );

    private final FeatureConfiguration configuration;
    private EffectFeature effectFeature;
    private ExhaustionFeature exhaustionFeature;
    private FoodFeature foodFeature;

    public VanillaPotionFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public int getPriority() {
        return -1;
    }

    @Override
    public void initDependencies() {
        this.effectFeature = this.configuration.get(FeatureType.EFFECT);
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.foodFeature = this.configuration.get(FeatureType.FOOD);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerFinishItemUseEvent.class, event -> {
            var stack = event.getItemStack();
            var contents = stack.get(DataComponents.POTION_CONTENTS);

            if (contents == null || !stack.has(DataComponents.CONSUMABLE)) {
                return;
            }

            var player = event.getPlayer();
            var scale = stack.get(DataComponents.POTION_DURATION_SCALE, 1.0F);

            for (var potion : this.effectFeature.getAllPotions(contents)) {
                var effect = CombatPotionEffects.get(potion.effect());

                if (effect.isInstant()) {
                    effect.applyInstantEffect(player, player, player, potion.amplifier(), 1.0, this.exhaustionFeature, this.foodFeature);
                } else {
                    var duration = potion.duration();

                    if (duration != Potion.INFINITE_DURATION && duration != 0) {
                        duration = Math.max(1, (int) Math.floor(duration * scale));
                    }

                    player.addEffect(new Potion(potion.effect(), potion.amplifier(), duration, potion.flags()));
                }
            }
        });

        if (this.foodFeature == FoodFeature.NO_OP) {
            var drinking = EventNode.event("pvp:drinking", ENTITY_INSTANCE_FILTER, this::isDrinkEvent);
            var consumption = new VanillaFoodFeature(this.configuration);
            consumption.initDependencies();
            consumption.init(drinking);
            node.addChild(drinking);
        }

        node.addListener(PlayerUseItemEvent.class, event -> {
            var stack = event.getItemStack();
            var lingering = stack.material() == Material.LINGERING_POTION;

            if (event.isCancelled() || (!lingering && stack.material() != Material.SPLASH_POTION)) {
                return;
            }

            var player = event.getPlayer();
            var sound = lingering ? SoundEvent.ENTITY_LINGERING_POTION_THROW : SoundEvent.ENTITY_SPLASH_POTION_THROW;
            var source = lingering ? Sound.Source.NEUTRAL : Sound.Source.PLAYER;
            var pitch = 0.4F / (ThreadLocalRandom.current().nextFloat() * 0.4F + 0.8F);
            ViewUtil.viewersAndSelf(player).playSound(Sound.sound(sound, source, 0.5F, pitch), player);
            this.throwPotion(player, stack, event.getHand(), lingering);
        });
    }

    protected void throwPotion(Player player, ItemStack stack, PlayerHand hand, boolean lingering) {
        var thrownPotion = new ThrownPotion(player, this.effectFeature, lingering);
        thrownPotion.setItem(stack.withAmount(1));
        var position = player.getPosition().add(0.0, player.getEyeHeight() - 0.1F, 0.0);
        thrownPotion.shootFromRotation(position.pitch(), position.yaw(), -20.0F, 0.5, 1.0);
        var movement = this.configuration.get(FeatureType.PLAYER_STATE).getKnownMovement(player);
        thrownPotion.setVelocity(thrownPotion.getVelocity().add(movement.x(), player.isOnGround() ? 0.0 : movement.y(), movement.z()));
        thrownPotion.setInstance(Objects.requireNonNull(player.getInstance()), position.withView(thrownPotion.getPosition()));

        if (player.getGameMode() != GameMode.CREATIVE) {
            player.setItemInHand(hand, stack.withAmount(stack.amount() - 1));
        }
    }

    private boolean isDrinkEvent(EntityInstanceEvent event) {
        var stack = switch (event) {
            case PlayerUseItemEvent use -> use.getItemStack();
            case PlayerBeginItemUseEvent begin -> begin.getItemStack();
            case PlayerFinishItemUseEvent finish -> finish.getItemStack();
            case PlayerTickEvent tick -> {
                var player = tick.getPlayer();
                var hand = player.getItemUseHand();
                yield hand == null ? ItemStack.AIR : player.getItemInHand(hand);
            }
            default -> ItemStack.AIR;
        };
        return stack.has(DataComponents.CONSUMABLE) && stack.has(DataComponents.POTION_CONTENTS);
    }
}
