package io.github.togar2.pvp.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.time.TimeUnit;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class EntityUtil {
    private static final Tag<Float> ABSORPTION = Tag.Float("pvp:absorption").defaultValue(0.0F);

    public static List<Entity> intersecting(Instance instance, BoundingBox bounds, @Nullable Entity excluded) {
        var result = new ArrayList<Entity>();
        var tracker = instance.getEntityTracker();
        var minimumX = CoordConversion.globalToChunk(bounds.minX() - 8.0);
        var minimumZ = CoordConversion.globalToChunk(bounds.minZ() - 8.0);
        var maximumX = CoordConversion.globalToChunk(bounds.maxX() + 8.0);
        var maximumZ = CoordConversion.globalToChunk(bounds.maxZ() + 8.0);

        if ((long) (maximumX - minimumX + 1) * (maximumZ - minimumZ + 1) > 1024L) {
            for (var entity : instance.getEntities()) {
                if (entity != excluded && intersects(bounds, entity)) result.add(entity);
            }

            return result;
        }

        for (var chunkX = minimumX; chunkX <= maximumX; chunkX++) {
            for (var chunkZ = minimumZ; chunkZ <= maximumZ; chunkZ++) {
                for (var entity : tracker.chunkEntities(chunkX, chunkZ, EntityTracker.Target.ENTITIES)) {
                    if (entity != excluded && intersects(bounds, entity)) result.add(entity);
                }
            }
        }

        return result;
    }

    private static boolean intersects(BoundingBox bounds, Entity entity) {
        if (entity.isRemoved() || entity instanceof Player player && player.getGameMode() == GameMode.SPECTATOR) return false;

        var position = entity.getPosition();
        var box = entity.getBoundingBox();
        var type = entity.getEntityType();
        var bottom = position.y() - (type == EntityType.WIND_CHARGE || type == EntityType.BREEZE_WIND_CHARGE ? 0.15F : 0.0);
        return position.x() + box.maxX() > bounds.minX() && position.x() + box.minX() < bounds.maxX()
                && bottom + box.maxY() > bounds.minY() && bottom + box.minY() < bounds.maxY()
                && position.z() + box.maxZ() > bounds.minZ() && position.z() + box.minZ() < bounds.maxZ();
    }

    public static float getAbsorption(LivingEntity entity) {
        return entity instanceof Player player ? player.getAdditionalHearts() : entity.getTag(ABSORPTION);
    }

    public static void setAbsorption(LivingEntity entity, float amount) {
        if (entity instanceof Player player) {
            player.setAdditionalHearts(amount);
        } else {
            entity.setTag(ABSORPTION, amount);
        }
    }

	public static void spawnItemAtLocation(Entity entity, ItemStack itemStack, double up) {
		if (itemStack.isAir()) return;

		ItemEntity item = new ItemEntity(itemStack);
		item.setPickupDelay(10, TimeUnit.SERVER_TICK); // Default 0.5 seconds
		item.setInstance(Objects.requireNonNull(entity.getInstance()), entity.getPosition().add(0, up, 0));
	}

    public static Component getName(Entity entity) {
        var name = entity.get(DataComponents.CUSTOM_NAME);

        if (name != null) {
            name = removeClickEvents(name);
        } else if (entity instanceof Player player) {
            name = player.getName();
        } else {
            name = Component.translatable(entity.getEntityType().translationKey());
        }

        var displayName = name;
        var team = entity instanceof LivingEntity living ? living.getTeam() : null;

        if (team != null) {
            var color = team.getTeamColor();
            displayName = Component.empty().append(team.getPrefix()).append(name).append(team.getSuffix());

            if (color != null) displayName = displayName.color(color.textColor());
        }

        displayName = displayName.hoverEvent(HoverEvent.showEntity(entity.getEntityType().key(), entity.getUuid(), name));

        if (entity instanceof Player player) {
            var username = player.getUsername();
            return displayName.insertion(username).clickEvent(ClickEvent.suggestCommand("/tell " + username + " "));
        }

        return displayName.insertion(entity.getUuid().toString());
    }

    private static Component removeClickEvents(Component name) {
        return name.clickEvent(null).children(name.children().stream().map(EntityUtil::removeClickEvents).toList());
    }

	public static void setLastDamage(LivingEntity livingEntity, Damage lastDamage) {
		// Use reflection to set lastDamage field
		try {
			Field field = LivingEntity.class.getDeclaredField("lastDamage");
			field.setAccessible(true);
			field.set(livingEntity, lastDamage);
		} catch (NoSuchFieldException | IllegalAccessException e) {
			e.printStackTrace();
		}
	}

    public static boolean canHarmPlayer(Player attacker, Player target) {
        var team = attacker.getTeam();
        return team == null || team != target.getTeam() || team.isAllowFriendlyFire();
    }
}
