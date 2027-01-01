package io.github.togar2.pvp.feature.attack;

import io.github.togar2.pvp.entity.DamageableEntity;
import io.github.togar2.pvp.entity.projectile.WindCharge;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.cooldown.AttackCooldownFeature;
import io.github.togar2.pvp.feature.cooldown.VanillaAttackCooldownFeature;
import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.food.ExhaustionFeature;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.feature.knockback.KnockbackFeature;
import io.github.togar2.pvp.feature.projectile.VanillaTridentFeature;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import io.github.togar2.pvp.player.CombatPlayer;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.ProjectileUtil;
import io.github.togar2.pvp.utils.RegistryTags;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.ExperienceOrb;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.other.ArmorStandMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.item.PlayerBeginItemUseEvent;
import net.minestom.server.event.item.PlayerCancelItemUseEvent;
import net.minestom.server.event.player.PlayerStabEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.KineticWeapon;
import net.minestom.server.item.component.SwingAnimation;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.network.packet.server.play.EntityAnimationPacket;
import net.minestom.server.network.packet.server.play.SwingAnimationPacket;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VanillaSpearFeature implements SpearFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaSpearFeature> DEFINED = new DefinedFeature<>(
        FeatureType.SPEAR, VanillaSpearFeature::new,
        FeatureType.ITEM_DAMAGE, FeatureType.ENCHANTMENT, FeatureType.KNOCKBACK, FeatureType.EXHAUSTION, FeatureType.FALL,
        FeatureType.ATTACK_COOLDOWN, FeatureType.PLAYER_STATE
    );
    public static final Tag<Long> SPEAR_USE_START = Tag.Long("spearUseStart");
    private static final Tag<Map<UUID, Long>> RECENT_STABS = Tag.Transient("spearRecentStabs");
    private static final List<SoundEvent> LUNGE_SOUNDS = List.of(
        SoundEvent.ITEM_SPEAR_LUNGE_1, SoundEvent.ITEM_SPEAR_LUNGE_2, SoundEvent.ITEM_SPEAR_LUNGE_3
    );

    private final FeatureConfiguration configuration;
    private ItemDamageFeature itemDamageFeature;
    private EnchantmentFeature enchantmentFeature;
    private KnockbackFeature knockbackFeature;
    private ExhaustionFeature exhaustionFeature;
    private FallFeature fallFeature;
    private AttackCooldownFeature attackCooldownFeature;
    private PlayerStateFeature playerStateFeature;

    public VanillaSpearFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    public static boolean isSpear(Material material) {
        var stack = ItemStack.of(material);
        return stack.has(DataComponents.PIERCING_WEAPON) || stack.has(DataComponents.KINETIC_WEAPON);
    }

    @Override
    public void initDependencies() {
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
        this.enchantmentFeature = this.configuration.get(FeatureType.ENCHANTMENT);
        this.knockbackFeature = this.configuration.get(FeatureType.KNOCKBACK);
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.fallFeature = this.configuration.get(FeatureType.FALL);
        this.attackCooldownFeature = this.configuration.get(FeatureType.ATTACK_COOLDOWN);
        this.playerStateFeature = this.configuration.get(FeatureType.PLAYER_STATE);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerStabEvent.class, event -> this.jab(event.getPlayer(), event.getItemStack()));
        node.addListener(PlayerBeginItemUseEvent.class, event -> {
            var kinetic = event.getItemStack().get(DataComponents.KINETIC_WEAPON);

            if (kinetic == null || event.isCancelled() || event.getItemUseDuration() <= 0L) return;

            var player = event.getPlayer();
            player.setTag(SPEAR_USE_START, player.getAliveTicks());
            player.setTag(RECENT_STABS, new HashMap<>());

            if (kinetic.sound() != null) {
                player.getViewersAsAudience().playSound(Sound.sound(kinetic.sound(), Sound.Source.PLAYER, 1.0F, 1.0F), player);
            }
        });
        node.addListener(PlayerCancelItemUseEvent.class, event -> this.clearUse(event.getPlayer()));
        node.addListener(PlayerTickEvent.class, event -> this.tickUse(event.getPlayer()));
    }

    private void clearUse(Player player) {
        player.removeTag(SPEAR_USE_START);
        player.removeTag(RECENT_STABS);
    }

    private void jab(Player player, ItemStack stack) {
        var piercing = stack.get(DataComponents.PIERCING_WEAPON);

        if (piercing == null || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return;

        if (this.attackCooldownFeature.cannotAttackWith(player, stack, 5.0)) return;

        var baseDamage = (float) player.getAttributeValue(Attribute.ATTACK_DAMAGE);
        var animation = stack.get(DataComponents.ATTACK_ANIMATION, SwingAnimation.DEFAULT);
        var hit = false;

        for (var target : this.findTargets(player, stack)) {
            hit |= this.stab(player, target, stack, PlayerHand.MAIN, baseDamage, true, piercing.dealsKnockback(), piercing.dismounts());
        }

        this.attackCooldownFeature.resetCooldownProgress(player);
        this.lunge(player);

        if (hit && piercing.hitSound() != null) {
            ViewUtil.viewersAndSelf(player).playSound(Sound.sound(piercing.hitSound(), Sound.Source.PLAYER, 1.0F, 1.0F), player);
        }

        if (piercing.sound() != null) {
            player.getViewersAsAudience().playSound(Sound.sound(piercing.sound(), Sound.Source.PLAYER, 1.0F, 1.0F), player);
        }

        if (VanillaAttackCooldownFeature.startSwing(player, animation)) {
            player.sendPacketToViewers(new SwingAnimationPacket(player.getEntityId(), PlayerHand.MAIN, animation));
        }
    }

    private void lunge(Player player) {
        var enchantments = player.getItemInMainHand().get(DataComponents.ENCHANTMENTS);

        if (enchantments == null || this.enchantmentFeature == EnchantmentFeature.NO_OP) return;

        var level = enchantments.level(Enchantment.LUNGE);

        if (level <= 0 || player.getVehicle() != null || player.isFlyingWithElytra() || FluidUtil.isTouchingWater(player)) return;

        if (player.getGameMode() != GameMode.CREATIVE && player.getFood() < 7) return;

        this.itemDamageFeature.damageEquipment(player, EquipmentSlot.MAIN_HAND, 1);
        this.exhaustionFeature.addExhaustion(player, 4.0F * level);
        var direction = player.getPosition().direction().withY(0.0);
        var impulse = direction.mul(0.458F * level * ServerProperties.SERVER_TICKS_PER_SECOND.get());
        player.setVelocity(player.getVelocity().add(impulse));

        if (player instanceof CombatPlayer combatPlayer) {
            combatPlayer.sendAttackKnockback(player.getVelocity());
        }

        this.fallFeature.applyPostImpulseGraceTime(player, 10);
        var sound = LUNGE_SOUNDS.get(Math.min(level, LUNGE_SOUNDS.size()) - 1);
        ViewUtil.viewersAndSelf(player).playSound(Sound.sound(sound, Sound.Source.PLAYER, 1.0F, 1.0F), player);
    }

    private void tickUse(Player player) {
        var contacts = player.getTag(RECENT_STABS);

        if (contacts == null) return;

        var hand = player.getItemUseHand();
        var stack = hand == null ? ItemStack.AIR : player.getItemInHand(hand);
        var kinetic = stack.get(DataComponents.KINETIC_WEAPON);

        if (hand == null || kinetic == null || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
            this.clearUse(player);
            return;
        }

        var elapsed = player.getCurrentItemUseTime() - kinetic.delayTicks();

        if (elapsed < 0L) return;

        var tick = player.getAliveTicks();
        contacts.values().removeIf(previous -> tick - previous >= kinetic.contactCooldownTicks());
        var direction = player.getPosition().direction();
        var speed = direction.dot(this.playerStateFeature.getKnownMovement(player));
        var baseDamage = (float) player.getAttribute(Attribute.ATTACK_DAMAGE).getBaseValue();
        var hit = false;

        for (var target : this.findTargets(player, stack)) {
            if (contacts.putIfAbsent(target.getUuid(), tick) != null) continue;

            var movingEntity = target instanceof Player ? target : this.rootVehicle(target);
            var targetSpeed = direction.dot(this.playerStateFeature.getKnownMovement(movingEntity));
            var relativeSpeed = Math.max(0.0, speed - targetSpeed);
            var dismount = this.matches(kinetic.dismountConditions(), elapsed, speed, relativeSpeed);
            var knockback = this.matches(kinetic.knockbackConditions(), elapsed, speed, relativeSpeed);
            var damage = this.matches(kinetic.damageConditions(), elapsed, speed, relativeSpeed);

            if (!dismount && !knockback && !damage) continue;

            var amount = baseDamage + (float) Math.floor(relativeSpeed * kinetic.damageMultiplier());
            hit |= this.stab(player, target, stack, hand, amount, damage, knockback, dismount);
        }

        if (hit) player.triggerStatus((byte) 2);
    }

    private boolean matches(KineticWeapon.@Nullable Condition condition, long elapsed, double speed, double relativeSpeed) {
        return condition != null && elapsed <= condition.maxDurationTicks()
            && speed >= condition.minSpeed() && relativeSpeed >= condition.minRelativeSpeed();
    }

    private boolean stab(Player player, Entity target, ItemStack stack, PlayerHand hand, float baseDamage,
                         boolean damage, boolean knockback, boolean dismount) {
        if (target.getEntityMeta() instanceof InteractionMeta interaction && !interaction.getResponse()) return false;

        var attackWeapon = VanillaTridentFeature.attackWeapon(player);
        var bonus = this.enchantmentFeature.getAttackDamage(attackWeapon, target);

        if (player.getItemUseHand() != hand) {
            var progress = (float) this.attackCooldownFeature.getAttackCooldownProgress(player);
            bonus *= progress;
            baseDamage *= 0.2F + progress * progress * 0.8F;
        }

        if (knockback && AttackEffects.deflect(player, target, true)) return true;

        var previousHealth = target instanceof LivingEntity living ? living.getHealth() : 0.0F;
        var previousHeight = target.getBoundingBox().height();
        var beforeHit = target.getVelocity();
        var damageType = stack.get(DataComponents.DAMAGE_TYPE, DamageType.PLAYER_ATTACK);
        var source = new Damage(damageType, player, player, null, baseDamage + bonus);
        var damaged = damage && (knockback ? AttackEffects.hit(this.knockbackFeature, player, target, source, 0.4F)
                : AttackEffects.damage(target, source));

        if (knockback) {
            if (!damaged) AttackEffects.knockback(this.knockbackFeature, player, target, 0.4F, beforeHit, false);

            var extra = this.enchantmentFeature.getKnockback(player, attackWeapon);
            AttackEffects.knockback(this.knockbackFeature, player, target, extra, beforeHit, false);
        }

        var vehicle = target.getVehicle();
        var protectedRiders = EntityType.staticRegistry().getTag(Key.key("minecraft:cannot_be_dismounted_by_item_usage"));
        var dismounted = dismount && vehicle != null && !RegistryTags.contains(protectedRiders, target.getEntityType());

        if (dismounted) vehicle.removePassenger(target);

        if (!damaged && !knockback && !dismounted) return false;

        if (bonus > 0.0F) {
            player.sendPacketToViewersAndSelf(new EntityAnimationPacket(target.getEntityId(), EntityAnimationPacket.Animation.MAGICAL_CRITICAL_EFFECT));
        }

        if (damaged) {
            if (target instanceof LivingEntity living) this.enchantmentFeature.onUserDamaged(living, player);

            this.enchantmentFeature.onTargetDamaged(player, target, stack);

            if (target instanceof LivingEntity living && this.enchantmentFeature != EnchantmentFeature.NO_OP) {
                AttackEffects.ignite(this.enchantmentFeature, living,
                        stack.get(DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY).level(Enchantment.FIRE_ASPECT));
            }
        }

        var weapon = stack.get(DataComponents.WEAPON);

        if (target instanceof LivingEntity && weapon != null && player.getItemInHand(hand).material() == stack.material()) {
            var slot = hand == PlayerHand.MAIN ? EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND;
            this.itemDamageFeature.damageEquipment(player, slot, weapon.itemDamagePerAttack());
        }

        AttackEffects.showDamage(player, target, previousHealth, previousHeight);
        this.exhaustionFeature.addAttackExhaustion(player);
        return true;
    }

    private List<Entity> findTargets(Player player, ItemStack stack) {
        var instance = player.getInstance();

        if (instance == null) return List.of();

        var range = AttackEffects.getRange(player, stack);
        var margin = range.hitboxMargin();
        var eye = player.getPosition().asVec().add(0.0, player.getEyeHeight(), 0.0);
        var look = player.getPosition().direction();
        var from = eye.add(look.mul(range.effectiveMinReach(player)));
        var movement = this.playerStateFeature.getKnownMovement(player).div(ServerProperties.SERVER_TICKS_PER_SECOND.get());
        var to = eye.add(look.mul(range.effectiveMaxReach(player) + Math.max(0.0, movement.dot(look))));
        var blocks = new ChunkBlockGetter(instance, null, Block.AIR);
        var border = instance.getWorldBorder();
        var obstruction = ProjectileUtil.clipIncludingBorder(blocks, border, eye.asPos(), to.asPos());

        if (obstruction != null) {
            to = obstruction.point().asVec();

            if (eye.distanceSquared(to) < eye.distanceSquared(from)) return List.of();
        }

        var padding = 1.0 + margin * 0.5;
        var lower = from.min(to).sub(padding);
        var upper = from.max(to).add(padding);
        var searchArea = new BoundingBox(lower, upper);
        var segment = to.sub(from);
        var targets = new ArrayList<Entity>();

        for (var target : EntityUtil.intersecting(instance, searchArea, player)) {
            if (!this.canHit(player, target)) continue;

            var offset = target instanceof WindCharge ? -0.15F : 0.0;
            var box = ProjectileUtil.bounds(target.getBoundingBox(), target.getPosition().add(0.0, offset, 0.0));

            if (ProjectileUtil.contains(box, from) || ProjectileUtil.clip(box, from, segment) != null) {
                targets.add(target);
                continue;
            }

            if (margin <= 0.0F) continue;

            var outside = ProjectileUtil.clip(ProjectileUtil.inflate(box, margin), from, segment);

            if (outside == null) continue;

            var contact = from.add(segment.mul(outside.fraction()));
            var middle = box.relativeStart().add(box.relativeEnd()).mul(0.5);
            var wall = ProjectileUtil.clipIncludingBorder(blocks, border, contact.asPos(), middle.asPos());
            var end = wall == null ? middle : wall.point().asVec();

            if (ProjectileUtil.clip(box, contact, end.sub(contact)) != null) {
                targets.add(target);
            }
        }

        return targets;
    }

    private boolean canHit(Player player, Entity target) {
        if (target == player || target.isRemoved() || target instanceof ExperienceOrb) return false;

        if (target instanceof LivingEntity living && (living.isDead() || living.isInvulnerable())) return false;

        if (target instanceof Player other) {
            var team = player.getTeam();

            if (other.getGameMode() == GameMode.SPECTATOR) return false;

            if (team != null && team == other.getTeam() && !team.isAllowFriendlyFire()) return false;
        }

        if (target.getEntityType() == EntityType.INTERACTION) return true;

        if (target.getEntityMeta() instanceof ArmorStandMeta stand && stand.isMarker()) return false;

        if (this.rootVehicle(player) == this.rootVehicle(target)) return false;

        if (target instanceof LivingEntity || target instanceof DamageableEntity || target instanceof WindCharge) return true;

        var type = target.getEntityType();
        var name = type.key().value();
        return type == EntityType.END_CRYSTAL || type == EntityType.ITEM_FRAME || type == EntityType.GLOW_ITEM_FRAME
            || type == EntityType.PAINTING || type == EntityType.ARMOR_STAND || name.endsWith("_boat")
            || name.endsWith("_raft") || name.contains("minecart");
    }

    private Entity rootVehicle(Entity entity) {
        var root = entity;

        while (root.getVehicle() != null) {
            root = root.getVehicle();
        }

        return root;
    }
}
