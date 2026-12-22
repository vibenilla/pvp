package io.github.togar2.pvp.feature.cooldown;

import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.instrument.Instrument;
import net.minestom.server.network.packet.server.play.SetCooldownPacket;
import net.minestom.server.tag.Tag;

import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Vanilla implementation of {@link ItemCooldownFeature}
 */
public class VanillaItemCooldownFeature implements ItemCooldownFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaItemCooldownFeature> DEFINED = new DefinedFeature<>(
            FeatureType.ITEM_COOLDOWN, VanillaItemCooldownFeature::new,
            VanillaItemCooldownFeature::initPlayer, FeatureType.ITEM_DAMAGE
    );

    public static final Tag<Map<String, Long>> COOLDOWN_END = Tag.Transient("cooldownEnd");
    private final FeatureConfiguration configuration;
    private final ToIntFunction<Instrument> durabilityCost;

    public VanillaItemCooldownFeature() {
        this(new FeatureConfiguration());
    }

    public VanillaItemCooldownFeature(FeatureConfiguration configuration) {
        this(configuration, instrument -> 0);
    }

    public VanillaItemCooldownFeature(FeatureConfiguration configuration, ToIntFunction<Instrument> durabilityCost) {
        this.configuration = configuration;
        this.durabilityCost = durabilityCost;
    }

    private static void initPlayer(Player player, PlayerInitReason reason) {
        if (reason == PlayerInitReason.INSTANCE_CHANGE) return;

        player.setTag(COOLDOWN_END, new HashMap<>());
    }

    @Override
    public int getPriority() {
        return -5;
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            var cooldown = player.getTag(COOLDOWN_END);
            if (cooldown.isEmpty()) return;
            var time = player.getAliveTicks();

            var iterator = cooldown.entrySet().iterator();

            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getValue() <= time) {
                    iterator.remove();
                    this.sendCooldownPacket(player, entry.getKey(), 0);
                }
            }
        });

        node.addListener(PlayerUseItemEvent.class, event -> {
            var player = event.getPlayer();
            var stack = event.getItemStack();

            if (this.hasCooldown(player, stack)) {
                event.setCancelled(true);
                return;
            }

            if (stack.material() != Material.GOAT_HORN || player.isUsingItem()) return;

            var holder = stack.get(DataComponents.INSTRUMENT);
            var instrument = holder == null ? null : holder.resolve(MinecraftServer.getInstrumentRegistry());
            var instance = player.getInstance();

            if (instrument == null || instance == null) return;

            var volume = instrument.range() / 16.0F;
            var sound = Sound.sound(instrument.soundEvent(), Sound.Source.RECORD, volume, 1.0F);
            var radius = Math.max(16.0F, instrument.range());

            for (var listener : instance.getPlayers()) {
                if (listener == player || listener.getDistanceSquared(player) >= radius * radius) continue;

                listener.playSound(sound, player);
            }

            var damage = this.durabilityCost.applyAsInt(instrument);

            if (damage > 0) {
                var slot = event.getHand() == PlayerHand.MAIN ? EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND;
                this.configuration.get(FeatureType.ITEM_DAMAGE).damageEquipment(player, slot, damage);
            }

            var ticks = (int) (instrument.useDuration() * MinecraftServer.TICK_PER_SECOND);

            if (ticks > 0) this.setCooldown(player, stack, ticks);
        });
    }

    @Override
    public boolean hasCooldown(Player player, String cooldownGroup) {
        var cooldown = player.getTag(COOLDOWN_END);
        return cooldown.containsKey(cooldownGroup) && cooldown.get(cooldownGroup) > player.getAliveTicks();
    }

    @Override
    public void setCooldown(Player player, String cooldownGroup, int ticks) {
        var cooldown = player.getTag(COOLDOWN_END);
        cooldown.put(cooldownGroup, player.getAliveTicks() + ticks);
        this.sendCooldownPacket(player, cooldownGroup, ticks);
    }

    @Override
    public String getCooldownGroup(ItemStack itemStack) {
        var useCooldown = itemStack.get(DataComponents.USE_COOLDOWN);

        return useCooldown != null && useCooldown.cooldownGroup() != null
                ? useCooldown.cooldownGroup()
                : itemStack.material().key().asString();
    }

    protected void sendCooldownPacket(Player player, String cooldownGroup, int ticks) {
        player.getPlayerConnection().sendPacket(new SetCooldownPacket(cooldownGroup, ticks));
    }
}
