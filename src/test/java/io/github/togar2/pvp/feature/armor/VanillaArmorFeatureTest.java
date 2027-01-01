package io.github.togar2.pvp.feature.armor;

import io.github.togar2.pvp.enchantment.CombatEnchantments;
import io.github.togar2.pvp.feature.CombatFeatures;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import io.github.togar2.pvp.utils.CombatVersion;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.registry.RegistryKey;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnvTest
public final class VanillaArmorFeatureTest {
    @Test
    public void breachReducesTheAbsorbedFraction(Env env) {
        CombatEnchantments.registerAll();
        var armorFeature = CombatFeatures.empty()
                .version(CombatVersion.MODERN)
                .add(CombatFeatures.VANILLA_ENCHANTMENT)
                .add(CombatFeatures.VANILLA_ARMOR)
                .build()
                .get(FeatureType.ARMOR);

        var instance = env.createFlatInstance();
        var victim = new LivingEntity(EntityType.ZOMBIE);
        victim.setInstance(instance, new Pos(0.0, 40.0, 0.0)).join();
        victim.getAttribute(Attribute.ARMOR).setBaseValue(20.0);
        victim.getAttribute(Attribute.ARMOR_TOUGHNESS).setBaseValue(12.0);

        var attacker = new LivingEntity(EntityType.ZOMBIE);
        attacker.setInstance(instance, new Pos(0.0, 40.0, 1.0)).join();
        var damageType = MinecraftServer.getDamageTypeRegistry().get(DamageType.PLAYER_ATTACK);

        attacker.setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        assertEquals(2.8F, armorFeature.getDamageWithProtection(victim, damageType, 10.0F, attacker), 1.0E-3);

        attacker.setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD).with(
                DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY.with(Enchantment.BREACH, 4)
        ));
        assertEquals(8.8F, armorFeature.getDamageWithProtection(victim, damageType, 10.0F, attacker), 1.0E-3);
    }

    @Test
    public void breachAppliesToThorns(Env env) {
        assertEquals(3.328F, this.breachDamage(env, DamageType.THORNS, true), 1.0E-2);
    }

    @Test
    public void breachDoesNotApplyToIndirectDamage(Env env) {
        assertEquals(0.928F, this.breachDamage(env, DamageType.PLAYER_EXPLOSION, false), 1.0E-2);
    }

    @Test
    public void riptideAttackIgnoresTheHeldItem(Env env) {
        CombatEnchantments.registerAll();
        var featureSet = CombatFeatures.modernVanilla();
        var node = featureSet.createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var victim = this.createVictim(instance);
            var player = env.createPlayer(instance, new Pos(0.0, 40.0, 1.0));
            player.setTag(VanillaTridentFeature.RIPTIDE_ITEM, ItemStack.of(Material.TRIDENT));
            player.getPlayerMeta().setInRiptideSpinAttack(true);
            player.setItemInMainHand(this.breachMace());

            featureSet.get(FeatureType.ATTACK).performAttack(player, victim);

            assertEquals(2.112F, 20.0F - victim.getHealth(), 1.0E-2);
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    private float breachDamage(Env env, RegistryKey<DamageType> type, boolean direct) {
        CombatEnchantments.registerAll();
        var node = CombatFeatures.modernVanilla().createNode();
        MinecraftServer.getGlobalEventHandler().addChild(node);

        try {
            var instance = env.createFlatInstance();
            var victim = this.createVictim(instance);
            var attacker = new LivingEntity(EntityType.ZOMBIE);
            attacker.setInstance(instance, new Pos(0.0, 40.0, 1.0)).join();
            attacker.setItemInMainHand(this.breachMace());

            victim.damage(new Damage(type, direct ? attacker : null, attacker, null, 4.0F));
            return 20.0F - victim.getHealth();
        } finally {
            MinecraftServer.getGlobalEventHandler().removeChild(node);
        }
    }

    private LivingEntity createVictim(Instance instance) {
        var victim = new LivingEntity(EntityType.ZOMBIE);
        victim.setInstance(instance, new Pos(0.0, 40.0, 0.0)).join();
        victim.setHealth(20.0F);
        victim.getAttribute(Attribute.ARMOR).setBaseValue(20.0);
        victim.getAttribute(Attribute.ARMOR_TOUGHNESS).setBaseValue(12.0);
        return victim;
    }

    private ItemStack breachMace() {
        return ItemStack.of(Material.MACE).with(
                DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY.with(Enchantment.BREACH, 4)
        );
    }
}
