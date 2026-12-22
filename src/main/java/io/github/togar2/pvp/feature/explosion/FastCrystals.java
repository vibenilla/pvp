package io.github.togar2.pvp.feature.explosion;

import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.entity.explosion.CrystalEntity;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.ProjectileUtil;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.entity.EntityDespawnEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;

final class FastCrystals {
    private static final Tag<Boolean> ATTACK = Tag.Transient("pvp:crystal_attack");
    private static final Tag<ConcurrentHashMap<Integer, Long>> REMOVED = Tag.Transient("pvp:removed_crystals");
    private static final long RETENTION = 40L;

    private FastCrystals() {}

    static void register(EventNode<EntityInstanceEvent> node, VanillaExplosiveFeature feature) {
        node.addListener(EntityDespawnEvent.class, event -> {
            if (!(event.getEntity() instanceof CrystalEntity crystal)) return;

            var instance = crystal.getInstance();

            if (instance == null) return;

            var removed = instance.updateAndGetTag(REMOVED, previous -> previous == null ? new ConcurrentHashMap<>() : previous);
            var tick = instance.getWorldAge();
            removed.put(crystal.getEntityId(), tick);

            if (removed.size() > 512) removed.values().removeIf(value -> tick - value > RETENTION);
        });
        node.addListener(PlayerPacketEvent.class, event -> {
            var player = event.getPlayer();
            var instance = player.getInstance();

            if (event.isCancelled() || instance == null || !CombatRule.FAST_CRYSTALS.on(player)
                || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return;

            var packet = event.getPacket();

            if (packet instanceof ClientAttackPacket) {
                player.setTag(ATTACK, true);
                return;
            }

            var attacked = player.hasTag(ATTACK);

            if (attacked) player.removeTag(ATTACK);

            if (packet instanceof ClientPunchPacket && !attacked) {
                if (level(player, PotionEffect.STRENGTH) * 3 < level(player, PotionEffect.WEAKNESS) * 4) return;

                var target = aimedCrystal(instance, player);

                if (target != null) EventDispatcher.call(new EntityAttackEvent(player, target));
            } else if (packet instanceof ClientInteractEntityPacket interaction) {
                if (player.getItemInHand(interaction.hand()).material() != Material.END_CRYSTAL
                    || instance.getEntityById(interaction.targetId()) != null) return;

                var removed = instance.getTag(REMOVED);

                if (removed == null) return;

                var tick = removed.get(interaction.targetId());

                if (tick == null || instance.getWorldAge() <= tick || instance.getWorldAge() - tick > RETENTION) return;

                var eye = player.getPosition().add(0.0, player.getEyeHeight(), 0.0);
                var reach = player.getAttributeValue(Attribute.BLOCK_INTERACTION_RANGE);
                var getter = new ChunkBlockGetter(instance, instance.getChunkAt(eye), Block.STONE);
                var hit = ProjectileUtil.clipIncludingBorder(getter, instance.getWorldBorder(), eye, eye.add(eye.direction().mul(reach)));

                if (hit != null && !hit.block().air()) feature.placeCrystal(player, interaction.hand(), hit.position());
            }
        });
    }

    private static int level(Player player, PotionEffect effect) {
        var active = player.getEffect(effect);
        return active == null ? 0 : active.potion().amplifier() + 1;
    }

    private static @Nullable CrystalEntity aimedCrystal(Instance instance, Player player) {
        var eye = player.getPosition().add(0.0, player.getEyeHeight(), 0.0);
        var reach = player.getAttributeValue(Attribute.ENTITY_INTERACTION_RANGE);
        var movement = eye.direction().mul(reach);
        var getter = new ChunkBlockGetter(instance, instance.getChunkAt(eye), Block.STONE);
        var obstruction = ProjectileUtil.clipIncludingBorder(getter, instance.getWorldBorder(), eye, eye.add(movement));
        var nearest = obstruction == null ? 1.0 : eye.distance(obstruction.point()) / reach;
        Entity target = null;

        for (var entity : instance.getNearbyEntities(eye, reach + 3.0)) {
            if (entity == player || entity.isRemoved() || !entity.isViewer(player)) continue;
            if (!(entity instanceof LivingEntity) && !(entity instanceof DamageableEntity)) continue;
            if (entity instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;

            var box = ProjectileUtil.bounds(entity.getBoundingBox(), entity.getPosition());
            var hit = ProjectileUtil.clip(box, eye, movement);
            var distance = ProjectileUtil.contains(box, eye) ? 0.0 : hit == null ? 1.0 : hit.fraction();

            if (distance < nearest) {
                target = entity;
                nearest = distance;
            }
        }

        return target instanceof CrystalEntity crystal ? crystal : null;
    }
}
