package io.github.togar2.pvp.feature.explosion;

import net.kyori.adventure.sound.Sound;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.BlockActionPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.utils.PacketSendingUtils;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

final class WindTrigger {
    private static final int[][] FLAMES = {
        {8, 16, 8}, {8, 8, 8}, {6, 7, 8, 10, 8, 7}, {8, 5, 10, 6, 7, 8, 9, 8, 7},
        {7, 5, 9, 10, 7, 9, 6, 7, 6, 9, 8, 6}
    };

    private WindTrigger() {}

    static void activate(Instance instance, Point position) {
        if (!instance.isChunkLoaded(position)) return;

        var block = instance.getBlock(position);

        if (block.air()) return;

        var name = block.key().value();
        var powered = "true".equals(block.getProperty("powered"));

        if (block.compare(Block.LEVER)) {
            instance.setBlock(position, block.withProperty("powered", Boolean.toString(!powered)));
            sound(instance, position, SoundEvent.BLOCK_LEVER_CLICK, 0.3F, powered ? 0.5F : 0.6F);
        } else if (block.compare(Block.BELL)) {
            var direction = switch (block.getProperty("facing")) {
                case "north" -> 2;
                case "south" -> 3;
                case "west" -> 4;
                default -> 5;
            };
            var packet = new BlockActionPacket(position, (byte) 1, (byte) direction, block);
            PacketSendingUtils.sendGroupedPacket(instance.getPlayers(), packet,
                player -> player.getPosition().distanceSquared(position) < 4096.0);
            sound(instance, position, SoundEvent.BLOCK_BELL_USE, 2.0F, 1.0F);
        } else if (name.endsWith("candle") || name.endsWith("candle_cake")) {
            if ("true".equals(block.getProperty("lit"))) extinguish(instance, position, block);
        } else if (!powered && name.endsWith("_button")) {
            var stone = block.compare(Block.STONE_BUTTON) || block.compare(Block.POLISHED_BLACKSTONE_BUTTON);
            var prefix = stone ? "stone_" : soundPrefix(name, false);
            instance.setBlock(position, block.withProperty("powered", "true"));
            sound(instance, position, lookup(prefix + "button.click_on"), 1.0F, 1.0F);
            scheduleRelease(instance, position, block, prefix, stone);
        } else if (!powered && (name.endsWith("_door") || name.endsWith("_trapdoor") || name.endsWith("_fence_gate"))) {
            if (name.startsWith("iron_") || name.startsWith("golden_") || "upper".equals(block.getProperty("half"))) return;

            var open = !Boolean.parseBoolean(block.getProperty("open"));
            var gate = name.endsWith("_fence_gate");
            var door = name.endsWith("_door");
            var kind = gate ? "fence_gate" : door ? "door" : "trapdoor";
            instance.setBlock(position, block.withProperty("open", Boolean.toString(open)));

            if (door) {
                var above = position.add(0, 1, 0);
                var upper = instance.getBlock(above);

                if (upper.compare(block) && "upper".equals(upper.getProperty("half"))) {
                    instance.setBlock(above, upper.withProperty("open", Boolean.toString(open)));
                }
            }

            var event = lookup(soundPrefix(name, gate) + kind + (open ? ".open" : ".close"));
            sound(instance, position, event, 1.0F, ThreadLocalRandom.current().nextFloat() * 0.1F + 0.9F);
        }
    }

    private static void scheduleRelease(Instance instance, Point position, Block button, String prefix, boolean stone) {
        instance.scheduler().scheduleTask(() -> {
            if (!instance.isChunkLoaded(position)) return;

            var current = instance.getBlock(position);

            if (!current.compare(button) || !"true".equals(current.getProperty("powered"))) return;

            if (!stone && arrowHolding(instance, position, current)) {
                scheduleRelease(instance, position, current, prefix, false);
                return;
            }

            instance.setBlock(position, current.withProperty("powered", "false"));
            sound(instance, position, lookup(prefix + "button.click_off"), 1.0F, 1.0F);
        }, TaskSchedule.tick(stone ? 20 : 30), TaskSchedule.stop());
    }

    private static boolean arrowHolding(Instance instance, Point position, Block button) {
        var facing = button.getProperty("facing");
        var eastWest = "east".equals(facing) || "west".equals(facing);
        var wall = "wall".equals(button.getProperty("face"));
        var width = eastWest ? wall ? 1 : 4 : 6;
        var depth = eastWest ? 6 : wall ? 1 : 4;
        var shape = new BoundingBox(width / 16.0, (wall ? 4 : 1) / 16.0, depth / 16.0);
        var x = wall && eastWest ? ("east".equals(facing) ? 0.5 : 15.5) : 8.0;
        var z = wall && !eastWest ? ("south".equals(facing) ? 0.5 : 15.5) : 8.0;
        var y = wall ? 6.0 : "ceiling".equals(button.getProperty("face")) ? 15.0 : 0.0;
        var origin = position.add(x / 16.0, y / 16.0, z / 16.0);

        for (var entity : instance.getNearbyEntities(origin, 2.0)) {
            var type = entity.getEntityType();

            if ((type == EntityType.ARROW || type == EntityType.SPECTRAL_ARROW || type == EntityType.TRIDENT)
                && shape.intersectEntity(origin, entity)) return true;
        }

        return false;
    }

    private static void extinguish(Instance instance, Point position, Block block) {
        instance.setBlock(position, block.withProperty("lit", "false"));
        var count = block.getProperty("candles");
        var offsets = FLAMES[count == null ? 0 : Integer.parseInt(count)];

        for (var index = 0; index < offsets.length; index += 3) {
            var flame = position.add(offsets[index] / 16.0, offsets[index + 1] / 16.0, offsets[index + 2] / 16.0);
            var packet = new ParticlePacket(Particle.SMOKE, false, false, flame.x(), flame.y(), flame.z(),
                0.0F, 0.1F, 0.0F, 1.0F, 0);
            PacketSendingUtils.sendGroupedPacket(instance.getPlayers(), packet,
                player -> player.getPosition().distanceSquared(flame) < 1024.0);
        }

        sound(instance, position, SoundEvent.BLOCK_CANDLE_EXTINGUISH, 1.0F, 1.0F);
    }

    private static String soundPrefix(String name, boolean gate) {
        if (name.contains("copper")) return "copper_";
        if (name.startsWith("crimson_") || name.startsWith("warped_")) return "nether_wood_";
        if (name.startsWith("cherry_")) return "cherry_wood_";
        if (name.startsWith("bamboo_")) return "bamboo_wood_";

        return gate ? "" : "wooden_";
    }

    private static SoundEvent lookup(String name) {
        return Objects.requireNonNull(SoundEvent.fromKey("minecraft:block." + name));
    }

    private static void sound(Instance instance, Point position, SoundEvent event, float volume, float pitch) {
        instance.playSoundExcept(null, Sound.sound(event, Sound.Source.BLOCK, volume, pitch), position.add(0.5, 0.5, 0.5));
    }
}
