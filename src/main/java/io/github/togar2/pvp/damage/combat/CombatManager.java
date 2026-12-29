package io.github.togar2.pvp.damage.combat;

import io.github.togar2.pvp.feature.fall.FallFeature;
import io.github.togar2.pvp.feature.state.PlayerStateFeature;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import io.github.togar2.pvp.utils.RegistryTags;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.metadata.animal.tameable.WolfMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.component.ItemRarity;
import net.minestom.server.network.packet.server.play.EndCombatEventPacket;
import net.minestom.server.network.packet.server.play.EnterCombatEventPacket;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class CombatManager {
    private static final int HURT_MEMORY_TICKS = 100;

    private final List<CombatEntry> entries = new ArrayList<>();
    private final Player player;
    private @Nullable UUID lastHurtByPlayer;
    private int lastHurtByPlayerMemoryTicks;
    private int lastHurtByMob = -1;
    private long lastHurtByMobTick;
    private long lastDamageTick;
    private long combatStartTick;
    private long combatEndTick;
    private boolean inCombat;
    private boolean takingDamage;

    public CombatManager(Player player) {
        this.player = player;
    }

    public @Nullable String getFallLocation(PlayerStateFeature playerStateFeature) {
        var lastClimbedBlock = playerStateFeature.getLastClimbedBlock(this.player);

        if (lastClimbedBlock == null) {
            if (this.player.getInstance() != null && FluidUtil.isTouchingWater(this.player)) return "water";

            return null;
        }

        if (lastClimbedBlock.compare(Block.LADDER) || this.isTrapdoor(lastClimbedBlock)) {
            return "ladder";
        }

        if (lastClimbedBlock.compare(Block.VINE)) {
            return "vines";
        }

        if (lastClimbedBlock.compare(Block.WEEPING_VINES) || lastClimbedBlock.compare(Block.WEEPING_VINES_PLANT)) {
            return "weeping_vines";
        }

        if (lastClimbedBlock.compare(Block.TWISTING_VINES) || lastClimbedBlock.compare(Block.TWISTING_VINES_PLANT)) {
            return "twisting_vines";
        }

        if (lastClimbedBlock.compare(Block.SCAFFOLDING)) {
            return "scaffolding";
        }

        return "other_climbable";
    }

    private boolean isTrapdoor(Block block) {
        return RegistryTags.contains(RegistryTags.TRAPDOORS, block);
    }

    public void recordDamage(int attackerId, Damage damage,
                             FallFeature fallFeature, PlayerStateFeature playerStateFeature) {
        this.recordDamage(attackerId, new CombatEntry(damage, this.getFallLocation(playerStateFeature), fallFeature.getFallDistance(this.player)));
    }

    public void recordDamage(int attackerId, CombatEntry entry) {
        this.recheckStatus();
        this.entries.add(entry);
        this.recordAttacker(attackerId, entry.damage());

        var now = this.player.getAliveTicks();
        this.lastDamageTick = now;
        this.takingDamage = true;

        if (entry.isCombat() && !this.inCombat && !this.player.isDead()) {
            this.inCombat = true;
            this.combatStartTick = now;
            this.combatEndTick = now;

            this.onEnterCombat();
        }
    }

    public void recordAttacker(int attackerId, Damage damage) {
        if (!(damage.getAttacker() instanceof LivingEntity attacker)) return;

        var noAnger = MinecraftServer.getDamageTypeRegistry().getTag(Key.key("minecraft:no_anger"));

        if (!RegistryTags.contains(noAnger, damage.getType())) {
            this.lastHurtByMob = attackerId;
            this.lastHurtByMobTick = this.player.getAliveTicks();
        }

        if (attacker instanceof Player) {
            this.lastHurtByPlayer = attacker.getUuid();
            this.lastHurtByPlayerMemoryTicks = HURT_MEMORY_TICKS;
        } else if (attacker.getEntityMeta() instanceof WolfMeta wolf && wolf.isTamed()) {
            this.lastHurtByPlayer = wolf.getOwner();
            this.lastHurtByPlayerMemoryTicks = this.lastHurtByPlayer == null ? 0 : HURT_MEMORY_TICKS;
        }
    }

    public Component getDeathMessage() {
        if (this.entries.isEmpty()) {
            return Component.translatable("death.attack.generic", this.getEntityName());
        }

        var lastEntry = this.entries.getLast();
        var damageType = MinecraftServer.getDamageTypeRegistry().get(lastEntry.damage().getType());

        if (damageType == null) return Component.empty();

        var messageKey = "death.attack." + damageType.messageId();

        if ("fall_variants".equals(damageType.deathMessageType())) {
            var heaviestFall = this.getHeaviestFall();

            if (heaviestFall != null) return this.getFallMessage(heaviestFall, lastEntry);
        } else if ("intentional_game_design".equals(damageType.deathMessageType())) {
            var link = Component.translatable("chat.square_brackets", Component.translatable(messageKey + ".link"))
                    .clickEvent(ClickEvent.openUrl("https://bugs.mojang.com/browse/MCPE-28723"))
                    .hoverEvent(HoverEvent.showText(Component.text("MCPE-28723")));
            return Component.translatable(messageKey + ".message", this.getEntityName(), link);
        }

        return this.getAttackDeathMessage(messageKey, lastEntry.damage());
    }

    private Component getFallMessage(CombatEntry heaviestFall, CombatEntry lastEntry) {
        if (heaviestFall.isFall()) {
            return Component.translatable("death.fell.accident." + heaviestFall.getMessageFallLocation(), this.getEntityName());
        }

        var attackerName = heaviestFall.getAttackerName();
        var killerName = lastEntry.getAttackerName();

        if (attackerName != null && !attackerName.equals(killerName)) {
            return this.getAttackerMessage("death.fell.assist", attackerName, heaviestFall.getAttacker());
        }

        if (killerName != null) {
            return this.getAttackerMessage("death.fell.finish", killerName, lastEntry.getAttacker());
        }

        return Component.translatable("death.fell.killer", this.getEntityName());
    }

    private Component getAttackDeathMessage(String messageKey, Damage damage) {
        var source = damage.getSource();
        var attacker = damage.getAttacker();

        if (attacker == null && source == null) {
            var killer = this.getKillCredit();
            return killer == null ? Component.translatable(messageKey, this.getEntityName())
                    : Component.translatable(messageKey + ".player", this.getEntityName(), EntityUtil.getName(killer));
        }

        var name = EntityUtil.getName(attacker != null ? attacker : source);
        return this.getAttackerMessage(messageKey, name, attacker);
    }

    private Component getAttackerMessage(String messageKey, Component name, @Nullable Entity attacker) {
        var weapon = attacker instanceof LivingEntity living ? living.getItemInMainHand() : ItemStack.AIR;
        var customName = weapon.get(DataComponents.CUSTOM_NAME);

        if (weapon.isAir() || customName == null) {
            return Component.translatable(messageKey, this.getEntityName(), name);
        }

        var rarity = weapon.get(DataComponents.RARITY, ItemRarity.COMMON);
        var enchanted = !weapon.get(DataComponents.ENCHANTMENTS, EnchantmentList.EMPTY).enchantments().isEmpty();
        var color = switch (rarity) {
            case COMMON -> enchanted ? NamedTextColor.AQUA : NamedTextColor.WHITE;
            case UNCOMMON -> enchanted ? NamedTextColor.AQUA : NamedTextColor.YELLOW;
            case RARE -> enchanted ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.AQUA;
            case EPIC -> NamedTextColor.LIGHT_PURPLE;
        };

        var itemName = Component.empty().append(customName).decorate(TextDecoration.ITALIC);
        var displayName = Component.translatable("chat.square_brackets", itemName).color(color).hoverEvent(weapon);
        return Component.translatable(messageKey + ".item", this.getEntityName(), name, displayName);
    }

    private @Nullable LivingEntity getKillCredit() {
        if (this.lastHurtByPlayer != null) {
            var instance = this.player.getInstance();
            var attacker = instance == null ? null : instance.getPlayerByUuid(this.lastHurtByPlayer);
            return attacker != null ? attacker : MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(this.lastHurtByPlayer);
        }

        return this.getLivingEntity(this.lastHurtByMob);
    }

    private @Nullable LivingEntity getLivingEntity(int entityId) {
        if (entityId == -1) return null;

        var instance = this.player.getInstance();
        if (instance == null) return null;

        return instance.getEntityById(entityId) instanceof LivingEntity living ? living : null;
    }

    public @Nullable CombatEntry getHeaviestFall() {
        var knockOffIndex = -1;
        var alternativeIndex = -1;
        var mostDamage = 0.0F;
        var highestFall = 0.0;

        for (var index = 0; index < this.entries.size(); index++) {
            var entry = this.entries.get(index);
            var fallDistance = entry.getFallDistance();

            if (entry.isFall() && fallDistance > highestFall) {
                knockOffIndex = Math.max(0, index - 1);
                highestFall = fallDistance;
            }

            if (entry.fallLocation() != null && (alternativeIndex < 0 || entry.damage().getAmount() > mostDamage)) {
                alternativeIndex = index;
                mostDamage = entry.damage().getAmount();
            }
        }

        if (highestFall > 5.0) return this.entries.get(knockOffIndex);

        return mostDamage > 5.0F ? this.entries.get(alternativeIndex) : null;
    }

    public long getCombatDuration() {
        return this.inCombat ? this.player.getAliveTicks() - this.combatStartTick : this.combatEndTick - this.combatStartTick;
    }

    public void tick() {
        if (this.player.isDead() || this.player.getAliveTicks() % 20 == 0)
            this.recheckStatus();

        if (this.lastHurtByPlayerMemoryTicks > 0) {
            this.lastHurtByPlayerMemoryTicks--;
        } else {
            this.lastHurtByPlayer = null;
        }

        if (this.lastHurtByMob != -1) {
            var lastMob = this.getLivingEntity(this.lastHurtByMob);
            if (lastMob == null || lastMob.isDead() || this.player.getAliveTicks() - this.lastHurtByMobTick > HURT_MEMORY_TICKS) {
                this.lastHurtByMob = -1;
            }
        }
    }

    public void recheckStatus() {
        var idleTicks = this.inCombat ? 300 : 100;

        if (this.takingDamage && (this.player.isDead() || this.player.getAliveTicks() - this.lastDamageTick > idleTicks)) {
            this.endCombat();
        }
    }

    public void reset() {
        this.endCombat();
        this.lastHurtByPlayer = null;
        this.lastHurtByPlayerMemoryTicks = 0;
        this.lastHurtByMob = -1;
        this.lastHurtByMobTick = 0L;
        this.lastDamageTick = 0L;
        this.combatStartTick = 0L;
        this.combatEndTick = 0L;
    }

    private void endCombat() {
        var wasInCombat = this.inCombat;
        this.takingDamage = false;
        this.inCombat = false;
        this.combatEndTick = this.player.getAliveTicks();

        if (wasInCombat) {
            this.onLeaveCombat();
        }

        this.entries.clear();
    }

    public Component getEntityName() {
        return EntityUtil.getName(this.player);
    }

    private void onEnterCombat() {
        this.player.getPlayerConnection().sendPacket(new EnterCombatEventPacket());
    }

    private void onLeaveCombat() {
        this.player.getPlayerConnection().sendPacket(new EndCombatEventPacket((int) this.getCombatDuration()));
    }

    public List<CombatEntry> getEntries() {
        return this.entries;
    }

    public Player getPlayer() {
        return this.player;
    }

    public long getLastDamageTick() {
        return this.lastDamageTick;
    }

    public long getCombatStartTick() {
        return this.combatStartTick;
    }

    public long getCombatEndTick() {
        return this.combatEndTick;
    }

    public boolean isInCombat() {
        return this.inCombat;
    }

    public boolean isTakingDamage() {
        return this.takingDamage;
    }
}
