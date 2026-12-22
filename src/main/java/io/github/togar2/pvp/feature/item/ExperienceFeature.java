package io.github.togar2.pvp.feature.item;

import io.github.togar2.pvp.feature.CombatFeature;
import net.minestom.server.entity.Player;

public interface ExperienceFeature extends CombatFeature {
    ExperienceFeature NO_OP = (player, amount) -> {};

    void collect(Player player, int amount);
}
