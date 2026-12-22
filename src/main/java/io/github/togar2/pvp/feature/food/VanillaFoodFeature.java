package io.github.togar2.pvp.feature.food;

import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.cooldown.ItemCooldownFeature;
import io.github.togar2.pvp.feature.item.VanillaItemDropFeature;
import io.github.togar2.pvp.utils.PotionFlags;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityStatuses;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.PlayerBeginItemUseEvent;
import net.minestom.server.event.item.PlayerFinishItemUseEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.ItemAnimation;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.Consumable;
import net.minestom.server.item.component.ConsumeEffect;
import net.minestom.server.item.component.ConsumeEffect.ApplyEffects;
import net.minestom.server.item.component.ConsumeEffect.ClearAllEffects;
import net.minestom.server.item.component.ConsumeEffect.PlaySound;
import net.minestom.server.item.component.ConsumeEffect.RemoveEffects;
import net.minestom.server.item.component.ConsumeEffect.TeleportRandomly;
import net.minestom.server.potion.CustomPotionEffect;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.potion.TimedPotion;
import net.minestom.server.registry.HolderSet;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link FoodFeature}
 * <p>
 * This also includes eating of food items.
 */
public class VanillaFoodFeature implements FoodFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaFoodFeature> DEFINED = new DefinedFeature<>(
            FeatureType.FOOD, VanillaFoodFeature::new,
            FeatureType.ITEM_COOLDOWN
    );

    private static final Tag<ItemStack> SINGLE_TICK = Tag.Transient("pvp:single_tick_consumable");
    private final FeatureConfiguration configuration;

    private ItemCooldownFeature itemCooldownFeature;

    public VanillaFoodFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.itemCooldownFeature = this.configuration.get(FeatureType.ITEM_COOLDOWN);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerUseItemEvent.class, event -> {
            var stack = event.getItemStack();
            var consumable = stack.get(DataComponents.CONSUMABLE);
            var player = event.getPlayer();

            if (consumable == null || consumable.consumeTicks() != 0 || player.isUsingItem()) return;

            if (this.canConsume(player, stack)) {
                EventDispatcher.call(new PlayerFinishItemUseEvent(player, event.getHand(), stack, 0L));
            }

            event.setCancelled(true);
        });

        node.addListener(PlayerBeginItemUseEvent.class, event -> {
            var player = event.getPlayer();
            var stack = event.getItemStack();
            var consumable = stack.get(DataComponents.CONSUMABLE);
            player.removeTag(SINGLE_TICK);

            if (consumable == null) return;

            if (!this.canConsume(player, stack)) {
                event.setCancelled(true);
                var slot = event.getHand() == PlayerHand.MAIN ? player.getHeldSlot() : PlayerInventoryUtils.OFFHAND_SLOT;
                player.getInventory().sendSlotRefresh(slot, player.getItemInHand(event.getHand()));
                return;
            }

            var compensation = CombatRule.OPTIMAL_EAT.on(player) ? CombatRule.latencyTicks(player) : 0;
            var duration = Math.max(1, consumable.consumeTicks() - compensation);

            if (duration == 1) player.setTag(SINGLE_TICK, stack);

            event.setItemUseDuration(Math.max(1, duration - 1));
        });

        node.addListener(PlayerFinishItemUseEvent.class, event -> {
            if (event.getItemStack().material() != Material.MILK_BUCKET
                    && !(event.getItemStack().has(DataComponents.FOOD) || event.getItemStack().has(DataComponents.CONSUMABLE)))
                return;

            this.onFinishEating(event.getPlayer(), event.getItemStack(), event.getHand());
        });

        node.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            var hand = player.getItemUseHand();
            var singleTick = player.getTag(SINGLE_TICK);

            if (singleTick != null) {
                player.removeTag(SINGLE_TICK);

                if (hand != null && singleTick.equals(player.getItemInHand(hand))) {
                    EventDispatcher.call(new PlayerFinishItemUseEvent(player, hand, singleTick, 1L));
                    player.triggerStatus((byte) EntityStatuses.Player.MARK_ITEM_FINISHED);
                    player.refreshActiveHand(false, hand == PlayerHand.OFF, false);
                    player.clearItemUse();
                    return;
                }
            }

            if (hand == null || player.isSilent()) return;

            this.tickEatingSounds(player);
        });
    }

    private boolean canConsume(Player player, ItemStack stack) {
        var food = stack.get(DataComponents.FOOD);
        return food == null || food.canAlwaysEat() || player.getFood() < 20 || player.getGameMode() == GameMode.CREATIVE;
    }

    protected void onFinishEating(Player player, ItemStack stack, PlayerHand hand) {

        if (stack.has(DataComponents.USE_COOLDOWN)) {
            this.itemCooldownFeature.setCooldown(player, stack);
        }

        var food = stack.get(DataComponents.FOOD);
        var consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable == null) return;
        var random = ThreadLocalRandom.current();

        this.triggerEatingSound(player, consumable);

        if (food != null && !player.isSilent()) {
            if (consumable.sound() != null) {
                player.getViewersAsAudience().playSound(Sound.sound(consumable.sound(), Sound.Source.PLAYER,
                        1.0F, 1.0F + (random.nextFloat() - random.nextFloat()) * 0.4F), player);
            }

            player.getViewersAsAudience().playSound(Sound.sound(
                    SoundEvent.ENTITY_PLAYER_BURP, Sound.Source.PLAYER,
                    0.5F, random.nextFloat() * 0.1F + 0.9F
            ), player);
        }

        this.eat(player, stack);

        if (stack.has(DataComponents.SUSPICIOUS_STEW_EFFECTS)) {
            var effects = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
            assert effects != null;
            for (var effect : effects.effects()) {
                player.addEffect(new Potion(effect.id(), (byte) 0, effect.durationTicks(), PotionFlags.defaultFlags()));
            }
        }

        for (var effect : consumable.effects()) {
            applyConsumeEffect(player, effect, random);
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            var remainder = stack.get(DataComponents.USE_REMAINDER);

            if (remainder != null && !remainder.isAir()) {
                if (stack.amount() == 1) {
                    player.setItemInHand(hand, remainder);
                } else {
                    player.setItemInHand(hand, stack.withAmount(stack.amount() - 1));
                    var leftover = VanillaItemDropFeature.insert(player, remainder);

                    if (!leftover.isAir()) player.dropItem(leftover);
                }
            } else {
                player.setItemInHand(hand, stack.withAmount(stack.amount() - 1));
            }
        }
    }

    @Override
    public void addFood(Player player, int food, float saturation) {
        player.setFood(Math.clamp((long) food + player.getFood(), 0, 20));
        player.setFoodSaturation(Math.clamp(player.getFoodSaturation() + saturation, 0.0F, player.getFood()));
    }

    @Override
    public void eat(Player player, int food, float saturationModifier) {
        this.addFood(player, food, (float) food * saturationModifier * 2.0F);
    }

    @Override
    public void eat(Player player, ItemStack stack) {
        var foodComponent = stack.get(DataComponents.FOOD);
        if (foodComponent == null) return;
        this.addFood(player, foodComponent.nutrition(), foodComponent.saturationModifier());
    }

    @Override
    public void applySaturationEffect(Player player, int amplifier) {
        this.eat(player, amplifier + 1, 1.0F);
    }

    protected void tickEatingSounds(Player player) {
        var stack = player.getItemInHand(Objects.requireNonNull(player.getItemUseHand()));

        var component = stack.get(DataComponents.CONSUMABLE);
        if (component == null) return;

        var useTime = component.consumeTicks();
        var usedTicks = player.getCurrentItemUseTime();
        var remainingUseTicks = useTime - usedTicks;

        if (usedTicks <= (int) (useTime * 0.21875F) || remainingUseTicks % 4L != 0L) return;

        this.triggerEatingSound(player, component);
    }

    protected void triggerEatingSound(Player player, Consumable consumable) {
        if (player.isSilent() || consumable.sound() == null) return;

        var random = ThreadLocalRandom.current();
        var drinking = consumable.animation() == ItemAnimation.DRINK;
        player.getViewersAsAudience().playSound(Sound.sound(
                consumable.sound(), Sound.Source.PLAYER,
                drinking || random.nextBoolean() ? 0.5F : 1.0F,
                drinking ? 0.9F + random.nextFloat() * 0.1F : (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F
        ), player);
    }

    public static void applyConsumeEffect(Entity entity, ConsumeEffect effect, Random random) {
        switch (effect) {
            case ApplyEffects(List<CustomPotionEffect> effects, float probability) -> {
                if (random.nextFloat() >= probability) return;
                for (var potionEffect : effects) {
                    entity.addEffect(new Potion(
                            potionEffect.id(), (byte)potionEffect.amplifier(),
                            potionEffect.duration(),
                            PotionFlags.create(
                                    potionEffect.isAmbient(),
                                    potionEffect.showParticles(),
                                    potionEffect.showIcon()
                            )
                    ));
                }
            }
            case RemoveEffects(HolderSet<PotionEffect> potionEffects) -> entity.getActiveEffects().stream()
                    .map(TimedPotion::potion)
                    .map(Potion::effect)
                    .filter(potion -> potionEffects.contains(PotionEffect.staticRegistry(), potion))
                    .toList()
                    .forEach(entity::removeEffect);
            case ClearAllEffects ignored -> entity.clearEffects();
            case TeleportRandomly(float diameter, boolean _) -> ChorusFruitUtil.tryChorusTeleport(entity, diameter);
            case PlaySound(SoundEvent sound) -> ViewUtil.viewersAndSelf(entity).playSound(Sound.sound(
                    sound, Sound.Source.PLAYER,
                    1.0F, 1.0F
            ), entity);
            default -> throw new IllegalArgumentException("Unexpected value: " + effect);
        }
    }
}
