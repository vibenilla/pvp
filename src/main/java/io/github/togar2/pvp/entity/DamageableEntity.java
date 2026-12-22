package io.github.togar2.pvp.entity;

import net.minestom.server.entity.damage.Damage;

public interface DamageableEntity {
    boolean damage(Damage damage);
}
