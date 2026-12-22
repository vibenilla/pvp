package io.github.togar2.pvp.feature.effect;

import io.github.togar2.pvp.enchantment.EntityGroup;
import io.github.togar2.pvp.entity.projectile.Arrow;
import io.github.togar2.pvp.events.PotionVisibilityEvent;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.damage.VanillaDamageFeature;
import io.github.togar2.pvp.feature.environment.VanillaEnvironmentDamageFeature;
import io.github.togar2.pvp.feature.explosion.VanillaExplosionSupplier;
import io.github.togar2.pvp.feature.food.ExhaustionFeature;
import io.github.togar2.pvp.feature.food.FoodFeature;
import io.github.togar2.pvp.potion.effect.CombatPotionEffect;
import io.github.togar2.pvp.potion.effect.CombatPotionEffects;
import io.github.togar2.pvp.potion.item.CombatPotionType;
import io.github.togar2.pvp.potion.item.CombatPotionTypes;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.EffectUtil;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.PotionFlags;
import io.github.togar2.pvp.utils.ProjectileUtil;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.util.RGBLike;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.LivingEntityMeta;
import net.minestom.server.entity.metadata.cube.SlimeMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.event.entity.EntityPotionAddEvent;
import net.minestom.server.event.entity.EntityPotionRemoveEvent;
import net.minestom.server.event.entity.EntityTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.gamerule.GameRule;
import net.minestom.server.item.component.PotionContents;
import net.minestom.server.particle.Particle;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.potion.PotionType;
import net.minestom.server.potion.TimedPotion;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.worldevent.WorldEvent;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link EffectFeature}
 */
public class VanillaEffectFeature implements EffectFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaEffectFeature> DEFINED = new DefinedFeature<>(
            FeatureType.EFFECT, VanillaEffectFeature::new,
            FeatureType.EXHAUSTION, FeatureType.FOOD, FeatureType.VERSION, FeatureType.FALL
    );

    public static final Tag<Map<PotionEffect, Integer>> DURATION_LEFT = Tag.Transient("effectDurationLeft");
    public static final Tag<Set<PotionEffect>> REPLACING_EFFECTS = Tag.Transient("replacingEffects");
    public static final Tag<Set<PotionEffect>> INTERNAL_EFFECT_UPDATES = Tag.Transient("internalEffectUpdates");
    public static final Tag<Map<PotionEffect, HiddenPotion>> HIDDEN_EFFECTS = Tag.Transient("hiddenEffects");
    public static final int DEFAULT_POTION_COLOR = 0xff385dc6;
    private static final int OOZING_SLIME_COUNT = 2;
    private static final int OOZING_SLIME_SIZE = 2;
    private static final int OOZING_SLIME_CHECK_RADIUS = 2;
    private static final int WEAVING_POSITION_ATTEMPTS = 15;
    private static final int WEAVING_RADIUS = 1;
    private static final int WEAVING_LEVEL_EVENT = 3018;
    private static final double BLOCK_EVENT_DISTANCE = 64.0;
    private static final float INFESTED_CHANCE = 0.1F;
    private static final float INFESTED_VELOCITY_SCALE = 0.3F;
    private static final float INFESTED_VERTICAL_VELOCITY_SCALE = 1.5F;

    private final FeatureConfiguration configuration;

    private ExhaustionFeature exhaustionFeature;
    private FoodFeature foodFeature;
    private CombatVersion version;

    public VanillaEffectFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
        CombatPotionEffects.registerAll();
        CombatPotionTypes.registerAll();
    }

    @Override
    public void initDependencies() {
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.foodFeature = this.configuration.get(FeatureType.FOOD);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(EntityDeathEvent.class, event -> {
            if (event.getEntity() instanceof LivingEntity entity) {
                this.applyWindChargedBurst(entity);
                this.spawnOozingSlimes(entity);
                this.spawnWeavingCobwebs(entity);
            }

            event.getEntity().removeTag(HIDDEN_EFFECTS);
            event.getEntity().removeTag(DURATION_LEFT);
            event.getEntity().clearEffects();
        });

        node.addListener(EntityDamageEvent.class, event -> {
            var entity = event.getEntity();

            if (!entity.hasEffect(PotionEffect.INFESTED) || VanillaDamageFeature.isDeferredDelivery(event.getDamage())) {
                return;
            }

            entity.scheduler().scheduleNextProcess(() -> {
                if (event.isCancelled() || entity.isRemoved()) return;

                this.spawnInfestedSilverfish(entity);
            });
        });

        node.addListener(EntityTickEvent.class, event -> {
            if (!(event.getEntity() instanceof LivingEntity entity)) return;
            var potionMap = this.getDurationLeftMap(entity);

            for (var timedPotion : entity.getActiveEffects()) {
                var potion = timedPotion.potion();
                var infinite = potion.duration() == Potion.INFINITE_DURATION;
                var elapsed = (int) (entity.getAliveTicks() - timedPotion.startingTicks());
                var remaining = infinite ? Potion.INFINITE_DURATION : Math.max(0, potion.duration() - elapsed);
                potionMap.put(potion.effect(), remaining);

                if (elapsed <= 0 || (!infinite && elapsed > potion.duration())) {
                    continue;
                }

                var tick = infinite ? (int) entity.getAliveTicks() : remaining + 1;
                var effect = CombatPotionEffects.get(potion.effect());

                if (effect.canApplyUpdateEffect(tick, potion.amplifier())) {
                    effect.applyUpdateEffect(entity, potion.amplifier(), this.exhaustionFeature, this.foodFeature);
                }
            }

            this.tickHiddenPotions(entity);

            if (entity.hasEffect(PotionEffect.ABSORPTION) && EntityUtil.getAbsorption(entity) <= 0.0F) {
                entity.removeEffect(PotionEffect.ABSORPTION);
            }

            if (potionMap.size() != entity.getActiveEffects().size()) {
                potionMap.keySet().removeIf(effect -> !entity.hasEffect(effect));
            }
        });

        node.addListener(EntityPotionAddEvent.class, event -> {
            if (!(event.getEntity() instanceof LivingEntity entity)) return;
            var potion = event.getPotion();

            if (this.isImmuneToPotion(entity, potion.effect())) {
                event.setCancelled(true);
                return;
            }

            var internalUpdate = this.getInternalEffectUpdates(entity).contains(potion.effect());
            if (!internalUpdate) {
                CombatPotionEffects.get(potion.effect()).onStarted(entity, potion.amplifier());
            }

            var currentPotion = entity.getEffect(potion.effect());
            if (!internalUpdate && currentPotion != null && this.updatePotionStack(entity, currentPotion, potion)) {
                event.setCancelled(true);
                return;
            }

            if (currentPotion != null) {
                this.getReplacingEffects(entity).add(potion.effect());
            }

            entity.scheduler().scheduleNextProcess(() -> {
                this.getReplacingEffects(entity).remove(potion.effect());

                if (!this.hasActivePotion(entity, potion)) {
                    return;
                }

                var potionMap = this.getDurationLeftMap(entity);
                potionMap.putIfAbsent(potion.effect(), potion.duration());

                var combatPotionEffect = CombatPotionEffects.get(potion.effect());
                combatPotionEffect.onApplied(entity, potion.amplifier(), this.version);

                this.updatePotionVisibility(entity);
            });
        });

        node.addListener(EntityPotionRemoveEvent.class, event -> {
            if (!(event.getEntity() instanceof LivingEntity entity)) return;

            var potion = event.getPotion();
            var effect = potion.effect();
            var durations = entity.getTag(DURATION_LEFT);

            if (durations != null) {
                durations.remove(effect);
            }

            if (this.getReplacingEffects(entity).remove(effect)) {
                return;
            }

            var active = entity.getEffect(effect);
            var depleted = effect == PotionEffect.ABSORPTION && EntityUtil.getAbsorption(entity) <= 0.0F;
            var expired = !depleted && active != null && active.potion() == potion && potion.duration() != Potion.INFINITE_DURATION
                    && entity.getAliveTicks() - active.startingTicks() >= potion.duration();
            var hidden = entity.getTag(HIDDEN_EFFECTS);

            if (!expired && hidden != null) {
                hidden.remove(effect);
            }

            CombatPotionEffects.get(effect).onRemoved(entity, potion.amplifier(), this.version);

            if (expired) {
                this.promoteHiddenPotion(entity, effect);
            }

            entity.scheduler().scheduleNextTick(() -> this.updatePotionVisibility(entity));
        });
    }

    private Map<PotionEffect, Integer> getDurationLeftMap(Entity entity) {
        var potionMap = entity.getTag(DURATION_LEFT);
        if (potionMap == null) {
            potionMap = new ConcurrentHashMap<>();
            entity.setTag(DURATION_LEFT, potionMap);
        }
        return potionMap;
    }

    private Set<PotionEffect> getReplacingEffects(Entity entity) {
        var replacingEffects = entity.getTag(REPLACING_EFFECTS);
        if (replacingEffects == null) {
            replacingEffects = ConcurrentHashMap.newKeySet();
            entity.setTag(REPLACING_EFFECTS, replacingEffects);
        }
        return replacingEffects;
    }

    private Set<PotionEffect> getInternalEffectUpdates(Entity entity) {
        var internalEffectUpdates = entity.getTag(INTERNAL_EFFECT_UPDATES);
        if (internalEffectUpdates == null) {
            internalEffectUpdates = ConcurrentHashMap.newKeySet();
            entity.setTag(INTERNAL_EFFECT_UPDATES, internalEffectUpdates);
        }
        return internalEffectUpdates;
    }

    private Map<PotionEffect, HiddenPotion> getHiddenEffects(Entity entity) {
        var hiddenEffects = entity.getTag(HIDDEN_EFFECTS);
        if (hiddenEffects == null) {
            hiddenEffects = new ConcurrentHashMap<PotionEffect, HiddenPotion>();
            entity.setTag(HIDDEN_EFFECTS, hiddenEffects);
        }
        return hiddenEffects;
    }

    private boolean hasActivePotion(LivingEntity entity, Potion potion) {
        return entity.getActiveEffects().stream()
                .anyMatch(timedPotion -> timedPotion.potion() == potion);
    }

    private boolean updatePotionStack(LivingEntity entity, TimedPotion currentTimedPotion, Potion potion) {
        var currentPotion = currentTimedPotion.potion();
        var currentDuration = this.getRemainingDuration(entity, currentTimedPotion);
        var activePotion = new Potion(currentPotion.effect(), currentPotion.amplifier(), currentDuration, currentPotion.flags());
        var hiddenEffects = this.getHiddenEffects(entity);
        var hiddenPotion = hiddenEffects.get(potion.effect());
        var activeChanged = false;

        if (potion.amplifier() > activePotion.amplifier()) {
            if (this.isShorterDurationThan(potion, activePotion)) {
                hiddenPotion = new HiddenPotion(activePotion, hiddenPotion);
                hiddenEffects.put(potion.effect(), hiddenPotion);
            }

            return false;
        }

        if (this.isShorterDurationThan(activePotion, potion)) {
            if (potion.amplifier() == activePotion.amplifier()) {
                activePotion = new Potion(potion.effect(), potion.amplifier(), potion.duration(), potion.flags());
                activeChanged = true;
            } else {
                hiddenPotion = this.updateHiddenPotion(hiddenPotion, potion);
                hiddenEffects.put(potion.effect(), hiddenPotion);
            }
        }

        var mergedFlags = this.mergePotionFlags(activePotion, potion, activeChanged);
        if (mergedFlags != activePotion.flags()) {
            activePotion = new Potion(activePotion.effect(), activePotion.amplifier(), activePotion.duration(), mergedFlags);
            activeChanged = true;
        }

        if (activeChanged) {
            this.replaceActivePotion(entity, activePotion, currentTimedPotion);
        }

        return true;
    }

    private HiddenPotion updateHiddenPotion(@Nullable HiddenPotion hiddenPotion, Potion potion) {
        if (hiddenPotion == null) {
            return new HiddenPotion(potion, null);
        }

        var currentPotion = hiddenPotion.potion();
        var nextHiddenPotion = hiddenPotion.hiddenPotion();

        if (potion.amplifier() > currentPotion.amplifier()) {
            if (this.isShorterDurationThan(potion, currentPotion)) {
                nextHiddenPotion = new HiddenPotion(currentPotion, nextHiddenPotion);
            }

            return new HiddenPotion(potion, nextHiddenPotion);
        }

        if (this.isShorterDurationThan(currentPotion, potion)) {
            if (potion.amplifier() == currentPotion.amplifier()) {
                currentPotion = potion;
            } else {
                nextHiddenPotion = this.updateHiddenPotion(nextHiddenPotion, potion);
            }
        }

        return new HiddenPotion(
                new Potion(currentPotion.effect(), currentPotion.amplifier(), currentPotion.duration(), this.mergePotionFlags(currentPotion, potion, false)),
                nextHiddenPotion
        );
    }

    private byte mergePotionFlags(Potion currentPotion, Potion potion, boolean activeChanged) {
        var flags = currentPotion.flags();
        var ambient = (potion.flags() & Potion.AMBIENT_FLAG) == Potion.AMBIENT_FLAG;
        var currentAmbient = (flags & Potion.AMBIENT_FLAG) == Potion.AMBIENT_FLAG;
        if (activeChanged || !ambient && currentAmbient) {
            flags = (byte) (ambient ? flags | Potion.AMBIENT_FLAG : flags & ~Potion.AMBIENT_FLAG);
        }

        flags = (byte) ((flags & ~(Potion.PARTICLES_FLAG | Potion.ICON_FLAG | Potion.BLEND_FLAG))
                | (potion.flags() & (Potion.PARTICLES_FLAG | Potion.ICON_FLAG | Potion.BLEND_FLAG)));
        return flags;
    }

    private boolean isShorterDurationThan(Potion potion, Potion otherPotion) {
        return potion.duration() != Potion.INFINITE_DURATION
                && (potion.duration() < otherPotion.duration() || otherPotion.duration() == Potion.INFINITE_DURATION);
    }

    private int getRemainingDuration(LivingEntity entity, TimedPotion timedPotion) {
        if (timedPotion.potion().duration() == Potion.INFINITE_DURATION) {
            return Potion.INFINITE_DURATION;
        }

        var durationLeft = this.getDurationLeftMap(entity).get(timedPotion.potion().effect());
        if (durationLeft != null) {
            return durationLeft;
        }

        var elapsedTicks = (int) (entity.getAliveTicks() - timedPotion.startingTicks());
        return Math.max(timedPotion.potion().duration() - elapsedTicks, 0);
    }

    private void tickHiddenPotions(LivingEntity entity) {
        var hiddenEffects = entity.getTag(HIDDEN_EFFECTS);
        if (hiddenEffects == null || hiddenEffects.isEmpty()) {
            return;
        }

        hiddenEffects.replaceAll((effect, hiddenPotion) -> this.tickHiddenPotion(hiddenPotion));
    }

    private HiddenPotion tickHiddenPotion(HiddenPotion hiddenPotion) {
        var potion = hiddenPotion.potion();
        var duration = potion.duration();
        if (duration != Potion.INFINITE_DURATION && duration > 0) {
            potion = new Potion(potion.effect(), potion.amplifier(), duration - 1, potion.flags());
        }

        var nextHiddenPotion = hiddenPotion.hiddenPotion() == null ? null : this.tickHiddenPotion(hiddenPotion.hiddenPotion());
        return new HiddenPotion(potion, nextHiddenPotion);
    }

    private void replaceActivePotion(LivingEntity entity, Potion potion, @Nullable TimedPotion previous) {
        entity.scheduler().scheduleNextProcess(() -> {
            if (entity.isDead() || entity.getEffect(potion.effect()) != previous) {
                return;
            }

            var updates = this.getInternalEffectUpdates(entity);
            updates.add(potion.effect());

            try {
                entity.addEffect(potion);
            } finally {
                updates.remove(potion.effect());
            }
        });
    }

    public static int getHiddenAmplifier(LivingEntity entity, PotionEffect potionEffect) {
        var hiddenEffects = entity.getTag(HIDDEN_EFFECTS);
        if (hiddenEffects == null) return -1;

        var hiddenPotion = hiddenEffects.get(potionEffect);
        return hiddenPotion == null || hiddenPotion.potion().duration() == 0 ? -1 : hiddenPotion.potion().amplifier();
    }

    private void promoteHiddenPotion(LivingEntity entity, PotionEffect potionEffect) {
        var hiddenEffects = entity.getTag(HIDDEN_EFFECTS);
        if (hiddenEffects == null) {
            return;
        }

        var hiddenPotion = hiddenEffects.remove(potionEffect);
        if (hiddenPotion == null || hiddenPotion.potion().duration() == 0) {
            return;
        }

        if (hiddenPotion.hiddenPotion() != null) {
            hiddenEffects.put(potionEffect, hiddenPotion.hiddenPotion());
        }

        this.replaceActivePotion(entity, hiddenPotion.potion(), null);
    }

    private boolean isImmuneToPotion(LivingEntity entity, PotionEffect potionEffect) {
        var entityType = entity.getEntityType();

        if ((potionEffect == PotionEffect.POISON || potionEffect == PotionEffect.REGENERATION)
                && EntityGroup.ignoresPoisonAndRegen(entity)) {
            return true;
        }

        return (entityType == EntityType.SILVERFISH && potionEffect == PotionEffect.INFESTED)
                || (entityType == EntityType.SLIME && potionEffect == PotionEffect.OOZING);
    }

    private record HiddenPotion(Potion potion, @Nullable HiddenPotion hiddenPotion) {
    }

    private void applyWindChargedBurst(LivingEntity entity) {
        if (!entity.hasEffect(PotionEffect.WIND_CHARGED)) return;

        var instance = entity.getInstance();

        if (instance == null) return;

        var random = ThreadLocalRandom.current();
        var position = entity.getPosition().add(0.0, entity.getBoundingBox().height() / 2.0F, 0.0);
        var power = 3.0F + random.nextFloat() * 2.0F;
        VanillaExplosionSupplier.windBurst(instance, entity, position, power, 1.0F, this.configuration.get(FeatureType.FALL));
    }

    private void spawnOozingSlimes(LivingEntity entity) {
        if (!entity.hasEffect(PotionEffect.OOZING)) return;

        var instance = entity.getInstance();

        if (instance == null) return;

        var maxEntityCramming = VanillaEnvironmentDamageFeature.crammingLimit(entity);
        var area = ProjectileUtil.inflate(ProjectileUtil.bounds(entity.getBoundingBox(), entity.getPosition()), OOZING_SLIME_CHECK_RADIUS);
        var nearbySlimes = maxEntityCramming < 1 ? 0 : EntityUtil.intersecting(instance, area, entity).stream()
                .filter(nearbyEntity -> nearbyEntity.getEntityType() == EntityType.SLIME)
                .limit(maxEntityCramming)
                .count();
        var spawnCount = maxEntityCramming < 1 ? OOZING_SLIME_COUNT : Math.clamp(maxEntityCramming - (int) nearbySlimes, 0, OOZING_SLIME_COUNT);
        var random = ThreadLocalRandom.current();

        for (var slimeNumber = 0; slimeNumber < spawnCount; slimeNumber++) {
            var slime = new LivingEntity(EntityType.SLIME);
            slime.getAttribute(Attribute.MAX_HEALTH).setBaseValue(OOZING_SLIME_SIZE * OOZING_SLIME_SIZE);
            slime.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.2F + 0.1F * OOZING_SLIME_SIZE);
            slime.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(OOZING_SLIME_SIZE);
            slime.setHealth((float) slime.getAttributeValue(Attribute.MAX_HEALTH));

            if (slime.getEntityMeta() instanceof SlimeMeta slimeMeta) {
                slimeMeta.setSize(OOZING_SLIME_SIZE);
            }

            var position = new Pos(entity.getPosition().x(), entity.getPosition().y() + 0.5, entity.getPosition().z(), random.nextFloat(360.0F), 0.0F);
            slime.setInstance(instance, position);
        }
    }

    private void spawnWeavingCobwebs(LivingEntity entity) {
        if (!entity.hasEffect(PotionEffect.WEAVING)) return;
        if (!this.canWeavingPlaceCobwebs(entity)) return;

        var instance = entity.getInstance();

        if (instance == null) return;

        var random = ThreadLocalRandom.current();
        var cobwebCount = random.nextInt(2, 4);
        var positions = new HashSet<BlockVec>();
        var origin = entity.getPosition();

        for (var attempt = 0; attempt < WEAVING_POSITION_ATTEMPTS; attempt++) {
            var blockPosition = new BlockVec(
                    origin.blockX() + random.nextInt(-WEAVING_RADIUS, WEAVING_RADIUS + 1),
                    origin.blockY() + random.nextInt(-WEAVING_RADIUS, WEAVING_RADIUS + 1),
                    origin.blockZ() + random.nextInt(-WEAVING_RADIUS, WEAVING_RADIUS + 1)
            );

            if (positions.contains(blockPosition)) {
                continue;
            }

            var block = instance.getBlock(blockPosition);
            var below = blockPosition.sub(0, 1, 0);

            if (!block.replaceable() || !instance.getBlock(below).solid()) {
                continue;
            }

            positions.add(blockPosition);

            if (positions.size() >= cobwebCount) {
                break;
            }
        }

        for (var position : positions) {
            instance.setBlock(position, Block.COBWEB);
            EffectUtil.sendNearby(instance, WorldEvent.fromId(WEAVING_LEVEL_EVENT), position.blockX(), position.blockY(), position.blockZ(), 0, BLOCK_EVENT_DISTANCE, false);
        }
    }

    private void spawnInfestedSilverfish(LivingEntity entity) {
        if (!entity.hasEffect(PotionEffect.INFESTED)) return;

        var instance = entity.getInstance();

        if (instance == null) return;

        var random = ThreadLocalRandom.current();

        if (random.nextFloat() > INFESTED_CHANCE) return;

        var spawnCount = random.nextInt(1, 3);
        var position = entity.getPosition();

        for (var silverfishNumber = 0; silverfishNumber < spawnCount; silverfishNumber++) {
            var silverfish = new LivingEntity(EntityType.SILVERFISH);
            silverfish.getAttribute(Attribute.MAX_HEALTH).setBaseValue(8.0);
            silverfish.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.25);
            silverfish.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(1.0);
            silverfish.setHealth((float) silverfish.getAttributeValue(Attribute.MAX_HEALTH));
            var randomAngle = (random.nextFloat() - 0.5F) * (float) Math.PI;
            var velocity = position.direction()
                    .mul(INFESTED_VELOCITY_SCALE)
                    .mul(1.0, INFESTED_VERTICAL_VELOCITY_SCALE, 1.0)
                    .rotateAroundY(randomAngle);

            silverfish.setVelocity(velocity.mul(MinecraftServer.TICK_PER_SECOND));
            silverfish.setInstance(instance, new Pos(position.x(), position.y() + entity.getBoundingBox().height() / 2.0, position.z(), random.nextFloat(360.0F), 0.0F));
            instance.playSoundExcept(null, Sound.sound(
                    SoundEvent.ENTITY_SILVERFISH_HURT,
                    Sound.Source.HOSTILE,
                    1.0F, 1.0F
            ), silverfish.getPosition());
        }
    }

    private boolean canWeavingPlaceCobwebs(LivingEntity entity) {
        return entity instanceof Player || GameRule.MOB_GRIEFING.defaultValue();
    }

    @Override
    public int getPotionColor(PotionContents contents) {
        if (contents.customColor() != null) {
            var rgbLike = contents.customColor();
            return PotionColorUtils.rgba(255, rgbLike.red(), rgbLike.green(), rgbLike.blue());
        } else if (contents.equals(PotionContents.EMPTY)) {
            return DEFAULT_POTION_COLOR;
        } else {
            var effects = this.getAllPotions(contents);
            var color = PotionColorUtils.getPotionColor(effects);
            return color == -1 ? DEFAULT_POTION_COLOR : color;
        }
    }

    @Override
    public List<Potion> getAllPotions(PotionType potionType,
                                      Collection<net.minestom.server.potion.CustomPotionEffect> customEffects) {
        var potions = new ArrayList<Potion>();

        var combatPotionType = CombatPotionTypes.get(potionType);
        if (combatPotionType != null) potions.addAll(combatPotionType.getEffects(this.version));

        potions.addAll(customEffects.stream().map((customPotion) ->
                new Potion(Objects.requireNonNull(customPotion.id()),
                        (byte)customPotion.amplifier(), customPotion.duration(),
                        PotionFlags.create(
                                customPotion.isAmbient(),
                                customPotion.showParticles(),
                                customPotion.showIcon()
                        ))).toList());

        return potions;
    }

    @Override
    public void updatePotionVisibility(LivingEntity entity) {
        boolean ambient;
        List<Particle> particles;
        boolean invisible;

        if (entity instanceof Player player && player.getGameMode() == GameMode.SPECTATOR) {
            ambient = false;
            particles = List.of();
            invisible = true;
        } else {
            var effects = entity.getActiveEffects();
            if (effects.isEmpty()) {
                ambient = false;
                particles = List.of();
                invisible = false;
            } else {
                ambient = true;
                particles = new ArrayList<>();

                for (var potion : effects) {
                    if (!potion.potion().isAmbient()) {
                        ambient = false;
                    }

                    if (potion.potion().hasParticles()) {
                        var effect = CombatPotionEffects.get(potion.potion().effect());
                        particles.add(effect.getParticle(potion.potion()));
                    }
                }

                invisible = entity.hasEffect(PotionEffect.INVISIBILITY);
            }
        }

        var potionVisibilityEvent = new PotionVisibilityEvent(entity, ambient, particles, invisible);
        EventDispatcher.callCancellable(potionVisibilityEvent, () -> {
            var meta = (LivingEntityMeta) entity.getEntityMeta();

            meta.setPotionEffectAmbient(potionVisibilityEvent.isAmbient());
            meta.setEffectParticles(potionVisibilityEvent.getParticles());
            meta.setInvisible(potionVisibilityEvent.isInvisible());
        });
    }

    @Override
    public void addArrowEffects(LivingEntity entity, Arrow arrow) {
        var potionContents = arrow.getPotion();
        var durationScale = arrow.getPotionDurationScale();

        var combatPotionType = CombatPotionTypes.get(potionContents.potion());
        if (combatPotionType != null) {
            for (var potion : combatPotionType.getEffects(this.version)) {
                var combatPotionEffect = CombatPotionEffects.get(potion.effect());
                if (combatPotionEffect.isInstant()) {
                    combatPotionEffect.applyInstantEffect(arrow, null,
                            entity, potion.amplifier(), 1.0, this.exhaustionFeature, this.foodFeature);
                } else {
                    var duration = Math.max((int) (potion.duration() * durationScale), 1);
                    entity.addEffect(new Potion(potion.effect(), potion.amplifier(), duration, potion.flags()));
                }
            }
        }

        if (potionContents.customEffects().isEmpty()) return;

        potionContents.customEffects().stream().map(customPotion ->
                        new Potion(Objects.requireNonNull(customPotion.id()),
                                (byte)customPotion.amplifier(), customPotion.duration(),
                                PotionFlags.create(
                                        customPotion.isAmbient(),
                                        customPotion.showParticles(),
                                        customPotion.showIcon()
                                )))
                .forEach(potion -> {
                    var combatPotionEffect = CombatPotionEffects.get(potion.effect());
                    if (combatPotionEffect.isInstant()) {
                        combatPotionEffect.applyInstantEffect(arrow, null,
                                entity, potion.amplifier(), 1.0, this.exhaustionFeature, this.foodFeature);
                    } else {
                        var duration = Math.max((int) (potion.duration() * durationScale), 1);
                        entity.addEffect(new Potion(potion.effect(), potion.amplifier(),
                                duration, potion.flags()));
                    }
                });
    }

    @Override
    public void addSplashPotionEffects(LivingEntity entity, PotionContents potionContents, double proximity,
                                       @Nullable Entity source, @Nullable Entity attacker) {
        for (var potion : this.getAllPotions(potionContents)) {
            var combatPotionEffect = CombatPotionEffects.get(potion.effect());
            if (combatPotionEffect.isInstant()) {
                combatPotionEffect.applyInstantEffect(source, attacker,
                        entity, potion.amplifier(), proximity, this.exhaustionFeature, this.foodFeature);
            } else {
                var duration = potion.duration();
                if (this.version.legacy()) duration = (int) Math.floor(duration * 0.75);
                duration = (int) (proximity * (double) duration + 0.5);

                if (duration > 20) {
                    entity.addEffect(new Potion(potion.effect(), potion.amplifier(), duration, potion.flags()));
                }
            }
        }
    }

    @Override
    public void addLingeringPotionEffects(LivingEntity entity, PotionContents potionContents,
                                          @Nullable Entity source, @Nullable Entity attacker) {
        for (var potion : this.getAllPotions(potionContents)) {
            var combatPotionEffect = CombatPotionEffects.get(potion.effect());

            if (combatPotionEffect.isInstant()) {
                combatPotionEffect.applyInstantEffect(source, attacker,
                        entity, potion.amplifier(), 0.5, this.exhaustionFeature, this.foodFeature);
            } else {
                var duration = Math.max(potion.duration() / 4, 1);
                entity.addEffect(new Potion(potion.effect(), potion.amplifier(), duration, potion.flags()));
            }
        }
    }
}
