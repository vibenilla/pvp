package io.github.togar2.pvp.feature.fall;

import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import io.github.togar2.pvp.player.AcceptedMovement;
import io.github.togar2.pvp.utils.BlockUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.RegistryTags;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityTickEvent;
import net.minestom.server.event.player.PlayerStopFlyingWithElytraEvent;
import net.minestom.server.event.player.PlayerStartFlyingWithElytraEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.block.BlockIterator;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link FallFeature}
 */
public class VanillaFallFeature implements FallFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaFallFeature> DEFINED = new DefinedFeature<>(
            FeatureType.FALL, VanillaFallFeature::new,
            VanillaFallFeature::initPlayer,
            FeatureType.PLAYER_STATE, FeatureType.ITEM_DAMAGE
    );

    public static final Tag<Double> FALL_DISTANCE = Tag.Transient("fallDistance");
    public static final Tag<Boolean> EXTRA_FALL_PARTICLES = Tag.Transient("extraFallParticles");
    public static final Tag<Integer> FALL_FLYING_TICKS = Tag.Integer("fallFlyingTicks");
    public static final Tag<Double> CURRENT_IMPULSE_IMPACT_Y = Tag.Transient("currentImpulseImpactY");
    public static final Tag<Integer> CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME = Tag.Transient("currentImpulseContextResetGraceTime");

    private static final int CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TICKS = 40;

    private final FeatureConfiguration configuration;

    private PlayerStateFeature playerStateFeature;
    private ItemDamageFeature itemDamageFeature;

    public VanillaFallFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.playerStateFeature = this.configuration.get(FeatureType.PLAYER_STATE);
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
    }

    public static void initPlayer(Player player, PlayerInitReason reason) {
        player.setTag(FALL_DISTANCE, 0.0);
        if (reason == PlayerInitReason.INSTANCE_CHANGE) return;

        player.setTag(FALL_FLYING_TICKS, 0);
        player.setTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME, 0);
        player.removeTag(CURRENT_IMPULSE_IMPACT_Y);
        player.removeTag(EXTRA_FALL_PARTICLES);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerStartFlyingWithElytraEvent.class, event -> {
            var player = event.getPlayer();

            if (!this.canGlide(player)) {
                player.setFlyingWithElytra(false);
            }
        });

        node.addListener(PlayerTickEvent.class, event -> {
            this.updateFallFlying(event.getPlayer());
            this.tickCurrentImpulseContext(event.getPlayer());
        });

        node.addListener(EntityTickEvent.class, event -> {
            if (!(event.getEntity() instanceof LivingEntity livingEntity)) return;
            if (livingEntity instanceof Player) return;

            var previousPosition = livingEntity.getPreviousPosition();
            this.handleFallDamage(livingEntity, previousPosition, livingEntity.getPosition(), livingEntity.isOnGround());
            this.tickCurrentImpulseContext(livingEntity);
        });

        AcceptedMovement.listen(node, movement -> {
            var player = movement.player();

            if (movement.subject() != player || player.getInstance() == null) return;

            var climbing = this.playerStateFeature.isClimbing(player);

            if (climbing) this.resetFallDistance(player);

            try {
                this.handleFallDamage(player, movement.from(), movement.to(), movement.grounded());
            } finally {
                if (movement.grounded()) this.playerStateFeature.clearLastClimbedBlock(player);
            }

            if (movement.to().y() > movement.from().y()) this.resetFallDistance(player);

            if (player.hasTag(CURRENT_IMPULSE_IMPACT_Y) && player.getInstance() != null
                    && (movement.grounded() || climbing || player.isFlyingWithElytra()
                    || player.getGameMode() == GameMode.SPECTATOR || player.getPlayerMeta().isInRiptideSpinAttack()
                    || this.hasLandedInLiquid(player, movement.to()))) {
                this.tryResetCurrentImpulseContext(player);
            }
        });
    }

    private boolean hasLandedInLiquid(Player player, Pos position) {
        if (player.getVelocity().y() >= 1.0E-5F * MinecraftServer.TICK_PER_SECOND) return false;

        var fluids = FluidUtil.getFluidHeights(new ChunkBlockGetter(player.getInstance(), player.getChunk(), Block.AIR),
                position, player.getBoundingBox());
        return fluids.water() > 0.0 || fluids.lava() > 0.0;
    }

    private void tryResetCurrentImpulseContext(LivingEntity entity) {
        var remaining = entity.getTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME);

        if (remaining == null || remaining <= 0) this.resetCurrentImpulseContext(entity);
    }

    private boolean canGlide(Player player) {
        if (player.isFlying()
                || player.isOnGround()
                || player.getVehicle() != null
                || player.hasEffect(PotionEffect.LEVITATION)
                || FluidUtil.isTouchingWater(player)) {
            return false;
        }

        for (var slot : EquipmentSlot.values()) {
            if (this.canGlideUsing(player.getEquipment(slot), slot)) {
                return true;
            }
        }

        return false;
    }

    private boolean canContinueGliding(Player player) {
        if (player.isFlying()
                || player.isOnGround()
                || player.getVehicle() != null
                || player.hasEffect(PotionEffect.LEVITATION)) {
            return false;
        }

        for (var slot : EquipmentSlot.values()) {
            if (this.canGlideUsing(player.getEquipment(slot), slot)) {
                return true;
            }
        }

        return false;
    }

    private boolean canGlideUsing(ItemStack stack, EquipmentSlot slot) {
        var equippable = stack.get(DataComponents.EQUIPPABLE);

        return stack.has(DataComponents.GLIDER)
                && equippable != null
                && slot == equippable.slot()
                && !this.nextDamageWillBreak(stack);
    }

    private void updateFallFlying(Player player) {
        if (!player.isFlyingWithElytra()) {
            player.setTag(FALL_FLYING_TICKS, 0);
            return;
        }

        if (!this.canContinueGliding(player)) {
            player.setFlyingWithElytra(false);
            EventDispatcher.call(new PlayerStopFlyingWithElytraEvent(player));
            player.setTag(FALL_FLYING_TICKS, 0);
            return;
        }

        var fallFlyingTicks = player.getTag(FALL_FLYING_TICKS) + 1;
        player.setTag(FALL_FLYING_TICKS, fallFlyingTicks);

        if (fallFlyingTicks % 20 != 0) {
            return;
        }

        var gliderSlots = new ArrayList<EquipmentSlot>();
        for (var slot : EquipmentSlot.values()) {
            if (this.canGlideUsing(player.getEquipment(slot), slot)) {
                gliderSlots.add(slot);
            }
        }

        if (gliderSlots.isEmpty()) {
            return;
        }

        var slot = gliderSlots.get(ThreadLocalRandom.current().nextInt(gliderSlots.size()));
        this.itemDamageFeature.damageEquipment(player, slot, 1);
    }

    private boolean nextDamageWillBreak(ItemStack stack) {
        if (stack.has(DataComponents.UNBREAKABLE)) return false;

        var maxDamage = stack.get(DataComponents.MAX_DAMAGE, 0);

        if (maxDamage <= 0) return false;

        return stack.get(DataComponents.DAMAGE, 0) + 1 >= maxDamage;
    }

    public void handleFallDamage(LivingEntity entity, Pos currPos, Pos newPos, boolean onGround) {
        var instance = entity.getInstance();

        if (instance == null) return;

        var dy = newPos.y() - currPos.y();
        var fallDistance = this.getFallDistance(entity);

        if (this.shouldResetFallDistanceAlongMovement(entity, currPos, newPos, fallDistance)) {
            fallDistance = 0.0;
            entity.setTag(FALL_DISTANCE, fallDistance);
        }

        if (this.isStuckInBlock(entity, newPos)) {
            entity.setTag(FALL_DISTANCE, 0.0);

            if (entity instanceof Player) this.tryResetCurrentImpulseContext(entity);

            return;
        }

        if ((entity instanceof Player player && player.isFlying())
                || entity.hasEffect(PotionEffect.LEVITATION)
                || entity.hasEffect(PotionEffect.SLOW_FALLING)) {
            entity.setTag(FALL_DISTANCE, 0.0);
            return;
        }

        if (entity.isFlyingWithElytra()
                && entity.getVelocity().y() > -0.5 * MinecraftServer.TICK_PER_SECOND
                && fallDistance > 1.0) {
            fallDistance = 1.0;
            entity.setTag(FALL_DISTANCE, fallDistance);
        }

        if (dy < 0.0) {
            fallDistance -= dy;
        }

        if (fallDistance > 0.0) {
            var blocks = new ChunkBlockGetter(instance, entity.getChunk(), Block.AIR);
            var fluids = FluidUtil.getFluidHeights(blocks, newPos, entity.getBoundingBox());

            if (fluids.water() > 0.0) {
                fallDistance = 0.0;
            } else if (fluids.lava() > 0.0) {
                fallDistance *= 0.5;
            }
        }

        entity.setTag(FALL_DISTANCE, fallDistance);

        if (!onGround) return;

        try {
            if (fallDistance > 0.0) this.handleLanding(entity, instance, currPos, newPos, fallDistance);
        } finally {
            this.resetFallDistance(entity);
        }
    }

    private void handleLanding(LivingEntity entity, Instance instance, Pos previousPosition, Pos position, double fallDistance) {
        var landingPos = getOnPos(entity, previousPosition, position, true, 0.2F);
        var block = instance.getBlock(landingPos);
        var adjustedFallDistance = this.adjustFallDistance(block, fallDistance);
        var damageModifier = this.getDamageModifier(entity, block);
        var damageType = this.getDamageType(block);

        if (Boolean.TRUE.equals(entity.getTag(EXTRA_FALL_PARTICLES))) {
            var particlePosition = landingPos.asVec().apply(Vec.Operator.FLOOR).add(0.5, 1, 0.5);
            var particleCount = (int) Math.max(0, Math.min(200, 50 * fallDistance));

            entity.sendPacketToViewersAndSelf(new ParticlePacket(
                    Particle.BLOCK.withBlock(block),
                    particlePosition.x(), particlePosition.y(), particlePosition.z(),
                    0.3F, 0.3F, 0.3F,
                    0.15F, particleCount
            ));

            entity.removeTag(EXTRA_FALL_PARTICLES);
        }

        this.sendLandingParticles(entity, position, landingPos, block, fallDistance);

        if (block.compare(Block.POWDER_SNOW)) {
            if (fallDistance >= 4.0) this.playFallSound(entity, fallDistance >= 7.0);

            return;
        }

        if (block.compare(Block.HONEY_BLOCK)) {
            this.playHoneyBlockSlideEffects(entity);
        }

        if (entity instanceof Player player && player.isAllowFlying()) return;

        var effectiveFallDistance = this.getEffectiveFallDistance(entity, adjustedFallDistance, position);

        if (this.isFallDamageImmune(entity)) return;

        this.propagateFallDamageToPassengers(entity, effectiveFallDistance, damageModifier, damageType);

        var damage = this.getFallDamage(entity, effectiveFallDistance, damageModifier);

        if (damage > 0) {
            this.resetCurrentImpulseContext(entity);
            this.playFallSound(entity, damage);
            this.playBlockFallSound(entity, instance.getBlock(position.sub(0.0, 0.2F, 0.0)));
            entity.damage(damageType, damage);

            if (block.compare(Block.HONEY_BLOCK)) this.playBlockFallSound(entity, block);
        }
    }

    private void sendLandingParticles(LivingEntity entity, Pos position, Point support, Block block, double distance) {
        var power = Math.floor(distance + 1.0E-6 - entity.getAttributeValue(Attribute.SAFE_FALL_DISTANCE));

        if (power <= 0.0 || block.air()) return;

        var x = position.x();
        var z = position.z();

        if (position.blockX() != support.blockX() || position.blockZ() != support.blockZ()) {
            var centerX = support.blockX() + 0.5;
            var centerZ = support.blockZ() + 0.5;
            var offsetX = x - centerX;
            var offsetZ = z - centerZ;
            var extent = Math.max(Math.abs(offsetX), Math.abs(offsetZ));
            x = centerX + offsetX / extent * 0.5;
            z = centerZ + offsetZ / extent * 0.5;
        }

        var count = (int) (150.0 * Math.min(0.2F + power / 15.0, 2.5));
        entity.sendPacketToViewersAndSelf(new ParticlePacket(Particle.BLOCK.withBlock(block), false, false,
                x, position.y(), z, 0.0F, 0.0F, 0.0F, 0.15F, count));
    }

    private boolean shouldResetFallDistanceAlongMovement(LivingEntity entity, Pos currentPosition, Pos newPosition, double fallDistance) {
        if (fallDistance == 0.0) return false;

        var instance = entity.getInstance();

        if (instance == null) return false;

        var movement = newPosition.asVec().sub(currentPosition.asVec());
        var movementLength = movement.length();

        if (movementLength < 1.0) return false;

        var maxDistance = Math.min(movementLength, 8.0);
        var iterator = new BlockIterator(currentPosition.asVec(), movement, 0.0, maxDistance);

        while (iterator.hasNext()) {
            var blockPosition = iterator.next();
            var block = instance.getBlock(blockPosition);

            if (this.isFallDamageResetting(block) || this.isWaterFluidBlock(block)) {
                return true;
            }
        }

        return false;
    }

    private void propagateFallDamageToPassengers(LivingEntity entity, double fallDistance, double damageModifier, RegistryKey<DamageType> damageType) {
        for (var passenger : entity.getPassengers()) {
            if (passenger instanceof Player player && player.isAllowFlying()) {
                continue;
            }

            if (!(passenger instanceof LivingEntity livingPassenger)) {
                continue;
            }

            var position = livingPassenger.getPosition();
            var distance = this.getEffectiveFallDistance(livingPassenger, fallDistance, position);

            if (this.isFallDamageImmune(livingPassenger)) continue;

            this.propagateFallDamageToPassengers(livingPassenger, distance, damageModifier, damageType);

            var damage = this.getFallDamage(livingPassenger, distance, damageModifier);

            if (damage <= 0) {
                continue;
            }

            this.resetCurrentImpulseContext(livingPassenger);
            this.playFallSound(livingPassenger, damage);
            this.playBlockFallSound(livingPassenger, livingPassenger.getInstance().getBlock(position.sub(0.0, 0.2F, 0.0)));
            livingPassenger.damage(damageType, damage);
        }
    }

    public void playFallSound(LivingEntity entity, int damage) {
        this.playFallSound(entity, damage > 4);
    }

    private void playFallSound(LivingEntity entity, boolean bigFall) {
        if (entity.isSilent()) return;

        var sound = entity instanceof Player
                ? bigFall ? SoundEvent.ENTITY_PLAYER_BIG_FALL : SoundEvent.ENTITY_PLAYER_SMALL_FALL
                : bigFall ? SoundEvent.ENTITY_GENERIC_BIG_FALL : SoundEvent.ENTITY_GENERIC_SMALL_FALL;

        entity.getViewersAsAudience().playSound(Sound.sound(
                sound,
                entity instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE,
                1.0F, 1.0F
        ), entity);
    }

    private void playHoneyBlockSlideEffects(LivingEntity entity) {
        if (!entity.isSilent()) {
            entity.getViewersAsAudience().playSound(Sound.sound(
                    SoundEvent.BLOCK_HONEY_BLOCK_SLIDE,
                    entity instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE,
                    1.0F, 1.0F
            ), entity);
        }

        entity.triggerStatus((byte) 54);
    }

    private void playBlockFallSound(LivingEntity entity, Block block) {
        if (block.air() || entity.isSilent()) return;

        var blockSoundSet = block.blockSoundSet();
        if (blockSoundSet == null) return;

        var instance = entity.getInstance();
        if (instance == null) return;

        var soundType = instance.registries().blockSoundSet().get(blockSoundSet);
        if (soundType == null) return;

        var fallSound = soundType.fallSound();
        if (fallSound == null) return;

        entity.getViewersAsAudience().playSound(Sound.sound(
                fallSound,
                entity instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE,
                soundType.volume() * 0.5F, soundType.pitch() * 0.75F
        ), entity);
    }

    @Override
    public int getFallDamage(LivingEntity entity, double fallDistance) {
        return this.getFallDamage(entity, fallDistance, 1.0);
    }

    protected int getFallDamage(LivingEntity entity, double fallDistance, double damageModifier) {
        if (this.isFallDamageImmune(entity)) return 0;
        if (this.isLlama(entity) && fallDistance < 6.0) return 0;

        var safeFallDistance = entity.getAttributeValue(Attribute.SAFE_FALL_DISTANCE);
        var damage = (int) Math.floor((fallDistance + 1.0E-6 - safeFallDistance)
                * damageModifier
                * entity.getAttributeValue(Attribute.FALL_DAMAGE_MULTIPLIER));

        if (entity.getEntityType() == EntityType.GOAT) return damage - 10;
        if (entity.getEntityType() == EntityType.FROG) return damage - 5;

        return damage;
    }

    private boolean isLlama(LivingEntity entity) {
        return entity.getEntityType() == EntityType.LLAMA
                || entity.getEntityType() == EntityType.TRADER_LLAMA;
    }

    private boolean isFallDamageImmune(LivingEntity entity) {
        return RegistryTags.contains(RegistryTags.FALL_DAMAGE_IMMUNE, entity.getEntityType());
    }

    @Override
    public double getFallDistance(LivingEntity entity) {
        return entity.hasTag(FALL_DISTANCE) ? entity.getTag(FALL_DISTANCE) : 0.0;
    }

    @Override
    public void resetFallDistance(LivingEntity entity) {
        entity.setTag(FALL_DISTANCE, 0.0);
    }

    @Override
    public void setExtraFallParticles(LivingEntity entity, boolean extraFallParticles) {
        if (extraFallParticles) entity.setTag(EXTRA_FALL_PARTICLES, true);
        else entity.removeTag(EXTRA_FALL_PARTICLES);
    }

    @Override
    public void setIgnoreFallDamageFromCurrentImpulse(LivingEntity entity) {
        this.setIgnoreFallDamageFromCurrentImpulse(entity, this.calculateCurrentImpulseImpactY(entity));
    }

    @Override
    public void setIgnoreFallDamageFromCurrentImpulse(LivingEntity entity, double impactY) {
        entity.setTag(CURRENT_IMPULSE_IMPACT_Y, impactY);
        this.applyPostImpulseGraceTime(entity, CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TICKS);
    }

    @Override
    public void clearCurrentImpulseContext(LivingEntity entity) {
        this.resetCurrentImpulseContext(entity);
    }

    @Override
    public void resetPostImpulseGraceTime(LivingEntity entity) {
        entity.setTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME, 0);
    }

    @Override
    public void applyPostImpulseGraceTime(LivingEntity entity, int ticks) {
        entity.setTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME, Math.max(
                entity.hasTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME) ? entity.getTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME) : 0,
                ticks
        ));
    }

    private double calculateCurrentImpulseImpactY(LivingEntity entity) {
        if (entity.hasTag(CURRENT_IMPULSE_IMPACT_Y) && entity.getTag(CURRENT_IMPULSE_IMPACT_Y) <= entity.getPosition().y()) {
            return entity.getTag(CURRENT_IMPULSE_IMPACT_Y);
        }

        return entity.getPosition().y();
    }

    private void tickCurrentImpulseContext(LivingEntity entity) {
        if (!entity.hasTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME)) return;

        var graceTime = entity.getTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME);
        if (graceTime <= 0) return;

        entity.setTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME, graceTime - 1);
    }

    private double getEffectiveFallDistance(LivingEntity entity, double fallDistance, Pos position) {
        if (!entity.hasTag(CURRENT_IMPULSE_IMPACT_Y)) return fallDistance;

        var effectiveFallDistance = Math.min(fallDistance, entity.getTag(CURRENT_IMPULSE_IMPACT_Y) - position.y());

        if (effectiveFallDistance <= 0.0) {
            this.resetCurrentImpulseContext(entity);
            return effectiveFallDistance;
        }

        this.tryResetCurrentImpulseContext(entity);

        return effectiveFallDistance;
    }

    private void resetCurrentImpulseContext(LivingEntity entity) {
        entity.removeTag(CURRENT_IMPULSE_IMPACT_Y);
        entity.setTag(CURRENT_IMPULSE_CONTEXT_RESET_GRACE_TIME, 0);
    }

    protected Point getLandingPos(LivingEntity livingEntity, Pos position) {
        return getOnPos(livingEntity, livingEntity.getPreviousPosition(), position, true, 0.2F);
    }

    public static Point getOnPos(LivingEntity entity, Pos previous, Pos position, boolean grounded, float offset) {
        var below = new Vec(position.blockX(), Math.floor(position.y() - offset), position.blockZ());
        var instance = entity.getInstance();

        if (!grounded || instance == null) return below;

        var blocks = new ChunkBlockGetter(instance, entity.getChunk(), Block.AIR);
        var bounds = entity.getBoundingBox();
        var feet = new BoundingBox(bounds.width(), 1.0E-6, bounds.depth(),
                new Vec(bounds.minX(), bounds.minY() - 1.0E-6, bounds.minZ()));
        var support = nearestSupport(blocks, feet, position, position);

        if (support == null && (previous.x() != position.x() || previous.z() != position.z())) {
            support = nearestSupport(blocks, feet, previous.withY(position.y()), position);
        }

        if (support == null) return below;
        if (offset <= 1.0E-5F) return support;

        var block = blocks.getBlock(support);

        if (offset <= 0.5F && RegistryTags.contains(RegistryTags.FENCES, block)
                || RegistryTags.contains(RegistryTags.WALLS, block)
                || RegistryTags.contains(RegistryTags.FENCE_GATES, block)) {
            return support;
        }

        return support.withY(below.y());
    }

    private static @Nullable Vec nearestSupport(Block.Getter blocks, BoundingBox feet, Pos origin, Pos position) {
        var minimum = origin.add(feet.relativeStart()).sub(1.0);
        var maximum = origin.add(feet.relativeEnd()).add(1.0);
        var distance = Double.POSITIVE_INFINITY;
        Vec closest = null;

        for (var y = minimum.blockY(); y <= maximum.blockY(); y++) {
            for (var z = minimum.blockZ(); z <= maximum.blockZ(); z++) {
                for (var x = minimum.blockX(); x <= maximum.blockX(); x++) {
                    var block = blocks.getBlock(x, y, z);

                    if (block.air() || !block.collisionShape().intersectBox(origin.sub(x, y, z), feet)) continue;

                    var candidate = new Vec(x, y, z);
                    var squared = position.distanceSquared(candidate.add(0.5));

                    if (squared <= distance) {
                        distance = squared;
                        closest = candidate;
                    }
                }
            }
        }

        return closest;
    }

    private double adjustFallDistance(Block block, double fallDistance) {
        if (this.isBed(block)) return fallDistance * 0.5;
        if (this.isPointedDripstoneStalagmiteTip(block)) return fallDistance + 2.5;

        return fallDistance;
    }

    private double getDamageModifier(LivingEntity entity, Block block) {
        if (this.isPointedDripstoneStalagmiteTip(block)) return 2.0;
        if (block.compare(Block.POWDER_SNOW)) return 0.0;
        if (block.compare(Block.SLIME_BLOCK) && !this.isSuppressingBounce(entity)) return 0.0;
        if (block.compare(Block.HAY_BLOCK) || block.compare(Block.HONEY_BLOCK)) return 0.2;

        return 1.0;
    }

    private boolean isSuppressingBounce(LivingEntity entity) {
        if (entity instanceof Player player) {
            return player.isSneaking() || player.inputs().shift();
        }

        return entity.isSneaking();
    }

    private RegistryKey<DamageType> getDamageType(Block block) {
        if (this.isPointedDripstoneStalagmiteTip(block)) return DamageType.STALAGMITE;

        return DamageType.FALL;
    }

    private boolean isBed(Block block) {
        return block.key().value().endsWith("_bed");
    }

    private boolean isPointedDripstoneStalagmiteTip(Block block) {
        return block.compare(Block.POINTED_DRIPSTONE)
                && "up".equals(block.getProperty("vertical_direction"))
                && "tip".equals(block.getProperty("thickness"));
    }

    private boolean isStuckInBlock(LivingEntity entity, Pos position) {
        var instance = entity.getInstance();

        if (instance == null) return false;
        if (entity instanceof Player player && player.isFlying()) return false;

        var blockGetter = new ChunkBlockGetter(instance, null, Block.AIR);

        return !BlockUtil.getStuckSpeedMultiplier(blockGetter, position, entity.getBoundingBox(), false).isZero();
    }

    private boolean isFallDamageResetting(Block block) {
        return RegistryTags.contains(RegistryTags.FALL_DAMAGE_RESETTING, block);
    }

    private boolean isWaterFluidBlock(Block block) {
        return block.compare(Block.WATER)
                || block.compare(Block.BUBBLE_COLUMN)
                || "true".equals(block.getProperty("waterlogged"));
    }

}
