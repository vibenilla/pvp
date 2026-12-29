package io.github.togar2.pvp.damage.combat;

import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.RegistryTags;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.damage.Damage;
import org.jspecify.annotations.Nullable;

public record CombatEntry(Damage damage, @Nullable String fallLocation, double fallDistance) {
    private static final Key IS_FALL = Key.key("minecraft:is_fall");
    private static final Key ALWAYS_MOST_SIGNIFICANT_FALL = Key.key("minecraft:always_most_significant_fall");

    public String getMessageFallLocation() {
        return this.fallLocation == null ? "generic" : this.fallLocation;
    }

    public double getFallDistance() {
        return this.isAlwaysSignificantFall() ? Float.MAX_VALUE : (float) this.fallDistance;
    }

    public boolean isCombat() {
        return this.damage.getAttacker() instanceof LivingEntity;
    }

    public @Nullable Entity getAttacker() {
        return this.damage.getAttacker();
    }

    public @Nullable Component getAttackerName() {
        var attacker = this.getAttacker();
        return attacker == null ? null : EntityUtil.getName(attacker);
    }

    boolean isFall() {
        var fall = MinecraftServer.getDamageTypeRegistry().getTag(IS_FALL);
        return RegistryTags.contains(fall, this.damage.getType()) || this.isAlwaysSignificantFall();
    }

    private boolean isAlwaysSignificantFall() {
        var alwaysSignificant = MinecraftServer.getDamageTypeRegistry().getTag(ALWAYS_MOST_SIGNIFICANT_FALL);
        return RegistryTags.contains(alwaysSignificant, this.damage.getType());
    }
}
