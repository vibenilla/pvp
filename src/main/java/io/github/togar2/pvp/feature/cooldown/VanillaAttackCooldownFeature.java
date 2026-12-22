package io.github.togar2.pvp.feature.cooldown;

import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.utils.CombatVersion;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.SwingAnimation;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.tag.Tag;

/**
 * Vanilla implementation of {@link AttackCooldownFeature}
 */
public class VanillaAttackCooldownFeature implements AttackCooldownFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaAttackCooldownFeature> DEFINED = new DefinedFeature<>(
            FeatureType.ATTACK_COOLDOWN, VanillaAttackCooldownFeature::new,
            FeatureType.VERSION
    );

    public static final Tag<Long> LAST_ATTACKED_TICKS = Tag.Long("lastAttackedTicks");
    public static final Tag<Material> LAST_MAIN_HAND_MATERIAL = Tag.Transient("lastMainHandMaterial");
    private static final Tag<Boolean> PUNCH = Tag.Transient("pvp:punchAnimation");
    private static final Tag<PlayerChangeHeldSlotEvent> SLOT_CHANGE = Tag.Transient("pvp:pendingCooldownSwap");
    private static final Tag<Long> SWING_START = Tag.Transient("pvp:swingStart");
    private static final Tag<Integer> SWING_DURATION = Tag.Transient("pvp:swingDuration");

    private final FeatureConfiguration configuration;
    private CombatVersion version;

    public VanillaAttackCooldownFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    public static boolean startSwing(Player player, SwingAnimation animation) {
        var previous = player.getTag(SWING_START);
        var tick = player.getAliveTicks();

        if (previous != null && tick > previous && tick - previous <= player.getTag(SWING_DURATION) / 2) return false;

        var duration = animation.duration();
        var haste = player.getEffect(PotionEffect.HASTE);
        var conduit = player.getEffect(PotionEffect.CONDUIT_POWER);
        var fatigue = player.getEffect(PotionEffect.MINING_FATIGUE);

        if (haste != null || conduit != null) {
            duration -= 1 + Math.max(haste == null ? 0 : haste.potion().amplifier(), conduit == null ? 0 : conduit.potion().amplifier());
        } else if (fatigue != null) {
            duration += 2 * (1 + fatigue.potion().amplifier());
        }

        player.setTag(SWING_START, tick);
        player.setTag(SWING_DURATION, duration);
        return true;
    }

    @Override
    public void initDependencies() {
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerPacketEvent.class, event -> {
            var player = event.getPlayer();
            this.finishSwap(player);

            if (player.hasTag(PUNCH)) player.removeTag(PUNCH);

            if (event.isCancelled()) return;

            if (event.getPacket() instanceof ClientPunchPacket) {
                player.setTag(PUNCH, true);
                this.resetCooldownProgress(player);
            } else if (event.getPacket() instanceof ClientPlayerActionPacket action && player.getGameMode() != GameMode.SPECTATOR
                    && (action.status() == ClientPlayerActionPacket.Status.DROP_ITEM || action.status() == ClientPlayerActionPacket.Status.DROP_ITEM_STACK)) {
                this.resetCooldownProgress(player);
            }
        });

        node.addListener(PlayerHandAnimationEvent.class, event -> {
            var player = event.getPlayer();
            var punch = player.hasTag(PUNCH);
            player.removeTag(PUNCH);

            if (event.isCancelled()) return;

            var component = punch ? DataComponents.ATTACK_ANIMATION : DataComponents.INTERACT_ANIMATION;
            var animation = player.getItemInHand(event.getHand()).get(component, SwingAnimation.DEFAULT);

            if (!startSwing(player, animation)) {
                event.setCancelled(true);
            } else if (!punch) {
                this.resetCooldownProgress(player);
            }
        });

        node.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            var player = event.getPlayer();

            if (!CombatRule.ATTRIBUTE_SWAP.on(player)) player.setTag(SLOT_CHANGE, event);
        });

        node.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            this.finishSwap(player);
            var material = player.getItemInMainHand().material();
            var lastMaterial = player.getTag(LAST_MAIN_HAND_MATERIAL);

            if ((lastMaterial == null ? Material.AIR : lastMaterial) != material) {
                player.setTag(LAST_ATTACKED_TICKS, player.getAliveTicks() + 1L);
            }

            player.setTag(LAST_MAIN_HAND_MATERIAL, material);
        });
    }

    @Override
    public void resetCooldownProgress(Player player) {
        player.setTag(LAST_ATTACKED_TICKS, player.getAliveTicks());
    }

    @Override
    public double getAttackCooldownProgress(Player player) {
        return this.getAttackCooldownProgress(player, 0.5);
    }

    @Override
    public double getAttackCooldownProgress(Player player, double adjustTicks) {
        if (this.version.legacy()) return 1.0;

        var lastAttacked = player.getTag(LAST_ATTACKED_TICKS);
        if (lastAttacked == null) return 1.0;

        var timeSinceLastAttacked = player.getAliveTicks() - lastAttacked;
        var strength = (timeSinceLastAttacked + (float) adjustTicks) / (float) this.getAttackCooldownProgressPerTick(player);
        return Math.clamp(strength, 0.0F, 1.0F);
    }

    protected double getAttackCooldownProgressPerTick(Player player) {
        return (float) (1.0 / player.getAttributeValue(Attribute.ATTACK_SPEED) * 20.0);
    }

    private void finishSwap(Player player) {
        var change = player.getTag(SLOT_CHANGE);

        if (change == null) return;

        player.removeTag(SLOT_CHANGE);

        if (change.isCancelled()) return;

        var current = player.getItemInMainHand().material();

        if (current != change.getItemInOldSlot().material()) this.resetCooldownProgress(player);

        player.setTag(LAST_MAIN_HAND_MATERIAL, current);
    }
}
