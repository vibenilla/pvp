package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.enchantment.CombatEnchantments;
import io.github.togar2.pvp.feature.CombatFeatures;
import io.github.togar2.pvp.feature.FeatureType;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.EntityPositionAndRotationPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
public final class ArrowTest {
    @Test
    public void piercingArrowHitsSeveralTargetsInOneTick(Env env) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .build();

        var instance = env.createFlatInstance();
        var first = new LivingEntity(EntityType.ZOMBIE);
        first.setInstance(instance, new Pos(8.0, 40.0, 7.5)).join();
        first.setHealth(20.0F);
        var second = new LivingEntity(EntityType.ZOMBIE);
        second.setInstance(instance, new Pos(8.0, 40.0, 8.5)).join();
        second.setHealth(20.0F);

        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setPiercingLevel((byte) 1);
        arrow.setInstance(instance, new Pos(8.0, 41.0, 6.0)).join();
        arrow.setVelocity(new Vec(0.0, 0.0, 3.0 * ServerFlag.SERVER_TICKS_PER_SECOND));

        env.tick();

        assertTrue(first.getHealth() < 20.0F, "first target health " + first.getHealth());
        assertTrue(second.getHealth() < 20.0F, "second target health " + second.getHealth());
    }

    @Test
    public void arrowKeepsItsHeadingAcrossTheYawWrap(Env environment) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .build();

        var instance = environment.createFlatInstance();
        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setInstance(instance, new Pos(8.0, 60.0, 8.0)).join();
        arrow.shootFromRotation(0.0F, 180.0F, 0.0F, 3.0, 0.0);
        arrow.setVelocity(arrow.getVelocity().add(0.3 * ServerFlag.SERVER_TICKS_PER_SECOND, 0.0, 0.0));

        for (var tick = 0; tick < 6; tick++) {
            environment.tick();
            var yaw = arrow.getPosition().yaw();
            assertTrue(Math.abs(Math.abs(yaw) - 180.0F) < 10.0F, "tick " + tick + " yaw " + yaw);
        }
    }

    @Test
    public void stuckArrowPoseIsSentEvenWhenASyncIsDue(Env environment) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .build();

        var instance = environment.createFlatInstance();
        var connection = environment.createConnection();
        connection.connect(instance, new Pos(8.0, 41.0, 12.0));

        for (var y = 40; y <= 44; y++) {
            for (var x = 6; x <= 10; x++) {
                instance.setBlock(x, y, 0, Block.STONE);
            }
        }

        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setInstance(instance, new Pos(8.5, 41.7, 3.5)).join();
        arrow.shootFromRotation(0.0F, 180.0F, 0.0F, 3.0, 0.0);
        var teleports = connection.trackIncoming(EntityTeleportPacket.class);
        arrow.synchronizeNextTick();

        environment.tick();

        assertTrue(arrow.isStuck());
        var pose = teleports.collect().stream()
                .filter(packet -> packet.entityId() == arrow.getEntityId())
                .reduce((firstPacket, secondPacket) -> secondPacket)
                .orElseThrow(() -> new AssertionError("no teleport for the stuck arrow"));
        assertTrue(Math.abs(pose.position().z() - arrow.getPosition().z()) < 1.0E-6, "position " + pose.position());
        assertTrue(Math.abs(Math.abs(pose.position().yaw()) - 180.0F) < 2.0F, "yaw " + pose.position().yaw());
    }

    @Test
    public void farBlockHitSendsNoRelativeMoveAfterTheTeleport(Env environment) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .build();

        var instance = environment.createFlatInstance();
        var connection = environment.createConnection();
        var viewer = connection.connect(instance, new Pos(8.0, 41.0, 2.0));

        for (var y = 40; y <= 44; y++) {
            for (var x = 6; x <= 10; x++) {
                instance.setBlock(x, y, 20, Block.STONE);
            }
        }

        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setInstance(instance, new Pos(8.5, 42.0, 3.5)).join();
        arrow.addViewer(viewer);
        arrow.shootFromRotation(0.0F, 0.0F, 0.0F, 3.0, 0.0);

        var teleports = connection.trackIncoming(EntityTeleportPacket.class);
        var moves = connection.trackIncoming(EntityPositionAndRotationPacket.class);

        for (var tick = 0; tick < 20 && !arrow.isStuck(); tick++) {
            environment.tick();
        }

        assertTrue(arrow.isStuck());
        assertTrue(teleports.collect().stream().anyMatch(packet -> packet.entityId() == arrow.getEntityId()));
        assertFalse(moves.collect().stream().anyMatch(packet -> packet.entityId() == arrow.getEntityId()));
    }

    @Test
    public void explosionDoesNotPushAStuckArrow(Env environment) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .add(CombatFeatures.VANILLA_FALL)
                .add(CombatFeatures.VANILLA_EXPLOSION)
                .build();

        var instance = environment.createFlatInstance();
        instance.setExplosionSupplier(featureSet.get(FeatureType.EXPLOSION).getExplosionSupplier());
        var connection = environment.createConnection();
        connection.connect(instance, new Pos(8.0, 41.0, 12.0));

        for (var y = 40; y <= 44; y++) {
            for (var x = 6; x <= 10; x++) {
                instance.setBlock(x, y, 0, Block.STONE);
            }
        }

        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setInstance(instance, new Pos(8.5, 41.7, 3.5)).join();
        arrow.shootFromRotation(0.0F, 180.0F, 0.0F, 3.0, 0.0);
        environment.tick();
        assertTrue(arrow.isStuck());
        var position = arrow.getPosition();

        var velocities = connection.trackIncoming(EntityVelocityPacket.class);
        instance.explode(8.5F, 42.0F, 3.0F, 4.0F, CompoundBinaryTag.builder()
                .putBoolean("breakBlocks", false)
                .build());
        environment.tick();

        assertEquals(Vec.ZERO, arrow.getVelocity());
        assertEquals(position, arrow.getPosition());
        assertFalse(velocities.collect().stream().anyMatch(packet -> packet.entityId() == arrow.getEntityId()));
    }

    @Test
    public void explosionPushesAFlyingArrow(Env environment) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.empty()
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_EFFECT)
                .add(CombatFeatures.VANILLA_FALL)
                .add(CombatFeatures.VANILLA_EXPLOSION)
                .build();

        var instance = environment.createFlatInstance();
        instance.setExplosionSupplier(featureSet.get(FeatureType.EXPLOSION).getExplosionSupplier());
        var arrow = new Arrow(null, featureSet.get(FeatureType.EFFECT), featureSet.get(FeatureType.ENCHANTMENT));
        arrow.setInstance(instance, new Pos(8.5, 60.0, 8.5)).join();

        instance.explode(8.5F, 60.0F, 10.5F, 4.0F);

        assertTrue(arrow.getVelocity().z() < 0.0);
    }
}
