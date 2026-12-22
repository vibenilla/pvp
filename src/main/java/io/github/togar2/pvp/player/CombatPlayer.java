package io.github.togar2.pvp.player;

import io.github.togar2.pvp.feature.fall.VanillaFallFeature;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeInstance;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.potion.TimedPotion;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

public interface CombatPlayer {
    // Minestom methods
    @Nullable TimedPotion getEffect(PotionEffect effect);
    AttributeInstance getAttribute(Attribute attribute);
    boolean isSprinting();
    Pos getPosition();

    /**
     * Does not guarantee anything, the implementation uses Minestom physics logic which does not take into account many edge cases.
     * It is also quite performance intensive, not suitable for calling often.
     * @param ticks the amount of ticks to test for
     * @return true if the player will likely be on the ground in the given amount of ticks
     */
    boolean isOnGroundAfterTicks(int ticks);

    default double getJumpVelocity() {
        return this.getAttribute(Attribute.JUMP_STRENGTH).getValue();
    }

    default double getJumpBoostVelocityModifier() {
        var effect = this.getEffect(PotionEffect.JUMP_BOOST);
        return effect == null ? 0.0 : 0.1F * (effect.potion().amplifier() + 1.0F);
    }

    default void jump() {
        this.jump(this.getPosition());
    }

    private void jump(Pos origin) {
        var multiplier = 1.0F;

        if (this instanceof LivingEntity entity && entity.getInstance() != null) {
            var instance = entity.getInstance();
            multiplier = instance.getBlock(origin).jumpFactor();

            if (multiplier == 1.0F) {
                var support = VanillaFallFeature.getOnPos(entity, origin, origin, true, 0.500001F);
                multiplier = instance.getBlock(support).jumpFactor();
            }
        }

        var power = (float) this.getJumpVelocity() * multiplier + (float) this.getJumpBoostVelocityModifier();

        if (power <= 1.0E-5F) return;

        var ticksPerSecond = (double) MinecraftServer.TICK_PER_SECOND;
        this.setVelocityNoUpdate(velocity -> velocity.withY(Math.max(velocity.y(), power * ticksPerSecond)));

        if (this.isSprinting()) {
            var angle = origin.yaw() * (float) (Math.PI / 180.0);
            this.setVelocityNoUpdate(velocity -> velocity.add(-Math.sin(angle) * 0.2 * ticksPerSecond,
                    0.0, Math.cos(angle) * 0.2 * ticksPerSecond));
        }
    }

    default void afterSprintAttack() {
        this.setVelocityNoUpdate(velocity -> velocity.mul(0.6, 1, 0.6));
    }

    void setVelocityNoUpdate(Function<Vec, Vec> function);

    void sendImmediateVelocityUpdate();

    default void sendAttackKnockback(Vec beforeHit) {
        this.sendImmediateVelocityUpdate();
        this.setVelocityNoUpdate(velocity -> beforeHit);
    }

    default void withoutVelocityUpdate(Runnable action) {
        action.run();
    }

    static void withoutVelocityUpdate(LivingEntity entity, Runnable action) {
        if (entity instanceof CombatPlayer player) {
            player.withoutVelocityUpdate(action);
        } else {
            action.run();
        }
    }

    default boolean hasHorizontalCollision() {
        return false;
    }

    static void init(EventNode<Event> node) {
        AcceptedMovement.listen(node, movement -> {
            if (movement.subject() == movement.player() && movement.wasGrounded() && !movement.grounded()
                    && movement.to().y() > movement.from().y()
                    && movement.player() instanceof CombatPlayer combatPlayer) {
                combatPlayer.jump(movement.from());
            }
        });
    }
}
