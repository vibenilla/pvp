package io.github.togar2.pvp.feature.state;

import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.player.AcceptedMovement;
import io.github.togar2.pvp.utils.BlockUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.other.BoatMeta;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.player.PlayerTickEndEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Vanilla implementation of {@link PlayerStateFeature}
 */
public class VanillaPlayerStateFeature implements PlayerStateFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaPlayerStateFeature> DEFINED = new DefinedFeature<>(
            FeatureType.PLAYER_STATE, configuration -> new VanillaPlayerStateFeature()
    );

    public static final Tag<Block> LAST_CLIMBED_BLOCK = Tag.Transient("lastClimbedBlock");
    public static final Tag<Vec> MOVEMENT_THIS_TICK = Tag.Transient("movementThisTick");
    public static final Tag<Vec> KNOWN_MOVEMENT = Tag.Transient("knownMovement");
    private static final Tag<BlockVec> LAST_CLIMBED_POSITION = Tag.Transient("pvp:lastClimbedPosition");
    private static final Tag<Integer> CONTROLLER = Tag.Transient("pvp:movementController");

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        AcceptedMovement.listen(node, movement -> {
            var player = movement.player();
            var subject = movement.subject();
            var delta = movement.to().asVec().sub(movement.from());

            if (subject != player) {
                subject.setTag(CONTROLLER, player.getEntityId());
            } else if (!movement.grounded() && this.isClimbing(player)) {
                player.setTag(LAST_CLIMBED_BLOCK, player.getInstance().getBlock(movement.to()));
                player.setTag(LAST_CLIMBED_POSITION, movement.to().asBlockVec());
            }

            player.setTag(KNOWN_MOVEMENT, delta);
            player.setTag(MOVEMENT_THIS_TICK, delta);
        });
        node.addListener(PlayerSpawnEvent.class, event -> {
            var player = event.getPlayer();
            this.clearLastClimbedBlock(player);
            player.removeTag(MOVEMENT_THIS_TICK);
            player.removeTag(KNOWN_MOVEMENT);
        });
        node.addListener(PlayerRespawnEvent.class, event -> this.clearLastClimbedBlock(event.getPlayer()));
        node.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();

            if (player.isOnGround()) this.clearLastClimbedBlock(player);
        });
        node.addListener(PlayerTickEndEvent.class, event -> {
            var player = event.getPlayer();

            if (!player.hasTag(MOVEMENT_THIS_TICK)) player.setTag(KNOWN_MOVEMENT, Vec.ZERO);

            player.removeTag(MOVEMENT_THIS_TICK);
        });
    }

    @Override
    public Vec getKnownMovement(Entity entity) {
        return knownMovement(entity);
    }

    public static Vec knownMovement(Entity entity) {
        if (entity instanceof Player player) {
            var vehicle = player.getVehicle();

            if (vehicle == null || controllingPlayer(vehicle) == player) {
                return clientMovement(player);
            }

            entity = vehicle;
        }

        var driver = controllingPlayer(entity);
        return driver == null ? entity.getVelocity() : clientMovement(driver);
    }

    public static @Nullable Player controllingPlayer(Entity entity) {
        if (entity.getPassengers().isEmpty()) return null;

        if (entity.getEntityMeta() instanceof BoatMeta) {
            return entity.getPassengers().getFirst() instanceof Player player ? player : null;
        }

        var controller = entity.getTag(CONTROLLER);

        if (controller != null) {
            for (var passenger : entity.getPassengers()) {
                if (passenger instanceof Player player && player.getEntityId() == controller) return player;
            }
        }

        return null;
    }

    private static Vec clientMovement(Player player) {
        var knownMovement = player.getTag(KNOWN_MOVEMENT);

        return knownMovement == null ? Vec.ZERO : knownMovement.mul(MinecraftServer.TICK_PER_SECOND);
    }

    @Override
    public boolean isClimbing(LivingEntity entity) {
        if (entity instanceof Player player && player.getGameMode() == GameMode.SPECTATOR) return false;

        return BlockUtil.isClimbable(Objects.requireNonNull(entity.getInstance()), entity.getPosition());
    }

    @Override
    public @Nullable Block getLastClimbedBlock(LivingEntity entity) {
        var block = entity.getTag(LAST_CLIMBED_BLOCK);
        var position = entity.getTag(LAST_CLIMBED_POSITION);
        var instance = entity.getInstance();

        if (block == null || position == null || instance == null) return block;

        return new ChunkBlockGetter(instance, entity.getChunk(), block).getBlock(position);
    }

    @Override
    public void clearLastClimbedBlock(LivingEntity entity) {
        if (!entity.hasTag(LAST_CLIMBED_BLOCK) && !entity.hasTag(LAST_CLIMBED_POSITION)) return;

        entity.removeTag(LAST_CLIMBED_BLOCK);
        entity.removeTag(LAST_CLIMBED_POSITION);
    }
}
