package io.github.togar2.pvp.feature.item;

import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.ItemDropEvent;
import net.minestom.server.event.item.PickupItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.inventory.TransactionOption;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.play.CollectItemPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;
import net.minestom.server.utils.time.TimeUnit;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class VanillaItemDropFeature implements ItemDropFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaItemDropFeature> DEFINED = new DefinedFeature<>(
            FeatureType.ITEM_DROP, configuration -> new VanillaItemDropFeature());
    public static final Tag<UUID> THROWER = Tag.UUID("pvp:thrower");

    @Override
    public int getPriority() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(ItemDropEvent.class, event -> this.drop(event.getPlayer(), event.getItemStack()));
        node.addListener(PickupItemEvent.class, event -> {
            if (!(event.getLivingEntity() instanceof Player player)) return;

            var item = event.getItemEntity();
            var stack = item.getItemStack();
            var remaining = insert(player, stack);

            if (remaining.isAir()) return;

            event.setCancelled(true);
            var taken = stack.amount() - remaining.amount();

            if (taken <= 0) return;

            player.sendPacketToViewersAndSelf(new CollectItemPacket(item.getEntityId(), player.getEntityId(), taken));
            item.setItemStack(remaining);
        });
    }

    public static ItemStack insert(Player player, ItemStack stack) {
        var inventory = player.getInventory();
        var damaged = stack.has(DataComponents.MAX_DAMAGE) && !stack.has(DataComponents.UNBREAKABLE)
                && stack.get(DataComponents.DAMAGE, 0) > 0;

        if (damaged) {
            for (var slot = 0; slot < inventory.getInnerSize(); slot++) {
                if (!inventory.getItemStack(slot).isAir()) continue;

                inventory.setItemStack(slot, stack);
                return ItemStack.AIR;
            }
        } else {
            stack = merge(player, player.getHeldSlot(), stack);
            stack = merge(player, PlayerInventoryUtils.OFFHAND_SLOT, stack);

            if (!stack.isAir()) stack = inventory.addItemStack(stack, TransactionOption.ALL);
        }

        return player.getGameMode() == GameMode.CREATIVE ? ItemStack.AIR : stack;
    }

    private static ItemStack merge(Player player, int slot, ItemStack stack) {
        if (stack.isAir()) return stack;

        var inventory = player.getInventory();
        var current = inventory.getItemStack(slot);

        if (current.isAir() || !current.isSimilar(stack)) return stack;

        var moved = Math.min(stack.amount(), current.maxStackSize() - current.amount());

        if (moved <= 0) return stack;

        inventory.setItemStack(slot, current.withAmount(current.amount() + moved));
        return stack.consume(moved);
    }

    @Override
    public void drop(Player player, ItemStack stack) {
        var instance = player.getInstance();

        if (instance == null || stack.isAir()) return;

        var random = ThreadLocalRandom.current();
        var position = player.getPosition();
        var direction = random.nextFloat() * (float) (Math.PI * 2.0);
        var spread = random.nextFloat() * 0.02F;
        var offset = new Vec(Math.cos(direction) * spread,
                0.1F + (random.nextFloat() - random.nextFloat()) * 0.1F, Math.sin(direction) * spread);
        var item = new DroppedItem(stack);
        item.setTag(THROWER, player.getUuid());
        item.setPickupDelay(40L, TimeUnit.SERVER_TICK);
        item.setVelocity(position.direction().mul(0.3F).add(offset).mul(MinecraftServer.TICK_PER_SECOND));
        item.setInstance(instance, position.add(0.0, player.getEyeHeight() - 0.3F, 0.0)
                .withView(random.nextFloat() * 360.0F, 0.0F));
    }

    private static final class DroppedItem extends ItemEntity {
        private DroppedItem(ItemStack stack) {
            super(stack);
        }

        @Override
        public long getTimeSinceSpawn() {
            return this.getAliveTicks() * 1000L / MinecraftServer.TICK_PER_SECOND;
        }

        @Override
        public void update(long time) {
            super.update(time);

            if (!this.isRemoved() && this.getAliveTicks() + 1L >= 6000L) this.remove();
        }
    }
}
