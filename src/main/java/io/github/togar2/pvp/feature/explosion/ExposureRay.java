package io.github.togar2.pvp.feature.explosion;

import io.github.togar2.pvp.feature.fall.VanillaFallFeature;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.CollisionUtil;
import io.github.togar2.pvp.utils.ProjectileUtil;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

final class ExposureRay implements Block.Getter {
    private static final BoundingBox POWDER = new BoundingBox(1.0, 0.9F, 1.0, Vec.ZERO);
    private static final BoundingBox LAVA = new BoundingBox(1.0, 0.5, 1.0, Vec.ZERO);
    private static final BoundingBox BOTTOM = new BoundingBox(1.0, 0.125, 1.0, Vec.ZERO);
    private static final BoundingBox[] PLATFORM = {
        new BoundingBox(1.0, 0.125, 1.0, new Vec(0.0, 0.875, 0.0)),
        new BoundingBox(0.125, 1.0, 0.125, Vec.ZERO),
        new BoundingBox(0.125, 1.0, 0.125, new Vec(0.875, 0.0, 0.0)),
        new BoundingBox(0.125, 1.0, 0.125, new Vec(0.0, 0.0, 0.875)),
        new BoundingBox(0.125, 1.0, 0.125, new Vec(0.875, 0.0, 0.875))
    };

    private final Entity entity;
    private final ChunkBlockGetter blocks;
    private final Point center;
    private Vec start;
    private Vec movement;

    ExposureRay(Entity entity, Point center) {
        this.entity = entity;
        this.center = center;
        var instance = entity.getInstance();
        this.blocks = new ChunkBlockGetter(instance, instance.getChunkAt(entity.getPosition()), Block.STONE);
        this.start = center.asVec();
        this.movement = Vec.ZERO;
    }

    @Override
    public Block getBlock(int x, int y, int z, Condition condition) {
        var block = this.blocks.getBlock(x, y, z, condition);

        if (block.air()) return block;

        var bottom = this.entity.getPosition().y();

        if (block.compare(Block.SCAFFOLDING)) {
            var local = this.start.sub(x, y, z);

            if (bottom > y + 1.0 - 1.0E-5F && !this.entity.isSneaking()) {
                for (var part : PLATFORM) {
                    if (this.intersects(part, local)) return Block.STONE;
                }
            } else if (!"0".equals(block.getProperty("distance")) && "true".equals(block.getProperty("bottom"))
                && bottom > y - 1.0E-5F && this.intersects(BOTTOM, local)) {
                return Block.STONE;
            }

            return Block.AIR;
        }

        if (block.compare(Block.POWDER_SNOW)) {
            var distance = this.entity.getTag(VanillaFallFeature.FALL_DISTANCE);

            if (distance != null && distance > 2.5) return this.intersects(POWDER, this.start.sub(x, y, z)) ? Block.STONE : Block.AIR;
            if (this.entity.getEntityType() == EntityType.FALLING_BLOCK) return Block.STONE;

            return bottom > y + 1.0 - 1.0E-5F && !this.entity.isSneaking() && this.walksOnSnow() ? Block.STONE : Block.AIR;
        }

        if (block.compare(Block.LAVA) && this.entity.getEntityType() == EntityType.STRIDER
            && "0".equals(block.getProperty("level")) && bottom > y + 0.5 - 1.0E-5F
            && !this.blocks.getBlock(x, y + 1, z).compare(Block.LAVA)) {
            return this.intersects(LAVA, this.start.sub(x, y, z)) ? Block.STONE : Block.AIR;
        }

        return block;
    }

    boolean visible(Vec sample) {
        this.start = sample;
        this.movement = this.center.asVec().sub(sample);
        return CollisionUtil.hasLineOfSight(this, sample, this.center);
    }

    private boolean intersects(BoundingBox box, Vec local) {
        return ProjectileUtil.contains(box, local.add(this.movement.mul(0.001)))
            || ProjectileUtil.clip(box, local, this.movement) != null;
    }

    private boolean walksOnSnow() {
        var type = this.entity.getEntityType();
        return type == EntityType.RABBIT || type == EntityType.ENDERMITE || type == EntityType.SILVERFISH
            || type == EntityType.FOX || type == EntityType.FROSTBITE
            || this.entity instanceof LivingEntity living && living.getBoots().material() == Material.LEATHER_BOOTS;
    }
}
