package io.github.togar2.pvp.feature.tracking;

import io.github.togar2.pvp.damage.combat.CombatEntry;
import io.github.togar2.pvp.damage.combat.CombatManager;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

/**
 * Vanilla implementation of {@link TrackingFeature}
 */
public class VanillaDeathMessageFeature implements TrackingFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaDeathMessageFeature> DEFINED = new DefinedFeature<>(
            FeatureType.TRACKING, VanillaDeathMessageFeature::new,
            VanillaDeathMessageFeature::initPlayer,
            FeatureType.FALL, FeatureType.PLAYER_STATE
    );

    public static final Tag<CombatManager> COMBAT_MANAGER = Tag.Transient("combatManager");
    public static final Tag<Audience> DEATH_MESSAGE_AUDIENCE = Tag.Transient("pvp:death_message_audience");

    private final FeatureConfiguration configuration;

    private FallFeature fallFeature;
    private PlayerStateFeature playerStateFeature;

    public VanillaDeathMessageFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.fallFeature = this.configuration.get(FeatureType.FALL);
        this.playerStateFeature = this.configuration.get(FeatureType.PLAYER_STATE);
    }

    public static void initPlayer(Player player, PlayerInitReason reason) {
        switch (reason) {
            case JOIN -> player.setTag(COMBAT_MANAGER, new CombatManager(player));
            case RESPAWN -> player.getTag(COMBAT_MANAGER).reset();
            case INSTANCE_CHANGE -> {}
        }
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerTickEvent.class, event -> event.getPlayer().getTag(COMBAT_MANAGER).tick());

        node.addListener(PlayerDeathEvent.class, event -> {
            var player = event.getPlayer();
            var message = this.getDeathMessage(player);

            if (event.getDeathText() != null) event.setDeathText(message);
            if (event.getChatMessage() == null) return;

            var audience = player.getTag(DEATH_MESSAGE_AUDIENCE);
            var instance = player.getInstance();

            if (audience == null && instance != null) audience = instance.getTag(DEATH_MESSAGE_AUDIENCE);

            if (audience == null || message == null) {
                event.setChatMessage(message);
            } else {
                event.setChatMessage(null);
                audience.sendMessage(message);
            }
        });
    }

    @Override
    public void recordDamage(Player player, @Nullable Entity attacker, Damage damage) {
        var attackerId = attacker == null ? -1 : attacker.getEntityId();
        player.getTag(COMBAT_MANAGER).recordDamage(attackerId, damage, this.fallFeature, this.playerStateFeature);
    }

    @Override
    public void recordAttacker(Player player, Damage damage) {
        var attacker = damage.getAttacker();

        if (attacker != null) player.getTag(COMBAT_MANAGER).recordAttacker(attacker.getEntityId(), damage);
    }

    @Override
    public Runnable deferDamage(Player player, Damage damage) {
        var manager = player.getTag(COMBAT_MANAGER);
        var attacker = damage.getAttacker();
        var attackerId = attacker == null ? -1 : attacker.getEntityId();
        var entry = new CombatEntry(damage, manager.getFallLocation(this.playerStateFeature), this.fallFeature.getFallDistance(player));
        return () -> manager.recordDamage(attackerId, entry);
    }

    @Override
    public @Nullable Component getDeathMessage(Player player) {
        return player.getTag(COMBAT_MANAGER).getDeathMessage();
    }
}
