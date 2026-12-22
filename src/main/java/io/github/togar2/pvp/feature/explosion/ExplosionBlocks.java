package io.github.togar2.pvp.feature.explosion;

import io.github.togar2.pvp.entity.projectile.CustomEntityProjectile;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

final class ExplosionBlocks {
    private static final Set<Block> RAILS = Set.of(Block.RAIL, Block.ACTIVATOR_RAIL, Block.DETECTOR_RAIL, Block.POWERED_RAIL);

    private ExplosionBlocks() {}

    static List<Point> collect(Instance instance, Point center, float radius, boolean wind, boolean wetAnchor, boolean protectRails) {
        var reached = new HashSet<Point>();
        var getter = new ChunkBlockGetter(instance, null, Block.AIR);
        var dimension = instance.getCachedDimensionType();
        var random = ThreadLocalRandom.current();

        for (var x = 0; x < 16; x++) {
            for (var y = 0; y < 16; y++) {
                for (var z = 0; z < 16; z++) {
                    if (x != 0 && x != 15 && y != 0 && y != 15 && z != 0 && z != 15) continue;

                    var direction = new Vec(x / 15.0F * 2.0F - 1.0F, y / 15.0F * 2.0F - 1.0F, z / 15.0F * 2.0F - 1.0F);
                    var step = direction.div(direction.length()).mul(0.3F);
                    var cursor = center.asVec();
                    var power = radius * (0.7F + random.nextFloat() * 0.6F);

                    while (power > 0.0F) {
                        var position = cursor.apply(Vec.Operator.FLOOR);

                        if (position.y() < dimension.minY() || position.y() >= dimension.maxY()
                            || position.x() < -30000000 || position.x() >= 30000000
                            || position.z() < -30000000 || position.z() >= 30000000 || !instance.isChunkLoaded(position)) break;

                        var block = getter.getBlock(position);
                        var spared = protectRails && (isRail(block) || isRail(getter.getBlock(position.add(0, 1, 0))));

                        if (wind) {
                            if (block.compare(Block.BEDROCK) || block.compare(Block.BARRIER)) break;
                        } else if (wetAnchor && position.sameBlock(center)) {
                            power -= (Block.WATER.explosionResistance() + 0.3F) * 0.3F;
                        } else if (!block.air() || block.fluid()) {
                            var fluid = block.fluid() ? Block.WATER.explosionResistance() : 0.0F;
                            var resistance = spared ? 0.0F : Math.max(block.explosionResistance(), fluid);
                            power -= (resistance + 0.3F) * 0.3F;
                        }

                        if (!spared && power > 0.0F) reached.add(position);

                        cursor = cursor.add(step);
                        power -= 0.22500001F;
                    }
                }
            }
        }

        return new ArrayList<>(reached);
    }

    static void destroy(Instance instance, List<Point> positions, CompoundBinaryTag data, float radius,
        @Nullable Entity source, @Nullable Entity attacker, ExplosionFeature feature, @Nullable ExplosionLootProvider provider) {
        var tnt = source != null && (source.getEntityType() == EntityType.TNT || source.getEntityType() == EntityType.TNT_MINECART);
        var decay = data.getBoolean("dropDecay", !tnt);
        var drop = data.getBoolean("dropBlocks", provider != null);
        var loot = provider == null ? (ExplosionLootProvider) ExplosionBlocks::basicDrop : provider;
        var owner = indirectSource(source, attacker);
        var drops = new ExplosionItems();

        for (var position : positions) {
            if (!instance.isChunkLoaded(position)) continue;

            var block = instance.getBlock(position);

            if (block.air()) continue;

            if (drop && !block.compare(Block.TNT)) {
                var context = new ExplosionLootProvider.Context(instance, position, block, source, owner, radius, decay);

                for (var stack : loot.getDrops(context)) {
                    drops.add(position, stack);
                }
            }

            instance.setBlock(position, Block.AIR);

            if (block.compare(Block.TNT) && data.getBoolean("tntExplodes", true)) {
                feature.primeExplosive(instance, position, new ExplosionFeature.IgnitionCause.Explosion(owner),
                    ThreadLocalRandom.current().nextInt(10, 30));
            }
        }

        drops.spawn(instance);
    }

    static void ignite(Instance instance, List<Point> positions) {
        var random = ThreadLocalRandom.current();

        for (var position : positions) {
            if (random.nextInt(3) != 0 || !instance.isChunkLoaded(position) || !instance.getBlock(position).air()) continue;
            if (position.blockY() <= instance.getCachedDimensionType().minY()) continue;

            var below = instance.getBlock(position.sub(0, 1, 0));

            if (!isSolidRender(below)) continue;

            var soul = below.compare(Block.SOUL_SAND) || below.compare(Block.SOUL_SOIL);
            instance.setBlock(position, soul ? Block.SOUL_FIRE : Block.FIRE);
        }
    }

    private static boolean isRail(Block block) {
        return RAILS.contains(block.defaultState());
    }

    private static boolean isSolidRender(Block block) {
        if (!block.occludes() || !(block.occlusionShape() instanceof ShapeImpl shape)) return false;

        var volume = 0.0;

        for (var box : shape.boundingBoxes()) {
            if (box.minX() < 0.0 || box.minY() < 0.0 || box.minZ() < 0.0
                || box.maxX() > 1.0 || box.maxY() > 1.0 || box.maxZ() > 1.0) return false;

            volume += box.width() * box.height() * box.depth();
        }

        return volume == 1.0;
    }

    private static @Nullable Entity indirectSource(@Nullable Entity source, @Nullable Entity attacker) {
        if (source instanceof LivingEntity) return source;
        if (source instanceof CustomEntityProjectile projectile && projectile.getShooter() instanceof LivingEntity owner) return owner;

        return source != null && source.getEntityType() == EntityType.TNT && attacker instanceof LivingEntity ? attacker : null;
    }

    private static List<ItemStack> basicDrop(ExplosionLootProvider.Context context) {
        if (context.decay() && ThreadLocalRandom.current().nextFloat() > 1.0F / context.radius()) return List.of();

        var material = Material.fromKey(context.block().key());
        return material == null ? List.of() : List.of(ItemStack.of(material));
    }
}
