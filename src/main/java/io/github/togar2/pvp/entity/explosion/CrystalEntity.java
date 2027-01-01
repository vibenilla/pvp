package io.github.togar2.pvp.entity.explosion;

import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.feature.explosion.VanillaExplosionSupplier;
import io.github.togar2.pvp.utils.RegistryTags;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.metadata.other.EndCrystalMeta;
import net.minestom.server.instance.block.Block;

public class CrystalEntity extends Entity implements DamageableEntity {
    private final boolean fire;

    public CrystalEntity(boolean fire, boolean showingBottom) {
        super(EntityType.END_CRYSTAL);
        this.fire = fire;
        this.setNoGravity(true);
        this.hasPhysics = false;
        ((EndCrystalMeta) this.getEntityMeta()).setShowingBottom(showingBottom);
    }

    public CrystalEntity() {
        this(false, false);
    }

    @Override
    protected void movementTick() {}

    @Override
    public void update(long time) {
        if (this.fire && !this.instance.getBlock(this.position).compare(Block.FIRE)) {
            this.instance.setBlock(this.position, Block.FIRE);
        }
    }

    @Override
    public boolean damage(Damage damage) {
        var instance = this.instance;

        if (this.isRemoved() || instance == null) return false;

        var position = this.position;
        var attacker = damage.getAttacker();

        if (attacker != null && attacker.getEntityType() == EntityType.ENDER_DRAGON) return false;

        this.remove();
        var explosions = MinecraftServer.getDamageTypeRegistry().getTag(Key.key("minecraft:is_explosion"));

        if (instance.getExplosionSupplier() == null || RegistryTags.contains(explosions, damage.getType())) return true;

        var additionalData = CompoundBinaryTag.builder().putString("sourceEntity", this.getUuid().toString());

        if (attacker != null) {
            additionalData.putString("causingEntity", attacker.getUuid().toString());
        }

        if (instance.getExplosionSupplier() instanceof VanillaExplosionSupplier explosionSupplier) {
            explosionSupplier.createExplosion(position, 6.0F, additionalData.build(), this, attacker).apply(instance);
        } else {
            instance.explode((float) position.x(), (float) position.y(), (float) position.z(), 6.0F, additionalData.build());
        }

        return true;
    }
}
