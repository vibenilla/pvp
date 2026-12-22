package io.github.togar2.pvp.feature.item;

import io.github.togar2.pvp.feature.CombatFeature;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;

public interface ItemDropFeature extends CombatFeature {
    ItemDropFeature NO_OP = (player, stack) -> {};

    void drop(Player player, ItemStack stack);
}
