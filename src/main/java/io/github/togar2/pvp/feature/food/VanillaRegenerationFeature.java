package io.github.togar2.pvp.feature.food;

import io.github.togar2.pvp.events.PlayerRegenerateEvent;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import io.github.togar2.pvp.feature.provider.DifficultyProvider;
import io.github.togar2.pvp.utils.CombatVersion;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.Difficulty;

/**
 * Vanilla implementation of {@link RegenerationFeature}
 */
public class VanillaRegenerationFeature implements RegenerationFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaRegenerationFeature> DEFINED = new DefinedFeature<>(
            FeatureType.REGENERATION, VanillaRegenerationFeature::new,
            VanillaRegenerationFeature::initPlayer,
            FeatureType.EXHAUSTION, FeatureType.DIFFICULTY, FeatureType.VERSION
    );

    public static final Tag<Integer> STARVATION_TICKS = Tag.Integer("starvationTicks");

    private final FeatureConfiguration configuration;

    private ExhaustionFeature exhaustionFeature;
    private DifficultyProvider difficultyFeature;
    private CombatVersion version;

    public VanillaRegenerationFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.exhaustionFeature = this.configuration.get(FeatureType.EXHAUSTION);
        this.difficultyFeature = this.configuration.get(FeatureType.DIFFICULTY);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    public static void initPlayer(Player player, PlayerInitReason reason) {
        if (reason == PlayerInitReason.INSTANCE_CHANGE) return;

        player.setTag(STARVATION_TICKS, 0);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerTickEvent.class, event -> this.onTick(event.getPlayer()));
    }

    boolean ticksExhaustion(ExhaustionFeature exhaustion) {
        return this.exhaustionFeature == exhaustion;
    }

    protected void onTick(Player player) {
        var difficulty = this.difficultyFeature.getValue(player);
        var naturalRegeneration = CombatRule.NATURAL_REGENERATION.on(player);

        if (player.isDead()) return;

        if (naturalRegeneration && difficulty == Difficulty.PEACEFUL) {
            var tick = player.getAliveTicks() + 1L;

            if (tick % 20L == 0L) {
                if (player.getHealth() < player.getAttributeValue(Attribute.MAX_HEALTH)) {
                    this.regenerate(player, 1.0F, 0.0F);
                }

                if (player.getFoodSaturation() < 20.0F) {
                    player.setFoodSaturation(Math.min(20.0F, player.getFoodSaturation() + 1.0F));
                }
            }

            if (tick % 10L == 0L && player.getFood() < 20) player.setFood(player.getFood() + 1);
        }

        if (this.exhaustionFeature instanceof VanillaExhaustionFeature exhaustion) {
            exhaustion.onTick(player);
        }

        var food = player.getFood();
        var health = player.getHealth();
        var starvationTicks = player.getTag(STARVATION_TICKS);

        var canHeal = naturalRegeneration && health > 0.0F && health < player.getAttributeValue(Attribute.MAX_HEALTH);

        if (canHeal && this.version.modern() && player.getFoodSaturation() > 0.0F && food >= 20) {
            starvationTicks++;

            if (starvationTicks >= 10) {
                var amount = Math.min(player.getFoodSaturation(), 6.0F);
                this.regenerate(player, amount / 6.0F, amount);
                starvationTicks = 0;
            }
        } else if (canHeal && food >= 18) {
            starvationTicks++;

            if (starvationTicks >= 80) {
                this.regenerate(player, 1, this.version.legacy() ? 3 : 6);
                starvationTicks = 0;
            }
        } else if (food <= 0) {
            starvationTicks++;

            if (starvationTicks >= 80) {
                if (!player.getGameMode().invulnerable() && (health > 10 || difficulty == Difficulty.HARD
                        || ((health > 1) && (difficulty == Difficulty.NORMAL)))) {
                    player.damage(DamageType.STARVE, 1);
                }

                starvationTicks = 0;
            }
        } else {
            starvationTicks = 0;
        }

        player.setTag(STARVATION_TICKS, starvationTicks);
    }

    @Override
    public void regenerate(Player player, float health, float exhaustion) {
        var event = new PlayerRegenerateEvent(player, health, exhaustion);
        EventDispatcher.callCancellable(event, () -> {
            player.setHealth(player.getHealth() + event.getAmount());

            if (event.getExhaustion() != 0.0F) this.exhaustionFeature.addExhaustion(player, event.getExhaustion());
        });
    }
}
