package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.explosion.VanillaExplosionSupplier;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.Aerodynamics;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import org.jspecify.annotations.Nullable;

public final class WindCharge extends CustomEntityProjectile {
    private final FallFeature fallFeature;
    private final EnchantmentFeature enchantmentFeature;
    private int noDeflectTicks;

    public WindCharge(@Nullable Entity shooter, FallFeature fallFeature) {
        this(shooter, fallFeature, EnchantmentFeature.NO_OP);
    }

    public WindCharge(@Nullable Entity shooter, FallFeature fallFeature, EnchantmentFeature enchantmentFeature) {
        super(shooter, EntityType.WIND_CHARGE);
        this.fallFeature = fallFeature;
        this.enchantmentFeature = enchantmentFeature;
        this.noDeflectTicks = 5;
        this.setBoundingBox(0.3125, 0.3125, 0.3125);
        this.setNoGravity(true);
        this.setAerodynamics(new Aerodynamics(0.0, 1.0, 1.0));
    }

    @Override
    public void tick(long time) {
        if (this.instance != null && this.position.blockY() > this.instance.getCachedDimensionType().maxY() + 29) {
            this.explode(this.position);
            this.remove();
            return;
        }

        super.tick(time);

        if (this.noDeflectTicks > 0) this.noDeflectTicks--;
    }

    @Override
    public boolean onHit(Entity entity) {
        var owner = this.getShooter() instanceof LivingEntity living ? living : null;
        var damaged = this.damageTarget(entity, new Damage(DamageType.WIND_CHARGE, this, owner, null, 1.0F));

        if (damaged && entity instanceof LivingEntity target && owner != null) {
            this.enchantmentFeature.onProjectileHit(owner, target, VanillaTridentFeature.attackWeapon(owner));
        }

        this.explode(this.getPosition());
        return true;
    }

    @Override
    public boolean onStuck() {
        var position = this.getPosition();
        this.explode(this.collisionDirection == null ? position : position.sub(this.collisionDirection.mul(0.25)));
        return true;
    }

    @Override
    protected double hitboxYOffset() {
        return -0.15F;
    }

    @Override
    protected boolean canHit(Entity entity) {
        return entity.getEntityType() != EntityType.WIND_CHARGE && entity.getEntityType() != EntityType.BREEZE_WIND_CHARGE
            && entity.getEntityType() != EntityType.END_CRYSTAL && super.canHit(entity);
    }

    @Override
    protected int getUpdateInterval() {
        return 10;
    }

    public boolean deflect(@Nullable Entity entity) {
        if (this.noDeflectTicks > 0) return false;

        this.setShooter(entity);

        if (entity != null) this.setVelocity(entity.getPosition().direction().mul(MinecraftServer.TICK_PER_SECOND));

        return true;
    }

    private void explode(Point center) {
        var instance = this.getInstance();

        if (instance != null) VanillaExplosionSupplier.windBurst(instance, this, center, 1.2F, 1.22F, this.fallFeature);
    }
}
