package io.github.togar2.pvp.feature.attack;

import io.github.togar2.pvp.enchantment.CombatEnchantments;
import io.github.togar2.pvp.feature.CombatFeatures;
import io.github.togar2.pvp.utils.CombatVersion;
import java.util.ArrayList;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.player.PlayerStabEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionPacket;
import net.minestom.server.network.packet.client.play.ClientTeleportConfirmPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
public final class VanillaSpearFeatureTest {
    @Test
    public void jabRequiresTheAttackCharge(Env env) {
        CombatEnchantments.registerAll();
        var node = CombatFeatures.empty()
                .version(CombatVersion.MODERN)
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_KNOCKBACK)
                .add(CombatFeatures.VANILLA_ATTACK_COOLDOWN)
                .add(CombatFeatures.VANILLA_SPEAR)
                .build()
                .createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var attacker = env.createPlayer(instance, new Pos(0.0, 40.0, 0.0));
            attacker.setGameMode(GameMode.SURVIVAL);
            attacker.setItemInMainHand(ItemStack.of(Material.NETHERITE_SPEAR));
            env.tick();

            var target = new LivingEntity(EntityType.ZOMBIE);
            target.setInstance(instance, new Pos(0.0, 40.0, 2.5)).join();
            target.setHealth(20.0F);
            var damages = env.trackEvent(EntityDamageEvent.class, EventFilter.ENTITY, target);

            EventDispatcher.call(new PlayerStabEvent(attacker));
            assertEquals(20.0F, target.getHealth());

            for (var tick = 0; tick < 23; tick++) env.tick();

            EventDispatcher.call(new PlayerStabEvent(attacker));
            assertTrue(target.getHealth() < 20.0F);
            env.tick();
            EventDispatcher.call(new PlayerStabEvent(attacker));

            damages.assertCount(1);
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    @Test
    public void jabStopsAtTheFirstBlock(Env env) {
        CombatEnchantments.registerAll();
        var node = CombatFeatures.empty()
                .version(CombatVersion.MODERN)
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_KNOCKBACK)
                .add(CombatFeatures.VANILLA_ATTACK_COOLDOWN)
                .add(CombatFeatures.VANILLA_SPEAR)
                .build()
                .createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var attacker = env.createPlayer(instance, new Pos(8.5, 40.0, 8.5));
            attacker.setGameMode(GameMode.SURVIVAL);
            attacker.setItemInMainHand(ItemStack.of(Material.NETHERITE_SPEAR));

            for (var y = 40; y <= 42; y++) instance.setBlock(8, y, 10, Block.STONE);

            for (var tick = 0; tick < 24; tick++) env.tick();

            var target = new LivingEntity(EntityType.ZOMBIE);
            target.setInstance(instance, new Pos(8.5, 40.0, 11.5)).join();
            target.setHealth(20.0F);
            var damages = env.trackEvent(EntityDamageEvent.class, EventFilter.ENTITY, target);

            EventDispatcher.call(new PlayerStabEvent(attacker));
            assertEquals(20.0F, target.getHealth());

            for (var y = 40; y <= 42; y++) instance.setBlock(8, y, 10, Block.AIR);

            for (var tick = 0; tick < 23; tick++) env.tick();

            EventDispatcher.call(new PlayerStabEvent(attacker));
            damages.assertCount(1);
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    @Test
    public void jabAppliesFireAspect(Env env) {
        CombatEnchantments.registerAll();
        var node = CombatFeatures.modernVanilla().createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var attacker = env.createPlayer(instance, new Pos(0.0, 40.0, 0.0));
            attacker.setGameMode(GameMode.SURVIVAL);
            attacker.setItemInMainHand(ItemStack.of(Material.NETHERITE_SPEAR).with(
                    DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY.with(Enchantment.FIRE_ASPECT, 2)
            ));

            for (var tick = 0; tick < 30; tick++) env.tick();

            var target = new LivingEntity(EntityType.ZOMBIE);
            target.setInstance(instance, new Pos(0.0, 40.0, 2.5)).join();
            target.setHealth(20.0F);

            EventDispatcher.call(new PlayerStabEvent(attacker));

            assertTrue(target.getHealth() < 20.0F);
            assertEquals(160, target.getFireTicks());
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    @Test
    public void offhandChargeUsesMainHandEnchantments(Env env) {
        var sharpness = EnchantmentList.EMPTY.with(Enchantment.SHARPNESS, 5);
        var sword = ItemStack.of(Material.NETHERITE_SWORD);
        var spear = ItemStack.of(Material.NETHERITE_SPEAR);

        var plain = this.offhandCharge(env, sword, spear);
        assertEquals(plain + 3.0F, this.offhandCharge(env, sword.with(DataComponents.ENCHANTMENTS, sharpness), spear));
        assertEquals(plain, this.offhandCharge(env, sword, spear.with(DataComponents.ENCHANTMENTS, sharpness)));
    }

    private float offhandCharge(Env env, ItemStack mainHand, ItemStack offHand) {
        CombatEnchantments.registerAll();
        var node = CombatFeatures.modernVanilla().createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var attacker = env.createPlayer(instance, new Pos(0.0, 40.0, 0.0));
            attacker.setGameMode(GameMode.SURVIVAL);
            attacker.setItemInMainHand(mainHand);
            attacker.setItemInOffHand(offHand);

            for (var tick = 0; tick < 30; tick++) env.tick();

            attacker.addPacketToQueue(new ClientTeleportConfirmPacket(attacker.getLastSentTeleportId(), attacker.getPosition()));
            attacker.addPacketToQueue(new ClientUseItemPacket(PlayerHand.OFF, 1, 0.0F, 0.0F));
            attacker.interpretPacketQueue();

            var target = new LivingEntity(EntityType.ZOMBIE);
            var amounts = new ArrayList<Float>();
            target.eventNode().addListener(EntityDamageEvent.class, event -> amounts.add(event.getDamage().getAmount()));
            target.setNoGravity(true);
            target.setInstance(instance, new Pos(0.0, 40.0, 12.0)).join();

            for (var tick = 0; tick < 40 && amounts.isEmpty(); tick++) {
                var z = Math.max(0, tick - 15) * 0.5;
                attacker.addPacketToQueue(new ClientPlayerPositionPacket(new Pos(0.0, 40.0, z), true, false));
                attacker.interpretPacketQueue();
                env.tick();
            }

            return amounts.getFirst();
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }
}
