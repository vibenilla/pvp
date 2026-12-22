package io.github.togar2.pvp.feature.food;

import io.github.togar2.pvp.events.PlayerExhaustEvent;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.config.PlayerInitReason;
import io.github.togar2.pvp.feature.provider.DifficultyProvider;
import io.github.togar2.pvp.player.AcceptedMovement;
import io.github.togar2.pvp.player.CombatPlayerImpl;
import io.github.togar2.pvp.utils.BlockUtil;
import io.github.togar2.pvp.utils.ChunkBlockGetter;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.FluidUtil;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.Difficulty;

/**
 * Vanilla implementation of {@link ExhaustionFeature}
 */
public class VanillaExhaustionFeature implements ExhaustionFeature, RegistrableFeature {
    public static final DefinedFeature<VanillaExhaustionFeature> DEFINED = new DefinedFeature<>(
            FeatureType.EXHAUSTION, VanillaExhaustionFeature::new,
            VanillaExhaustionFeature::initPlayer,
            FeatureType.DIFFICULTY, FeatureType.VERSION
    );

    public static final Tag<Float> EXHAUSTION = Tag.Float("exhaustion");

    private final FeatureConfiguration configuration;

    private DifficultyProvider difficultyFeature;
    private CombatVersion version;

    public VanillaExhaustionFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.difficultyFeature = this.configuration.get(FeatureType.DIFFICULTY);
        this.version = this.configuration.get(FeatureType.VERSION);
    }

    public static void initPlayer(Player player, PlayerInitReason reason) {
        if (reason == PlayerInitReason.INSTANCE_CHANGE) return;

        player.setTag(EXHAUSTION, 0.0F);
        if (reason == PlayerInitReason.RESPAWN) {
            player.setFood(20);
            player.setFoodSaturation(5.0F);
        }
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        var regeneration = this.configuration.get(FeatureType.REGENERATION);

        if (!(regeneration instanceof VanillaRegenerationFeature vanilla) || !vanilla.ticksExhaustion(this)) {
            node.addListener(PlayerTickEvent.class, event -> this.onTick(event.getPlayer()));
        }

        node.addListener(PlayerBlockBreakEvent.class, event ->
                this.addExhaustion(event.getPlayer(), this.version.legacy() ? 0.025F : 0.005F));

        AcceptedMovement.listen(node, movement -> {
            if (movement.player() instanceof CombatPlayerImpl && movement.subject() == movement.player()) {
                this.onMovement(movement.player(), movement.from(), movement.to(), movement.wasGrounded(), movement.grounded());
            }
        });
        node.addListener(PlayerMoveEvent.class, event -> {
            if (!(event.getPlayer() instanceof CombatPlayerImpl)) this.onMove(event);
        });
    }

    protected void onTick(Player player) {
        var exhaustion = player.getTag(EXHAUSTION);

        if (exhaustion == null || exhaustion <= 4.0F) return;

        player.setTag(EXHAUSTION, exhaustion - 4.0F);

        if (player.getFoodSaturation() > 0.0F) {
            player.setFoodSaturation(Math.max(player.getFoodSaturation() - 1.0F, 0.0F));
        } else if (this.difficultyFeature.getValue(player) != Difficulty.PEACEFUL && CombatRule.HUNGER.on(player)
                && player.getFood() > 0) {
            player.setFood(player.getFood() - 1);
        }
    }

    protected void onMove(PlayerMoveEvent event) {
        var player = event.getPlayer();
        this.onMovement(player, player.getPosition(), event.getNewPosition(), player.isOnGround(), event.isOnGround());
    }

    private void onMovement(Player player, Pos origin, Pos destination, boolean wasGrounded, boolean grounded) {
        var instance = player.getInstance();

        if (instance == null || player.getVehicle() != null || destination.samePoint(origin)) return;

        var movement = destination.asVec().sub(origin);

        if (movement.y() > 0.0 && wasGrounded && !grounded) {
            if (player.isSprinting()) {
                this.addExhaustion(player, this.version.legacy() ? 0.8F : 0.2F);
            } else {
                this.addExhaustion(player, this.version.legacy() ? 0.2F : 0.05F);
            }
        }

        var blocks = new ChunkBlockGetter(instance, instance.getChunkAt(destination), Block.AIR);
        var swimming = player.getEntityMeta().isSwimming() || FluidUtil.isEyeInWater(blocks, destination, player.getEyeHeight());
        var inWater = swimming || FluidUtil.getFluidHeights(blocks, destination, player.getBoundingBox()).water() > 0.0;

        if (!inWater && (!grounded || !player.isSprinting() || BlockUtil.isClimbable(blocks, destination))) {
            return;
        }

        var distance = swimming ? movement.length() : movement.withY(0.0).length();
        var centimeters = Math.round((float) distance * 100.0F);

        if (centimeters > 0) this.addExhaustion(player, (inWater ? 0.01F : 0.1F) * centimeters * 0.01F);
    }

    @Override
    public void addExhaustion(Player player, float exhaustion) {
        if (player.getGameMode().invulnerable()) return;
        var playerExhaustEvent = new PlayerExhaustEvent(player, exhaustion);
        EventDispatcher.callCancellable(playerExhaustEvent, () -> player.setTag(EXHAUSTION,
                Math.min(player.getTag(EXHAUSTION) + playerExhaustEvent.getAmount(), 40)));
    }

    @Override
    public void addAttackExhaustion(Player player) {
        this.addExhaustion(player, this.version.legacy() ? 0.3F: 0.1F);
    }

    @Override
    public void addDamageExhaustion(Player player, DamageType type) {
        this.addExhaustion(player, type.exhaustion() * (this.version.legacy() ? 3 : 1));
    }

    @Override
    public void applyHungerEffect(Player player, int amplifier) {
        this.addExhaustion(player, (this.version.legacy() ? 0.025F : 0.005F) * (float) (amplifier + 1));
    }
}
