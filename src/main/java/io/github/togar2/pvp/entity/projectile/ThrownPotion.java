package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.entity.AreaEffectCloud;
import io.github.togar2.pvp.feature.effect.EffectFeature;
import io.github.togar2.pvp.utils.EffectUtil;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.*;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.instance.block.Block;
import net.minestom.server.entity.metadata.item.LingeringPotionMeta;
import net.minestom.server.entity.metadata.item.SplashPotionMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.PotionContents;
import net.minestom.server.potion.PotionType;
import net.minestom.server.worldevent.WorldEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public class ThrownPotion extends CustomEntityProjectile implements ItemHoldingProjectile {
    private final EffectFeature effectFeature;
    private final boolean lingering;

    public ThrownPotion(@Nullable Entity shooter, EffectFeature effectFeature, boolean lingering) {
        super(shooter, lingering ? EntityType.LINGERING_POTION : EntityType.SPLASH_POTION);
        this.effectFeature = effectFeature;
        this.lingering = lingering;

        this.setAerodynamics(this.getAerodynamics().withGravity(0.05));
    }

    @Override
    public boolean onHit(Entity entity) {
        this.splash(entity);
        return true;
    }

    @Override
    public boolean onStuck() {
        this.splash(null);
        return true;
    }

    @Override
    protected boolean shouldUpdateVelocityBeforeMovement() {
        return true;
    }

    @Override
    protected double getWaterInertia() {
        return 0.8;
    }

    public void splash(@Nullable Entity entity) {
        var item = this.getItem();

        var potionContents = item.get(DataComponents.POTION_CONTENTS, PotionContents.EMPTY);
        var potions = this.effectFeature.getAllPotions(potionContents);
        var waterPotion = potionContents.potion() == PotionType.WATER && potionContents.customEffects().isEmpty();

        if (waterPotion) {
            this.applyWaterSplash(entity);
            this.dowseFireBlocks();
        } else if (!potions.isEmpty()) {
            if (this.lingering) {
                var areaEffectCloud = new AreaEffectCloud(potionContents, this.getShooter(), this.effectFeature);
                areaEffectCloud.setInstance(Objects.requireNonNull(this.getInstance()),
                        entity == null ? this.getPosition() : entity.getPosition());
            } else {
                this.applySplash(potionContents, entity);
            }
        }

        var position = this.getPosition();

        var instantEffect = potionContents.potion() != null && this.effectFeature.getAllPotions(potionContents.potion(), List.of())
                .stream().anyMatch(potion -> potion.effect().instantaneous());

        var effect = instantEffect ? WorldEvent.PARTICLES_INSTANT_POTION_SPLASH : WorldEvent.PARTICLES_SPELL_POTION_SPLASH;
        EffectUtil.sendNearby(
                Objects.requireNonNull(this.getInstance()), effect, position.blockX(),
                position.blockY(), position.blockZ(), this.effectFeature.getPotionColor(potionContents),
                64.0, false
        );

        if (!this.isSilent()) {
            var sound = instantEffect ? WorldEvent.SOUND_INSTANT_POTION_SPLASH : WorldEvent.SOUND_SPELL_POTION_SPLASH;
            EffectUtil.sendNearby(Objects.requireNonNull(this.getInstance()), sound, position.blockX(),
                    position.blockY(), position.blockZ(), 0, 64.0, false);
        }
    }

    private void applyWaterSplash(@Nullable Entity hitEntity) {
        var boundingBox = this.getBoundingBox().expand(8.0, 4.0, 8.0);
        var entities = Objects.requireNonNull(this.getInstance()).getEntities().stream()
                .filter(entity -> boundingBox.intersectEntity(this.getPosition().add(0, -2, 0), entity))
                .filter(entity -> entity instanceof LivingEntity)
                .filter(entity -> !(entity instanceof Player player) || player.getGameMode() != GameMode.SPECTATOR)
                .map(entity -> (LivingEntity) entity)
                .collect(Collectors.toList());

        if (hitEntity instanceof LivingEntity livingEntity && !entities.contains(livingEntity)) {
            entities.add(livingEntity);
        }

        for (var entity : entities) {
            if (entity.isDead() || this.getDistanceSquared(entity) >= 16.0) continue;

            var type = entity.getEntityType();

            if (type == EntityType.BLAZE || type == EntityType.ENDERMAN || type == EntityType.SNOW_GOLEM || type == EntityType.STRIDER) {
                entity.damage(new Damage(DamageType.INDIRECT_MAGIC, this, this.getShooter(), null, 1.0F));
            }

            if (entity.isOnFire() && !entity.isDead()) entity.setFireTicks(0);
        }
    }

    private void applySplash(PotionContents potionContents, @Nullable Entity hitEntity) {
        var boundingBox = this.getBoundingBox().expand(8.0, 4.0, 8.0);
        var entities = Objects.requireNonNull(this.getInstance()).getEntities().stream()
                .filter(entity -> boundingBox.intersectEntity(this.getPosition().add(0, -2, 0), entity))
                .filter(entity -> entity instanceof LivingEntity)
                .filter(entity -> !(entity instanceof Player player) || player.getGameMode() != GameMode.SPECTATOR)
                .map(entity -> (LivingEntity) entity)
                .collect(Collectors.toList());

        if (hitEntity instanceof LivingEntity && !entities.contains(hitEntity)) {
            entities.add((LivingEntity) hitEntity);
        }

        if (entities.isEmpty()) return;

        var margin = this.computeMargin();
        for (var entity : entities) {
            if (entity.isDead() || entity.getEntityType() == EntityType.ARMOR_STAND) continue;

            var distanceSquared = this.getBoxDistanceSquared(entity, margin);
            if (distanceSquared >= 16.0) continue;

            var proximity = 1.0 - Math.sqrt(distanceSquared) / 4.0;
            this.effectFeature.addSplashPotionEffects(entity, potionContents, proximity, this, this.getShooter());
        }
    }

    private double getBoxDistanceSquared(Entity entity, double inflate) {
        var box = this.getBoundingBox();
        var position = this.getPosition();
        var otherBox = entity.getBoundingBox();
        var otherPosition = entity.getPosition();

        var dx = axisGap(position.x() + box.minX(), position.x() + box.maxX(),
                otherPosition.x() + otherBox.minX() - inflate, otherPosition.x() + otherBox.maxX() + inflate);
        var dy = axisGap(position.y() + box.minY(), position.y() + box.maxY(),
                otherPosition.y() + otherBox.minY() - inflate, otherPosition.y() + otherBox.maxY() + inflate);
        var dz = axisGap(position.z() + box.minZ(), position.z() + box.maxZ(),
                otherPosition.z() + otherBox.minZ() - inflate, otherPosition.z() + otherBox.maxZ() + inflate);

        return dx * dx + dy * dy + dz * dz;
    }

    private static double axisGap(double min, double max, double otherMin, double otherMax) {
        if (max < otherMin) return otherMin - max;
        if (otherMax < min) return min - otherMax;

        return 0.0;
    }

    private void dowseFireBlocks() {
        var instance = this.getInstance();

        if (instance == null || this.blockHit == null) return;

        var impactPosition = this.blockHit.position().asPos().sub(this.blockHit.direction());

        this.dowseFire(impactPosition);
        this.dowseFire(this.blockHit.position().asPos());
        this.dowseFire(impactPosition.add(1, 0, 0));
        this.dowseFire(impactPosition.add(-1, 0, 0));
        this.dowseFire(impactPosition.add(0, 0, 1));
        this.dowseFire(impactPosition.add(0, 0, -1));
    }

    private void dowseFire(Pos position) {
        var instance = this.getInstance();

        if (instance == null) return;

        var block = instance.getBlock(position);

        if (block.compare(Block.FIRE) || block.compare(Block.SOUL_FIRE)) {
            instance.setBlock(position, Block.AIR);
            return;
        }

        var litProperty = block.getProperty("lit");

        if (!"true".equals(litProperty)) return;

        var campfire = block.compare(Block.CAMPFIRE) || block.compare(Block.SOUL_CAMPFIRE);

        if (campfire) {
            EffectUtil.sendNearby(instance, WorldEvent.SOUND_EXTINGUISH_FIRE, position.blockX(), position.blockY(),
                    position.blockZ(), 0, 64.0, false);
        }

        if (campfire || block.key().value().contains("candle")) {
            instance.setBlock(position, block.withProperty("lit", "false"));
        }
    }

    @NotNull
    public ItemStack getItem() {
        if (this.lingering) {
            return ((LingeringPotionMeta) this.getEntityMeta()).getItem();
        }
        return ((SplashPotionMeta) this.getEntityMeta()).getItem();
    }

    @Override
    public void setItem(@NotNull ItemStack item) {
        if (this.lingering) {
            ((LingeringPotionMeta) this.getEntityMeta()).setItem(item);
        } else {
            ((SplashPotionMeta) this.getEntityMeta()).setItem(item);
        }
    }

    @Override
    protected int getUpdateInterval() {
        return 10;
    }
}
