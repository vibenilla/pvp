package io.github.togar2.pvp.entity.explosion;

import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.feature.explosion.VanillaExplosionSupplier;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.metadata.other.PrimedTntMeta;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

public final class TntEntity extends Entity implements DamageableEntity {
    private final @Nullable Entity causingEntity;
    private boolean exploded;

    public TntEntity(@Nullable Entity causingEntity) {
        super(EntityType.TNT);
        this.causingEntity = causingEntity;

        var angle = ThreadLocalRandom.current().nextDouble() * (float) (2.0 * Math.PI);
        this.setVelocity(new Vec(-Math.sin(angle) * 0.02, 0.2F, -Math.cos(angle) * 0.02)
            .mul(MinecraftServer.TICK_PER_SECOND));
        this.setFuse(80);
    }

    public int getFuse() {
        return ((PrimedTntMeta) this.getEntityMeta()).getFuseTime();
    }

    @Override
    public boolean damage(Damage damage) {
        return false;
    }

    public void setFuse(int fuse) {
        ((PrimedTntMeta) this.getEntityMeta()).setFuseTime(fuse);
    }

    @Override
    public void update(long time) {
        if (this.onGround) this.velocity = this.velocity.mul(0.7, -0.5, 0.7);

        var newFuse = this.getFuse() - 1;
        this.setFuse(newFuse);

        if (newFuse <= 0 && !this.exploded) {
            this.exploded = true;
            var instance = this.instance;
            var position = this.position;
            var boundingBox = this.boundingBox;

            if (instance.getExplosionSupplier() instanceof VanillaExplosionSupplier supplier) {
                var center = position.add(0.0, boundingBox.height() * 0.0625, 0.0);
                this.remove();
                supplier.createExplosion(center, 4.0F, null, this, this.causingEntity).apply(instance);
                return;
            }

            if (instance.getExplosionSupplier() != null) {
                var additionalData = CompoundBinaryTag.builder()
                        .putString("sourceEntity", this.getUuid().toString());

                if (this.causingEntity != null) {
                    additionalData.putString("causingEntity", this.causingEntity.getUuid().toString());
                }

                instance.explode(
                        (float) position.x(),
                        (float) (position.y() + boundingBox.height() * 0.0625),
                        (float) position.z(),
                        4.0F,
                        additionalData.build()
                );
            }

            this.remove();
        }
    }

    @Override
    public double getEyeHeight() {
        return 0.15;
    }
}
