package io.github.togar2.pvp.feature.explosion;

import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.time.TimeUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class ExplosionItems {
    private static final Tag<Integer> HEALTH = Tag.Integer("pvp:explosion_item_health").defaultValue(5);
    private final List<Drop> drops;

    ExplosionItems() {
        this.drops = new ArrayList<>();
    }

    static void hurt(ItemEntity item, Damage damage) {
        var stack = item.getItemStack();
        var resistance = stack.get(DataComponents.DAMAGE_RESISTANT);

        if (resistance != null && resistance.types().contains(MinecraftServer.getDamageTypeRegistry(), damage.getType())) return;

        var health = (int) (item.getTag(HEALTH) - damage.getAmount());
        item.setTag(HEALTH, health);

        if (health > 0) return;

        var contents = stack.material().block() != null ? DataComponents.CONTAINER : DataComponents.BUNDLE_CONTENTS;
        var stacks = stack.get(contents, List.of());

        if (!stacks.isEmpty()) {
            item.setItemStack(stack.with(contents, List.of()));

            for (var stored : stacks) {
                if (!stored.isAir()) spawnItem(item.getInstance(), item.getPosition(), stored, false);
            }
        }

        item.remove();
    }

    private static void spawnItem(Instance instance, Point position, ItemStack stack, boolean pickupDelay) {
        var random = ThreadLocalRandom.current();
        var item = new ItemEntity(stack);
        item.setVelocity(new Vec(random.nextDouble(-0.1, 0.1), 0.2, random.nextDouble(-0.1, 0.1))
            .mul(MinecraftServer.TICK_PER_SECOND));

        if (pickupDelay) item.setPickupDelay(10, TimeUnit.SERVER_TICK);

        item.setInstance(instance, position);
    }

    void add(Point position, ItemStack stack) {
        if (stack.isAir()) return;

        for (var index = 0; index < this.drops.size(); index++) {
            var drop = this.drops.get(index);
            var existing = drop.stack();

            if (existing.amount() >= 16 || existing.amount() + stack.amount() > stack.maxStackSize() || !existing.isSimilar(stack)) continue;

            var moved = Math.min(stack.amount(), 16 - existing.amount());
            this.drops.set(index, new Drop(drop.position(), existing.withAmount(existing.amount() + moved)));

            if (moved == stack.amount()) return;

            stack = stack.consume(moved);
        }

        this.drops.add(new Drop(position, stack));
    }

    void spawn(Instance instance) {
        var random = ThreadLocalRandom.current();

        for (var drop : this.drops) {
            var position = drop.position().add(random.nextDouble(0.25, 0.75), random.nextDouble(0.125, 0.625),
                random.nextDouble(0.25, 0.75));
            spawnItem(instance, position, drop.stack(), true);
        }
    }

    private record Drop(Point position, ItemStack stack) {}
}
