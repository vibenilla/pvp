package io.github.togar2.pvp.feature.damage;

import io.github.togar2.pvp.damage.DamageTypeInfo;
import io.github.togar2.pvp.entity.projectile.AbstractArrow;
import io.github.togar2.pvp.events.EntityPreDeathEvent;
import io.github.togar2.pvp.events.FinalDamageEvent;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.armor.ArmorFeature;
import io.github.togar2.pvp.feature.block.BlockFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.food.ExhaustionFeature;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.feature.knockback.KnockbackFeature;
import io.github.togar2.pvp.feature.knockback.VehicleKnockback;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import io.github.togar2.pvp.feature.provider.DifficultyProvider;
import io.github.togar2.pvp.feature.totem.TotemFeature;
import io.github.togar2.pvp.feature.tracking.TrackingFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.RegistryTags;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.item.SnowballMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.event.entity.EntityDespawnEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.Material;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

import org.jspecify.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link DamageFeature}.
 * Supports blocking, knockback, totems, armor, etc.
 */
public class VanillaDamageFeature implements DamageFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaDamageFeature> DEFINED = new DefinedFeature<>(
            FeatureType.DAMAGE, VanillaDamageFeature::new, VanillaDamageFeature::initPlayer,
            FeatureType.DIFFICULTY, FeatureType.BLOCK, FeatureType.ARMOR, FeatureType.TOTEM,
            FeatureType.EXHAUSTION, FeatureType.KNOCKBACK, FeatureType.TRACKING,
            FeatureType.ITEM_DAMAGE, FeatureType.ENCHANTMENT, FeatureType.VERSION
    );

    public static final Tag<Long> NEW_DAMAGE_TIME = Tag.Long("newDamageTime");
    public static final Tag<Float> LAST_DAMAGE_AMOUNT = Tag.Float("lastDamageAmount");
    private static final Tag<Boolean> HURT_MARKED = Tag.Transient("pvp:hurtMarked");
    private static final Tag<Object> LIFE = Tag.Transient("pvp:deferredDamageLife");
    private static final Tag<DeferredHit> DELIVERY = Tag.Transient("pvp:deferredDamage");

    private final FeatureConfiguration configuration;

    private DifficultyProvider difficultyProvider;

    private BlockFeature blockFeature;
    private ArmorFeature armorFeature;
    private TotemFeature totemFeature;
    private ExhaustionFeature exhaustionFeature;
    private KnockbackFeature knockbackFeature;
    private TrackingFeature trackingFeature;
    private ItemDamageFeature itemDamageFeature;
    private EnchantmentFeature enchantmentFeature;

    private CombatVersion version;

    public VanillaDamageFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    private static void initPlayer(Player player, PlayerInitReason reason) {
        if (reason != PlayerInitReason.RESPAWN) return;

        player.removeTag(NEW_DAMAGE_TIME);
        player.removeTag(LAST_DAMAGE_AMOUNT);
        player.removeTag(HURT_MARKED);
    }

    public static boolean markedHurt(LivingEntity entity) {
        return !Boolean.FALSE.equals(entity.getTag(HURT_MARKED));
    }

    public static boolean isInHurtWindow(LivingEntity entity) {
        var deadline = entity.getTag(NEW_DAMAGE_TIME);
        return deadline != null && entity.getAliveTicks() < deadline;
    }

    public static boolean isDeferredDelivery(Damage damage) {
        return damage.hasTag(DELIVERY);
    }

    public static boolean knocksBackWithoutDamage(Damage damage) {
        var source = damage.getSource();
        var weapons = Material.staticRegistry().getTag(Key.key("minecraft:knocks_back_players_even_with_zero_damage"));

        if (source instanceof LivingEntity living) {
            return RegistryTags.contains(weapons, VanillaTridentFeature.attackWeapon(living).material());
        }

        if (source instanceof AbstractArrow arrow) {
            return RegistryTags.contains(weapons, arrow.getWeaponItem().material());
        }

        if (source != null && source.getEntityMeta() instanceof SnowballMeta snowball) {
            var item = snowball.getItem();
            return RegistryTags.contains(weapons, item.isAir() ? Material.SNOWBALL : item.material());
        }

        return false;
    }

    @Override
    public void initDependencies() {
        this.difficultyProvider = this.configuration.get(FeatureType.DIFFICULTY);
        this.blockFeature = this.configuration.get(FeatureType.BLOCK);
        this.armorFeature = this.configuration.get(FeatureType.ARMOR);
        this.totemFeature = this.configuration.get(FeatureType.TOTEM);
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.knockbackFeature = this.configuration.get(FeatureType.KNOCKBACK);
        this.trackingFeature = this.configuration.get(FeatureType.TRACKING);
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
        this.enchantmentFeature = this.configuration.get(FeatureType.ENCHANTMENT);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(EntityDamageEvent.class, this::handleDamage);
        node.addListener(EntityDeathEvent.class, event -> event.getEntity().removeTag(LIFE));
        node.addListener(EntityDespawnEvent.class, event -> event.getEntity().removeTag(LIFE));
    }

    protected void handleDamage(EntityDamageEvent event) {
        if (event.isCancelled()) {
            return;
        }

        var shouldAnimate = event.shouldAnimate();

        event.setAnimation(false);
        var sound = event.getSound();
        event.setSound(null);

        var entity = event.getEntity();
        var damage = event.getDamage();
        var attacker = damage.getAttacker();

        var damageType = MinecraftServer.getDamageTypeRegistry().get(damage.getType());
        assert damageType != null;

        var pending = damage.getTag(DELIVERY);

        if (pending != null) {
            this.finishDamage(event, damageType, pending.playSounds(), pending.excludeVictim(), null, null, pending.healthDamage());
            return;
        }

        entity.setTag(HURT_MARKED, false);

        var typeInfo = DamageTypeInfo.of(damage.getType());

        if (entity instanceof Player player
                && player.isInvulnerable()
                && !this.bypassesInvulnerability(damageType)) {
            event.setCancelled(true);
            return;
        }

        if (entity instanceof Player player && attacker instanceof Player attackingPlayer
                && !EntityUtil.canHarmPlayer(attackingPlayer, player)) {
            event.setCancelled(true);
            return;
        }

        if (this.isImmuneToDamageFromEnchantments(entity, damage, damageType)) {
            event.setCancelled(true);
            return;
        }

        if (entity instanceof Player player) {
            var scalesWithDifficulty = typeInfo.shouldScaleWithDifficulty(damage);

            if (scalesWithDifficulty) {
                damage.setAmount(this.scaleWithDifficulty(player, damage.getAmount()));
            }

            if (damage.getAmount() == 0.0F && (this.version.modern() ? !knocksBackWithoutDamage(damage) : scalesWithDifficulty)) {
                event.setCancelled(true);
                return;
            }
        }

        if (typeInfo.fire() && (entity.hasEffect(PotionEffect.FIRE_RESISTANCE) || entity.getEntityType().fireImmune())) {
            event.setCancelled(true);
            return;
        }

        var incoming = Math.max(0.0F, damage.getAmount());
        damage.setAmount(incoming);
        var canBlock = this.blockFeature.isDamageBlocked(entity, damage);
        var metadata = canBlock && this.version.modern() ? entity.getLivingEntityMeta() : null;
        var blockingHand = metadata != null && metadata.isHandActive() ? metadata.getActiveHand() : null;
        var fullyBlocked = canBlock && this.blockFeature.applyBlock(entity, damage);
        var blocked = fullyBlocked || damage.getAmount() < incoming;
        var blockingItemBroke = blocked && blockingHand != null && entity.getItemInHand(blockingHand).isAir();

        var amount = damage.getAmount();

        if (typeInfo.freeze() && RegistryTags.contains(RegistryTags.FREEZE_HURTS_EXTRA_TYPES, entity.getEntityType())) {
            amount *= 5.0F;
        }

        if (typeInfo.damagesHelmet() && !entity.getEquipment(EquipmentSlot.HELMET).isAir()) {
            if (entity instanceof Player) {
                this.itemDamageFeature.damageArmor(entity, damageType, amount, EquipmentSlot.HELMET);
            }

            amount *= 0.75F;
        }

        if (!Float.isFinite(amount)) {
            amount = Float.MAX_VALUE;
        }

        var amountBeforeProcessing = amount;

        var hurtSoundAndAnimation = true;

        if (isInHurtWindow(entity) && !this.hasDamageTag(damage, "bypasses_cooldown")) {
            var lastDamage = entity.hasTag(LAST_DAMAGE_AMOUNT) ? entity.getTag(LAST_DAMAGE_AMOUNT) : 0.0F;

            if (amount <= lastDamage) {
                event.setCancelled(true);
                return;
            }

            hurtSoundAndAnimation = false;
            amount = amount - lastDamage;
        }

        if (entity instanceof Player && !typeInfo.bypassesArmor()) {
            this.itemDamageFeature.damageArmor(
                    entity, damageType, amount,
                    EquipmentSlot.BOOTS, EquipmentSlot.LEGGINGS, EquipmentSlot.CHESTPLATE, EquipmentSlot.HELMET
            );
        }

        amount = this.armorFeature.getDamageWithProtection(entity, damageType, amount,
                attacker instanceof LivingEntity livingAttacker ? livingAttacker : null);

        damage.setAmount(amount);
        var finalDamageEvent = new FinalDamageEvent(entity, damage, 10, shouldAnimate);
        EventDispatcher.call(finalDamageEvent);

        if (finalDamageEvent.isCancelled()) {
            event.setCancelled(true);
            return;
        }

        if (fullyBlocked && CombatRule.SHIELD_STUNNING.on(entity)) {
            event.setCancelled(true);
            return;
        }

        entity.setTag(LAST_DAMAGE_AMOUNT, amountBeforeProcessing);

        var velocityBeforeKnockback = entity.getVelocity();
        var sendDamage = hurtSoundAndAnimation && (!blocked || blockingItemBroke) && finalDamageEvent.shouldAnimate();
        var excludeVictim = sendDamage || blocked && this.version.modern();
        var markHurt = hurtSoundAndAnimation && !fullyBlocked && !this.hasDamageTag(damage, "no_impact");
        var knockback = hurtSoundAndAnimation && !fullyBlocked && !this.hasDamageTag(damage, "no_knockback");

        if (hurtSoundAndAnimation) {
            entity.setTag(NEW_DAMAGE_TIME, entity.getAliveTicks() + finalDamageEvent.getInvulnerabilityTicks());

            if (sendDamage) {
                entity.sendPacketToViewersAndSelf(new DamageEventPacket(
                        entity.getEntityId(),
                        damage.getType(),
                        damage.getAttacker() == null ? null : damage.getAttacker().getEntityId(),
                        damage.getSource() == null ? null : damage.getSource().getEntityId(),
                        damage.getSourcePosition()
                ));
            }

            if (knockback && !markHurt) {
                CombatPlayer.withoutVelocityUpdate(entity, () -> this.knockbackFeature.applyDamageKnockback(damage, entity, blocked));
            } else if (knockback) {
                this.knockbackFeature.applyDamageKnockback(damage, entity, blocked);
            } else if (markHurt) {
                VehicleKnockback.setVelocity(entity, entity.getVelocity());
            }
        }

        entity.setTag(HURT_MARKED, markHurt);

        if (fullyBlocked) {
            if (entity instanceof Player player && this.version.modern()) {
                this.trackingFeature.recordAttacker(player, damage);
            }

            if (hurtSoundAndAnimation) {
                this.playDamageSounds(entity, damage, sound, excludeVictim, false);
            }

            event.setCancelled(true);
            return;
        }

        var healthDamage = Math.max(0.0F, damage.getAmount() - EntityUtil.getAbsorption(entity));

        if (entity instanceof Player player && healthDamage >= player.getHealth()
                && this.deferLethalHit(player, damage, damageType, healthDamage, hurtSoundAndAnimation, excludeVictim)) {
            damage.setAmount(0.0F);
            return;
        }

        this.finishDamage(event, damageType, hurtSoundAndAnimation, excludeVictim, sound,
                knockback ? velocityBeforeKnockback : null, healthDamage);
    }

    private boolean deferLethalHit(Player player, Damage damage, DamageType type, float healthDamage, boolean playSounds, boolean excludeVictim) {
        if (!CombatRule.ANTI_GHOST.on(player) || this.totemFeature == TotemFeature.NO_OP || damage.getAmount() > 500.0F
                || this.bypassesInvulnerability(type) || player.getItemInMainHand().has(DataComponents.DEATH_PROTECTION)
                || player.getItemInOffHand().has(DataComponents.DEATH_PROTECTION)) {
            return false;
        }

        var delay = Math.min(5, CombatRule.latencyTicks(player));

        if (delay <= 0) {
            return false;
        }

        if (!player.hasTag(LIFE)) {
            player.setTag(LIFE, new Object());
        }

        var life = player.getTag(LIFE);
        var instance = player.getInstance();
        var snapshot = new Damage(damage.getType(), damage.getSource(), damage.getAttacker(), damage.getSourcePosition(), healthDamage);
        var recordDamage = this.trackingFeature.deferDamage(player, snapshot);
        var delivery = new Damage(damage.getType(), damage.getSource(), damage.getAttacker(), damage.getSourcePosition(), 0.0F);
        player.scheduler().scheduleTask(() -> {
            if (player.getTag(LIFE) != life || !player.isOnline() || player.isRemoved() || player.isDead()
                    || player.getInstance() != instance) {
                return;
            }

            var amount = player.getHealth() + player.getAdditionalHearts();
            delivery.setAmount(amount - player.getAdditionalHearts() < player.getHealth() ? Math.nextUp(amount) : amount);
            delivery.setTag(DELIVERY, new DeferredHit(healthDamage, playSounds, excludeVictim, recordDamage));

            try {
                player.damage(delivery);
            } finally {
                delivery.removeTag(DELIVERY);
            }
        }, TaskSchedule.tick(delay), TaskSchedule.stop());
        return true;
    }

    private void finishDamage(EntityDamageEvent event, DamageType damageType, boolean playSounds, boolean excludeVictim,
                              @Nullable SoundEvent sound, @Nullable Vec previousVelocity, float recordedDamage) {
        var entity = event.getEntity();
        var damage = event.getDamage();
        var absorption = EntityUtil.getAbsorption(entity);
        var healthDamage = Math.max(0.0F, damage.getAmount() - absorption);
        var lethal = healthDamage >= entity.getHealth();

        if (lethal && this.totemFeature.tryProtect(entity, damageType)) {
            this.recordDamage(entity, damage, damageType, recordedDamage);
            damage.setAmount(0.0F);
            return;
        }

        if (lethal) {
            var amount = damage.getAmount();
            var preDeath = new EntityPreDeathEvent(entity, damage);
            EventDispatcher.call(preDeath);
            damage.setAmount(amount);

            if (preDeath.isCancelled() || preDeath.isCancelDeath()) {
                if (previousVelocity != null) {
                    VehicleKnockback.setVelocity(entity, previousVelocity);
                }

                if (preDeath.isCancelDeath()) {
                    damage.setAmount(0.0F);
                }

                event.setCancelled(preDeath.isCancelled());
                return;
            }

            sound = entity instanceof Player ? SoundEvent.ENTITY_PLAYER_DEATH : SoundEvent.ENTITY_GENERIC_DEATH;
        } else if (entity instanceof Player && sound == SoundEvent.ENTITY_PLAYER_HURT && damageType.effects() != null) {
            sound = switch (damageType.effects()) {
                case "drowning" -> SoundEvent.ENTITY_PLAYER_HURT_DROWN;
                case "burning" -> SoundEvent.ENTITY_PLAYER_HURT_ON_FIRE;
                case "poking" -> SoundEvent.ENTITY_PLAYER_HURT_SWEET_BERRY_BUSH;
                case "freezing" -> SoundEvent.ENTITY_PLAYER_HURT_FREEZE;
                default -> sound;
            };
        }

        this.recordDamage(entity, damage, damageType, recordedDamage);

        if (!(entity instanceof Player)) {
            EntityUtil.setAbsorption(entity, Math.max(0.0F, absorption - damage.getAmount()));
            damage.setAmount(healthDamage);
        }

        if (playSounds) {
            this.playDamageSounds(entity, damage, sound, excludeVictim, lethal);
        }
    }

    private void recordDamage(LivingEntity entity, Damage damage, DamageType type, float healthDamage) {
        if (!(entity instanceof Player player)) {
            return;
        }

        if (healthDamage > 0.0F) {
            this.exhaustionFeature.addDamageExhaustion(player, type);
        }

        var pending = damage.getTag(DELIVERY);

        if (pending != null) {
            pending.recordDamage().run();
        } else if (healthDamage > 0.0F || this.version.legacy()) {
            var snapshot = new Damage(damage.getType(), damage.getSource(), damage.getAttacker(), damage.getSourcePosition(), healthDamage);
            this.trackingFeature.recordDamage(player, damage.getAttacker(), snapshot);
        } else {
            this.trackingFeature.recordAttacker(player, damage);
        }
    }

    private void playDamageSounds(LivingEntity entity, Damage damage, @Nullable SoundEvent sound, boolean excludeVictim, boolean lethal) {
        if (entity.isSilent()) {
            return;
        }

        var random = ThreadLocalRandom.current();
        var source = entity instanceof Player ? Sound.Source.PLAYER : Sound.Source.HOSTILE;

        if (sound != null && (lethal || !this.hasDamageTag(damage, "no_hurt_sound"))) {
            var pitch = entity instanceof Player ? 1.0F : (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F;
            var packet = new SoundEffectPacket(sound, source, entity.getPosition(), 1.0F, pitch, random.nextLong());

            if (excludeVictim && entity instanceof Player) {
                entity.sendPacketToViewers(packet);
            } else {
                entity.sendPacketToViewersAndSelf(packet);
            }
        }

        if (damage.getType().equals(DamageType.THORNS)) {
            entity.sendPacketToViewersAndSelf(new SoundEffectPacket(SoundEvent.ENCHANT_THORNS_HIT, source,
                    entity.getPosition(), 1.0F, 1.0F, random.nextLong()));
        }
    }

    private boolean hasDamageTag(Damage damage, String name) {
        var tag = MinecraftServer.process().damageType().getTag(Key.key("minecraft", name));

        return tag != null && tag.contains(damage.getType());
    }

    private boolean isImmuneToDamageFromEnchantments(LivingEntity entity, Damage damage, DamageType damageType) {
        var burnFromStepping = MinecraftServer.process().damageType().getTag(Key.key("minecraft:burn_from_stepping"));

        return burnFromStepping != null
                && burnFromStepping.contains(damage.getType())
                && !this.bypassesInvulnerability(damageType)
                && this.enchantmentFeature.getEquipmentLevel(entity, Enchantment.FROST_WALKER) > 0;
    }

    private boolean bypassesInvulnerability(DamageType damageType) {
        var bypassesInvulnerability = MinecraftServer.process().damageType().getTag(Key.key("minecraft:bypasses_invulnerability"));

        return bypassesInvulnerability != null
                && bypassesInvulnerability.contains(MinecraftServer.getDamageTypeRegistry().getKey(damageType));
    }

    protected float scaleWithDifficulty(Player player, float amount) {
        return switch (this.difficultyProvider.getValue(player)) {
            case PEACEFUL -> 0.0F;
            case EASY -> Math.min(amount / 2.0F + 1.0F, amount);
            case HARD -> amount * 3.0F / 2.0F;
            default -> amount;
        };
    }

    private record DeferredHit(float healthDamage, boolean playSounds, boolean excludeVictim, Runnable recordDamage) {
    }
}
