package io.github.togar2.pvp.feature.projectile;

import io.github.togar2.pvp.entity.projectile.ThrownTrident;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.attack.AttackFeature;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.CollisionUtil;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.ProjectileUtil;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.PlayerCancelItemUseEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.enchant.EffectComponent;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;

import java.util.Objects;

/**
 * Vanilla implementation of {@link TridentFeature}
 */
public class VanillaTridentFeature implements TridentFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaTridentFeature> DEFINED = new DefinedFeature<>(
            FeatureType.TRIDENT, VanillaTridentFeature::new,
            FeatureType.ITEM_DAMAGE, FeatureType.ENCHANTMENT, FeatureType.ATTACK,
            FeatureType.PLAYER_STATE
    );

    private final FeatureConfiguration configuration;

    private PlayerStateFeature playerStateFeature;

    private ItemDamageFeature itemDamageFeature;
    private EnchantmentFeature enchantmentFeature;
    private AttackFeature attackFeature;

    public static final Tag<Long> RIPTIDE_START = Tag.Long("riptideStart");
    public static final Tag<Boolean> RIPTIDE_OFF_HAND = Tag.Boolean("riptideOffHand");
    public static final Tag<ItemStack> RIPTIDE_ITEM = Tag.Transient("riptideItem");
    private static final Tag<BoundingBox> RIPTIDE_BOUNDS = Tag.Transient("riptideBounds");
    public static final float RIPTIDE_SPIN_ATTACK_DAMAGE = 8.0F;

    public VanillaTridentFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.playerStateFeature = this.configuration.get(FeatureType.PLAYER_STATE);
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
        this.enchantmentFeature = this.configuration.get(FeatureType.ENCHANTMENT);
        this.attackFeature = this.configuration.get(FeatureType.ATTACK);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerUseItemEvent.class, event -> {
            var player = event.getPlayer();
            var stack = event.getItemStack();
            if (stack.material() != Material.TRIDENT) return;

            var riptideStrength = this.getRiptideStrength(stack);

            if (this.nextDamageWillBreak(stack)
                    || (riptideStrength > 0.0F && !this.isInWaterOrRain(player))) {
                event.setCancelled(true);
            }
        });

        node.addListener(PlayerCancelItemUseEvent.class, event -> {
            var player = event.getPlayer();
            var stack = event.getItemStack();
            if (stack.material() != Material.TRIDENT) return;

            var ticks = player.getCurrentItemUseTime();
            if (ticks < 10) return;
            if (this.nextDamageWillBreak(stack)) return;

            var riptideStrength = this.getRiptideStrength(stack);
            var soundEvent = this.getTridentSound(stack);
            if (riptideStrength > 0.0F && !this.isInWaterOrRain(player)) return;
            if (riptideStrength > 0.0F && player.getVehicle() != null) return;

            this.itemDamageFeature.damageEquipment(player, event.getHand() == PlayerHand.MAIN ?
                    EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND, 1);

            if (riptideStrength > 0.0F) {
                player.setTag(RIPTIDE_OFF_HAND, event.getHand() == PlayerHand.OFF);
                player.setTag(RIPTIDE_ITEM, player.getItemInHand(event.getHand()));
                this.applyRiptide(player, riptideStrength, soundEvent);
                event.setRiptideSpinAttack(true);
            } else {
                var thrownStack = player.getItemInHand(event.getHand());
                var trident = new ThrownTrident(player, thrownStack, this.enchantmentFeature);

                var position = player.getPosition().add(0, player.getEyeHeight() - 0.1, 0);
                trident.shootFromRotation(position.pitch(), position.yaw(), 0, 2.5, 1.0);
                var movement = this.playerStateFeature.getKnownMovement(player);
                trident.setVelocity(trident.getVelocity().add(movement.x(),
                        player.isOnGround() ? 0.0 : movement.y(), movement.z()));
                trident.setInstance(Objects.requireNonNull(player.getInstance()), position.withView(trident.getPosition()));

                ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
                        soundEvent, Sound.Source.PLAYER,
                        1.0F, 1.0F
                ), trident);
                if (player.getGameMode() != GameMode.CREATIVE) player.setItemInHand(event.getHand(), thrownStack.consume(1));
            }
        });

        node.addListener(PlayerTickEvent.class, event -> this.tickRiptide(event.getPlayer()));
    }

    private void tickRiptide(Player player) {
        var previous = player.getTag(RIPTIDE_BOUNDS);
        var start = player.getTag(RIPTIDE_START);

        if (previous == null || start == null) return;

        var spinning = player.getPlayerMeta().isInRiptideSpinAttack();
        var instance = player.getInstance();

        if (spinning && instance != null && !player.isDead()) {
            var current = ProjectileUtil.bounds(player.getBoundingBox(), player.getPosition());
            var swept = ProjectileUtil.union(previous, current);
            var contact = false;

            for (var entity : EntityUtil.intersecting(instance, swept, player)) {
                if (!(entity instanceof LivingEntity living) || living.isDead()) continue;

                this.attackFeature.performAttack(player, living);

                if (player instanceof CombatPlayer combatPlayer) {
                    combatPlayer.setVelocityNoUpdate(velocity -> velocity.mul(-0.2));
                } else {
                    player.setVelocity(player.getVelocity().mul(-0.2));
                }

                contact = true;
                break;
            }

            var hitWall = player instanceof CombatPlayer combatPlayer && combatPlayer.hasHorizontalCollision();

            if (!contact && !hitWall && player.getAliveTicks() - start < 19L) {
                player.setTag(RIPTIDE_BOUNDS, current);
                return;
            }
        }

        if (spinning) player.refreshActiveHand(false, false, false);

        player.removeTag(RIPTIDE_BOUNDS);
        player.removeTag(RIPTIDE_START);
        player.removeTag(RIPTIDE_ITEM);
        player.removeTag(RIPTIDE_OFF_HAND);
    }

    @Override
    public void applyRiptide(Player player, int level) {
        player.setTag(RIPTIDE_ITEM, player.getItemInMainHand());
        player.setTag(RIPTIDE_OFF_HAND, false);
        var strength = (float) (3.0 * ((1.0 + level) / 4.0));
        var soundEvent = level >= 3 ? SoundEvent.ITEM_TRIDENT_RIPTIDE_3 :
                (level == 2 ? SoundEvent.ITEM_TRIDENT_RIPTIDE_2 : SoundEvent.ITEM_TRIDENT_RIPTIDE_1);
        this.applyRiptide(player, strength, soundEvent);
    }

    private void applyRiptide(Player player, float strength, SoundEvent soundEvent) {
        var yaw = player.getPosition().yaw();
        var pitch = player.getPosition().pitch();
        var directionX = -Math.sin(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch));
        var directionY = -Math.sin(Math.toRadians(pitch));
        var directionZ = Math.cos(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch));
        var length = Math.sqrt(directionX * directionX + directionY * directionY + directionZ * directionZ);

        player.setTag(RIPTIDE_START, player.getAliveTicks());
        player.setTag(RIPTIDE_BOUNDS, ProjectileUtil.bounds(player.getBoundingBox(), player.getPosition()));
        var impulse = new Vec(
                directionX * (strength / length),
                directionY * (strength / length),
                directionZ * (strength / length)
        ).mul(MinecraftServer.TICK_PER_SECOND);

        if (player instanceof CombatPlayer combatPlayer) {
            combatPlayer.setVelocityNoUpdate(velocity -> velocity.add(impulse));
        } else {
            player.setVelocity(player.getVelocity().add(impulse));
        }

        player.refreshActiveHand(false, false, true);
        var instance = player.getInstance();

        if (player.isOnGround() && instance != null) {
            var blocks = new ChunkBlockGetter(instance, player.getChunk(), Block.STONE);
            var lift = CollisionUtil.handlePhysics(blocks, player.getBoundingBox(), player.getPosition(),
                    new Vec(0.0, 1.1999999F, 0.0), null, false);
            player.refreshPosition(lift.newPosition());
        }

        ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
                soundEvent, Sound.Source.PLAYER,
                1.0F, 1.0F
        ), player);

    }

    private float getRiptideStrength(ItemStack stack) {
        return Math.max(0.0F, this.enchantmentFeature.modifyValue(
                stack, EffectComponent.TRIDENT_SPIN_ATTACK_STRENGTH, 0.0F
        ));
    }

    private SoundEvent getTridentSound(ItemStack stack) {
        return this.enchantmentFeature.pickHighestLevel(
                stack, EffectComponent.TRIDENT_SOUND, SoundEvent.ITEM_TRIDENT_THROW
        );
    }

    private boolean isInWaterOrRain(Player player) {
        return FluidUtil.isTouchingWater(player) || FluidUtil.isInRain(player);
    }

    private boolean nextDamageWillBreak(ItemStack stack) {
        if (stack.has(DataComponents.UNBREAKABLE)) return false;

        var maxDamage = stack.get(DataComponents.MAX_DAMAGE, 0);

        if (maxDamage <= 0) return false;

        return stack.get(DataComponents.DAMAGE, 0) + 1 >= maxDamage;
    }

    public static boolean isSpinning(LivingEntity entity) {
        return entity instanceof Player player && player.getPlayerMeta().isInRiptideSpinAttack() && player.hasTag(RIPTIDE_ITEM);
    }

    public static ItemStack attackWeapon(LivingEntity entity) {
        return isSpinning(entity) ? entity.getTag(RIPTIDE_ITEM) : entity.getItemInMainHand();
    }
}
