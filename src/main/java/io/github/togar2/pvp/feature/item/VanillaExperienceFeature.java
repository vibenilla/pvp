package io.github.togar2.pvp.feature.item;

import io.github.togar2.pvp.entity.CombatExperienceOrb;
import io.github.togar2.pvp.entity.projectile.ThrownExperienceBottle;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.player.CombatPlayerImpl;
import io.github.togar2.pvp.utils.ProjectileUtil;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.condition.DataPredicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.ExperienceOrb;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.PickupExperienceEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.enchant.EffectComponent;
import net.minestom.server.network.packet.server.play.CollectItemPacket;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class VanillaExperienceFeature implements ExperienceFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaExperienceFeature> DEFINED = new DefinedFeature<>(
            FeatureType.EXPERIENCE, VanillaExperienceFeature::new, FeatureType.PLAYER_STATE);
    private static final Tag<Long> NEXT_PICKUP = Tag.Transient("pvp:next_xp_pickup");
    private static final Tag<Long> LAST_LEVEL_SOUND = Tag.Transient("pvp:last_level_sound");
    private static final Tag<PickupExperienceEvent> PICKUP = Tag.Transient("pvp:xp_pickup");
    private static final Tag<Map<Integer, ScannedPickup>> SCANNED = Tag.Transient("pvp:scanned_xp");
    private static final List<EquipmentSlot> SLOTS = List.of(EquipmentSlot.MAIN_HAND, EquipmentSlot.OFF_HAND,
            EquipmentSlot.BOOTS, EquipmentSlot.LEGGINGS, EquipmentSlot.CHESTPLATE, EquipmentSlot.HELMET);

    private final FeatureConfiguration configuration;
    private final RepairCondition condition;

    public VanillaExperienceFeature(FeatureConfiguration configuration) {
        this(configuration, (player, stack, predicate) -> false);
    }

    public VanillaExperienceFeature(FeatureConfiguration configuration, RepairCondition condition) {
        this.configuration = configuration;
        this.condition = condition;
    }

    @Override
    public int getPriority() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerUseItemEvent.class, this::throwBottle);
        node.addListener(PlayerSpawnEvent.class, event -> {
            if (event.getPlayer() instanceof CombatPlayerImpl player) player.skipNextExperienceScan();
        });
        node.addListener(EventListener.builder(PickupExperienceEvent.class).ignoreCancelled(false).handler(event -> {
            var player = event.getPlayer();

            if (player.getTag(PICKUP) == event) return;

            var scanned = player.updateAndGetTag(SCANNED, previous -> previous == null ? new HashMap<>() : previous);
            scanned.put(event.getExperienceOrb().getEntityId(), new ScannedPickup(event.getExperienceCount(), event.isCancelled()));
            event.setCancelled(true);
        }).build());
        node.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();

            if (player instanceof CombatPlayerImpl combatPlayer) combatPlayer.skipNextExperienceScan();

            this.pickup(player);
        });
    }

    private void throwBottle(PlayerUseItemEvent event) {
        var stack = event.getItemStack();
        var player = event.getPlayer();
        var instance = player.getInstance();

        if (stack.material() != Material.EXPERIENCE_BOTTLE || instance == null || player.getGameMode() == GameMode.SPECTATOR) return;

        var pitch = 0.4F / (ThreadLocalRandom.current().nextFloat() * 0.4F + 0.8F);
        ViewUtil.viewersAndSelf(player).playSound(Sound.sound(SoundEvent.ENTITY_EXPERIENCE_BOTTLE_THROW,
                Sound.Source.NEUTRAL, 0.5F, pitch), player);
        var bottle = new ThrownExperienceBottle(player);
        bottle.setItem(stack.withAmount(1));
        var position = player.getPosition().add(0.0, player.getEyeHeight() - 0.1, 0.0);
        bottle.shootFromRotation(position.pitch(), position.yaw(), -20.0F, 0.7F, 1.0F);
        var movement = this.configuration.get(FeatureType.PLAYER_STATE).getKnownMovement(player);
        bottle.setVelocity(bottle.getVelocity().add(player.isOnGround() ? movement.withY(0.0) : movement));
        bottle.setInstance(instance, position.withView(bottle.getPosition()));

        if (player.getGameMode() != GameMode.CREATIVE) {
            player.setItemInHand(event.getHand(), stack.withAmount(stack.amount() - 1));
        }
    }

    private void pickup(Player player) {
        var scanned = player.getTag(SCANNED);

        if (scanned != null) player.removeTag(SCANNED);

        var instance = player.getInstance();
        var nextPickup = player.getTag(NEXT_PICKUP);

        if (instance == null || player.getGameMode() == GameMode.SPECTATOR || player.isDead() || player.isRemoved()) return;
        if (nextPickup != null && nextPickup > player.getAliveTicks()) return;

        var tracker = instance.getEntityTracker();

        if (tracker.entities(EntityTracker.Target.EXPERIENCE_ORBS).isEmpty()) return;

        var position = player.getPosition();
        var bounds = ProjectileUtil.bounds(player.getBoundingBox(), position);
        var vehicle = player.getVehicle();
        var margin = new Vec(1.0, 0.5, 1.0);

        if (vehicle != null && !vehicle.isRemoved()) {
            bounds = ProjectileUtil.union(bounds, ProjectileUtil.bounds(vehicle.getBoundingBox(), vehicle.getPosition()));
            margin = margin.withY(0.0);
        }

        var area = new BoundingBox(bounds.relativeStart().sub(margin), bounds.relativeEnd().add(margin));
        var candidates = new ArrayList<ExperienceOrb>();
        var range = Math.max(area.relativeStart().distance(position), area.relativeEnd().distance(position)) + 1.0;
        tracker.nearbyEntities(position, range, EntityTracker.Target.EXPERIENCE_ORBS, orb -> {
            if (!orb.isRemoved() && ProjectileUtil.overlaps(area, ProjectileUtil.bounds(orb.getBoundingBox(), orb.getPosition()))) {
                candidates.add(orb);
            }
        });

        if (candidates.isEmpty()) return;

        var orb = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        var amount = orb.getExperienceCount();

        var previous = scanned == null ? null : scanned.get(orb.getEntityId());

        if (previous != null) {
            if (previous.cancelled()) return;

            amount = previous.amount();
        } else {
            var event = new PickupExperienceEvent(player, orb);
            player.setTag(PICKUP, event);

            try {
                EventDispatcher.call(event);
            } finally {
                player.removeTag(PICKUP);
            }

            if (event.isCancelled()) return;

            amount = event.getExperienceCount();
        }

        if (orb.isRemoved() || player.isDead() || player.isRemoved() || player.getInstance() != orb.getInstance()) return;

        player.setTag(NEXT_PICKUP, player.getAliveTicks() + 2L);
        player.sendPacketToViewersAndSelf(new CollectItemPacket(orb.getEntityId(), player.getEntityId(), 1));
        this.collect(player, amount);

        if (orb instanceof CombatExperienceOrb counted) {
            counted.consume();
        } else {
            orb.remove();
        }
    }

    @Override
    public void collect(Player player, int amount) {
        while (amount > 0) {
            var candidates = new ArrayList<EquipmentSlot>();

            for (var slot : SLOTS) {
                var stack = player.getEquipment(slot);

                if (!stack.has(DataComponents.MAX_DAMAGE) || stack.has(DataComponents.UNBREAKABLE)
                        || stack.get(DataComponents.DAMAGE, 0) <= 0) continue;

                for (var key : stack.get(DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY).enchantments().keySet()) {
                    var enchantment = MinecraftServer.getEnchantmentRegistry().get(key);

                    if (enchantment == null || !enchantment.effects().has(EffectComponent.REPAIR_WITH_XP)) continue;
                    if (enchantment.slots().stream().noneMatch(group -> group.test(slot))) continue;

                    candidates.add(slot);
                    break;
                }
            }

            if (candidates.isEmpty()) break;

            var slot = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
            var stack = player.getEquipment(slot);
            var damage = stack.get(DataComponents.DAMAGE, 0);
            var capacity = this.repairCapacity(player, stack, amount);
            var repaired = Math.min(capacity, damage);

            if (repaired <= 0) return;

            player.setEquipment(slot, stack.with(DataComponents.DAMAGE, damage - repaired));
            var spent = (int) ((long) repaired * amount / capacity);

            if (spent == 0 && player.getEquipment(slot).get(DataComponents.DAMAGE, 0) >= damage) return;

            amount -= spent;
        }

        if (amount <= 0) return;

        var level = player.getLevel();
        var progress = player.getExp() + (float) amount / this.required(level);

        while (progress >= 1.0F) {
            var remaining = (progress - 1.0F) * this.required(level);
            level++;
            progress = remaining / this.required(level);
            var lastSound = player.getTag(LAST_LEVEL_SOUND);
            var tick = player.getAliveTicks() + 1L;

            if (level % 5 == 0 && tick - (lastSound == null ? 0L : lastSound) > 100L) {
                var volume = Math.min(1.0F, level / 30.0F) * 0.75F;
                ViewUtil.viewersAndSelf(player).playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_LEVELUP,
                        Sound.Source.PLAYER, volume, 1.0F), player);
                player.setTag(LAST_LEVEL_SOUND, tick);
            }
        }

        if (level != player.getLevel()) player.setLevel(level);

        player.setExp(progress);
    }

    private int repairCapacity(Player player, ItemStack stack, int amount) {
        var capacity = (float) amount;

        for (var entry : stack.get(DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY).enchantments().entrySet()) {
            var enchantment = MinecraftServer.getEnchantmentRegistry().get(entry.getKey());

            if (enchantment == null) continue;

            for (var effect : enchantment.effects().get(EffectComponent.REPAIR_WITH_XP, List.of())) {
                if (effect.requirements() == null || this.condition.matches(player, stack, effect.requirements())) {
                    capacity = effect.effect().apply(capacity, entry.getValue());
                }
            }
        }

        return (int) capacity;
    }

    private int required(int level) {
        if (level >= 30) return 112 + (level - 30) * 9;

        return level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2;
    }

    private record ScannedPickup(short amount, boolean cancelled) {}

    @FunctionalInterface
    public interface RepairCondition {
        boolean matches(Player player, ItemStack stack, DataPredicate predicate);
    }
}
