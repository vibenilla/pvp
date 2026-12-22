package io.github.togar2.pvp.player;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.PlayerInstanceEvent;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionAndRotationPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionStatusPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerRotationPacket;
import net.minestom.server.network.packet.client.play.ClientVehicleMovePacket;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.function.Consumer;

public record AcceptedMovement(Player player, Entity subject, Pos from, Pos to, boolean wasGrounded, boolean grounded,
                               boolean horizontalCollision) {
    private static final Tag<Pending> PENDING = Tag.Transient("pvp:pendingMovement");

    public static void listen(EventNode<? super PlayerInstanceEvent> node, Consumer<AcceptedMovement> listener) {
        node.addListener(PlayerPacketEvent.class, event -> {
            var player = event.getPlayer();
            var pending = player.getTag(PENDING);

            if (pending != null && pending.packet == event) {
                pending.listeners.add(listener);
                return;
            }

            if (pending != null) finish(player);

            if (player.isDead() || player.getLastReceivedTeleportId() != player.getLastSentTeleportId()) return;

            var movement = readMovement(event);

            if (movement != null) player.setTag(PENDING, new Pending(event, movement, listener));
        });
        node.addListener(PlayerMoveEvent.class, event -> {
            var movement = event.getPlayer().getTag(PENDING);

            if (movement != null) movement.move = event;
        });
        node.addListener(PlayerTickEvent.class, event -> finish(event.getPlayer()));
    }

    private static @Nullable AcceptedMovement readMovement(PlayerPacketEvent event) {
        var player = event.getPlayer();
        var vehicle = player.getVehicle();

        if (vehicle != null) {
            if (!(event.getPacket() instanceof ClientVehicleMovePacket move)) return null;

            return new AcceptedMovement(player, vehicle, vehicle.getPosition(), move.position(), vehicle.isOnGround(), move.onGround(), false);
        }

        var position = player.getPosition();
        var grounded = player.isOnGround();
        return switch (event.getPacket()) {
            case ClientPlayerPositionPacket move -> new AcceptedMovement(player, player, position,
                    position.withCoord(move.position()), grounded, move.onGround(), move.horizontalCollision());
            case ClientPlayerPositionAndRotationPacket move -> new AcceptedMovement(player, player, position,
                    move.position(), grounded, move.onGround(), move.horizontalCollision());
            case ClientPlayerRotationPacket move -> new AcceptedMovement(player, player, position,
                    position.withView(move.yaw(), move.pitch()), grounded, move.onGround(), move.horizontalCollision());
            case ClientPlayerPositionStatusPacket move -> new AcceptedMovement(player, player, position,
                    position, grounded, move.onGround(), move.horizontalCollision());
            default -> null;
        };
    }

    static void finish(Player player) {
        var pending = player.getTag(PENDING);

        if (pending == null) return;

        player.removeTag(PENDING);

        if (pending.packet.isCancelled() || player.isDead() || player.isRemoved() || player.getInstance() == null) return;
        if (pending.move != null && pending.move.isCancelled()) return;
        if (player.getLastReceivedTeleportId() != player.getLastSentTeleportId()) return;

        var movement = pending.movement;
        var subject = movement.subject();

        if (subject != player && subject != player.getVehicle()) return;
        if (!subject.getPosition().samePoint(movement.to())) return;

        if (subject == player && player instanceof CombatPlayerImpl combatPlayer) combatPlayer.acceptFlags(movement);

        for (var listener : pending.listeners) {
            listener.accept(movement);
        }
    }

    private static final class Pending {
        private final PlayerPacketEvent packet;
        private final AcceptedMovement movement;
        private final ArrayList<Consumer<AcceptedMovement>> listeners;
        private @Nullable PlayerMoveEvent move;

        private Pending(PlayerPacketEvent packet, AcceptedMovement movement, Consumer<AcceptedMovement> listener) {
            this.packet = packet;
            this.movement = movement;
            this.listeners = new ArrayList<>(3);
            this.listeners.add(listener);
        }
    }
}
