package io.github.togar2.pvp.feature.explosion;

import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import org.jspecify.annotations.Nullable;

@FunctionalInterface
public interface ExplosionLootProvider {
    Iterable<ItemStack> getDrops(Context context);

    record Context(Instance instance, Point position, Block block, @Nullable Entity source,
        @Nullable Entity indirectSource, float radius, boolean decay) {}
}
