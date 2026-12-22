package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.item.SnowballMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.jspecify.annotations.Nullable;

public class Snowball extends CustomEntityProjectile implements ItemHoldingProjectile {
    private final EnchantmentFeature enchantmentFeature;

    public Snowball(@Nullable Entity shooter) {
        this(shooter, EnchantmentFeature.NO_OP);
    }

    public Snowball(@Nullable Entity shooter, EnchantmentFeature enchantmentFeature) {
        super(shooter, EntityType.SNOWBALL);
        this.enchantmentFeature = enchantmentFeature;
        this.setItem(ItemStack.of(Material.SNOWBALL));
    }

    @Override
    public boolean onHit(Entity entity) {
        var damage = entity.getEntityType() == EntityType.BLAZE ? 3.0F : 0.0F;
        var shooter = this.getShooter();
        var damaged = this.damageTarget(entity, new Damage(DamageType.THROWN, this, shooter, null, damage));

        if (damaged && damage > 0.0F && entity instanceof LivingEntity target && shooter instanceof LivingEntity owner) {
            this.enchantmentFeature.onProjectileHit(owner, target, ((SnowballMeta) this.getEntityMeta()).getItem());
        }

        this.triggerStatus((byte) 3);

        return true;
    }

    @Override
    public boolean onStuck() {
        this.triggerStatus((byte) 3); // Snowball particles

        return true;
    }

    @Override
    protected boolean shouldUpdateVelocityBeforeMovement() {
        return true;
    }

    @Override
    protected double getWaterInertia() {
        return 0.8;
    }

    @Override
    public void setItem(ItemStack item) {
        ((SnowballMeta) this.getEntityMeta()).setItem(item);
    }

    @Override
    protected int getUpdateInterval() {
        return 10;
    }
}
