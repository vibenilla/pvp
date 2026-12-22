package io.github.togar2.pvp.feature;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;
import net.minestom.server.tag.Taggable;

import java.util.Locale;

public enum CombatRule {
    NATURAL_REGENERATION(true),
    HUNGER(true),
    HEALTH_INDICATORS(false),
    DEATH_DROPS(true),
    ATTRIBUTE_SWAP(true),
    OLD_PEARLS(true),
    POSITION_SYNC_EVERY_TICK(false),
    FAST_CRYSTALS(false),
    SHIELD_STUNNING(false),
    SHIELD_DELAY_COMPENSATION(false),
    SHIELD_RESYNC(false),
    OPTIMAL_EAT(false),
    SYNC_PROJECTILES(false),
    PROJECTILE_ACCURACY(false),
    ANTI_GHOST(false),
    EXP_ORB_MERGING(false),
    FAST_TRACKING(false);

    private final boolean defaultValue;
    private final Tag<Boolean> override;

    CombatRule(boolean defaultValue) {
        this.defaultValue = defaultValue;
        this.override = Tag.Transient("pvp:rule/" + this.name().toLowerCase(Locale.ROOT));
    }

    public static int latencyTicks(Player player) {
        return (int) Math.ceil(Math.max(0.0, player.getLatency() - 49.0) / (2.0 * MinecraftServer.TICK_MS));
    }

    public boolean on(Entity entity) {
        var value = entity.getTag(this.override);

        if (value != null) return value;

        var instance = entity.getInstance();
        return instance == null ? this.defaultValue : this.on(instance);
    }

    public boolean on(Taggable target) {
        if (target instanceof Entity entity) return this.on(entity);

        var value = target.getTag(this.override);
        return value == null ? this.defaultValue : value;
    }

    public void set(Taggable target, boolean enabled) {
        target.setTag(this.override, enabled);
    }

    public void clear(Taggable target) {
        target.removeTag(this.override);
    }
}
