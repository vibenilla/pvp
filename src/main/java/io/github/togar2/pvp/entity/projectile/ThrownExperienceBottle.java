package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.entity.CombatExperienceOrb;
import io.github.togar2.pvp.utils.EffectUtil;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.item.ThrownExperienceBottleMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.worldevent.WorldEvent;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

public final class ThrownExperienceBottle extends CustomEntityProjectile implements ItemHoldingProjectile {
    public ThrownExperienceBottle(@Nullable Entity shooter) {
        super(shooter, EntityType.EXPERIENCE_BOTTLE);
        this.setAerodynamics(this.getAerodynamics().withGravity(0.07));
    }

    @Override
    public void setItem(ItemStack item) {
        ((ThrownExperienceBottleMeta) this.getEntityMeta()).setItem(item);
    }

    @Override
    public boolean onHit(Entity entity) {
        return this.shatter(this.getVelocity().mul(-1.0));
    }

    @Override
    public boolean onStuck() {
        return this.shatter(this.collisionDirection == null ? Vec.ZERO : this.collisionDirection.mul(-1.0));
    }

    private boolean shatter(Vec direction) {
        var instance = this.getInstance();

        if (instance == null) return true;

        var impact = this.getPosition();
        EffectUtil.sendNearby(instance, WorldEvent.PARTICLES_SPELL_POTION_SPLASH, impact.blockX(), impact.blockY(),
                impact.blockZ(), -13083194, 64.0, false);

        if (!this.isSilent()) {
            EffectUtil.sendNearby(instance, WorldEvent.SOUND_SPELL_POTION_SPLASH, impact.blockX(), impact.blockY(),
                    impact.blockZ(), 0, 64.0, false);
        }

        var random = ThreadLocalRandom.current();
        CombatExperienceOrb.award(instance, impact, direction, 3 + random.nextInt(5) + random.nextInt(5));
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
    protected int getUpdateInterval() {
        return 10;
    }
}
