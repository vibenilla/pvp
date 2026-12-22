package io.github.togar2.pvp.feature.knockback;

import io.github.togar2.pvp.feature.state.VanillaPlayerStateFeature;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityVelocityEvent;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

public final class VehicleKnockback implements AutoCloseable {
    private static final Tag<VehicleKnockback> ACTIVE = Tag.Transient("pvp:vehicleKnockback");

    private final Entity vehicle;
    private final Player driver;
    private final @Nullable VehicleKnockback previous;
    private Vec velocity;

    private VehicleKnockback(Entity vehicle, Player driver) {
        this.vehicle = vehicle;
        this.driver = driver;
        this.velocity = vehicle.getVelocity();
        this.previous = vehicle.getTag(ACTIVE);
        vehicle.setTag(ACTIVE, this);
    }

    public static @Nullable VehicleKnockback begin(Entity target) {
        if (target instanceof Player) return null;

        var driver = VanillaPlayerStateFeature.controllingPlayer(target);
        return driver == null ? null : new VehicleKnockback(target, driver);
    }

    static Vec velocity(Entity target) {
        var active = target.getTag(ACTIVE);
        return active == null ? target.getVelocity() : active.velocity;
    }

    public static void setVelocity(Entity target, Vec velocity) {
        var active = target.getTag(ACTIVE);

        if (active == null) {
            target.setVelocity(velocity);
            return;
        }

        var event = new EntityVelocityEvent(target, velocity);
        EventDispatcher.callCancellable(event, () -> active.velocity = event.getVelocity());
    }

    public void send() {
        if (this.driver.getVehicle() != this.vehicle || this.vehicle.isRemoved()) return;

        this.driver.sendPacket(new EntityVelocityPacket(this.vehicle.getEntityId(), this.velocity.div(MinecraftServer.TICK_PER_SECOND)));
    }

    @Override
    public void close() {
        this.vehicle.setTag(ACTIVE, this.previous);
    }
}
