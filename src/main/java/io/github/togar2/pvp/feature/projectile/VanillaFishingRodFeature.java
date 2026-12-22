package io.github.togar2.pvp.feature.projectile;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import io.github.togar2.pvp.entity.projectile.FishingBobber;
import io.github.togar2.pvp.events.FishingBobberRetrieveEvent;
import io.github.togar2.pvp.feature.CombatRule;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.utils.CombatVersion;
import io.github.togar2.pvp.utils.ViewUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityShootEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.item.Material;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;

/**
 * Vanilla implementation of {@link FishingRodFeature}
 */
public class VanillaFishingRodFeature implements FishingRodFeature, RegistrableFeature {
	public static final DefinedFeature<VanillaFishingRodFeature> DEFINED = new DefinedFeature<>(
			FeatureType.FISHING_ROD, VanillaFishingRodFeature::new,
			FeatureType.ITEM_DAMAGE, FeatureType.VERSION
	);

	public static final Tag<FishingBobber> FISHING_BOBBER = Tag.Transient("fishingBobber");

	private final FeatureConfiguration configuration;

	private ItemDamageFeature itemDamageFeature;
	private CombatVersion version;

	public VanillaFishingRodFeature(FeatureConfiguration configuration) {
		this.configuration = configuration;
	}

	@Override
	public void initDependencies() {
		this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
		this.version = this.configuration.get(FeatureType.VERSION);
	}

	@Override
	public void init(EventNode<EntityInstanceEvent> node) {
		node.addListener(PlayerUseItemEvent.class, event -> {
			if (event.getItemStack().material() != Material.FISHING_ROD) return;

			ThreadLocalRandom random = ThreadLocalRandom.current();
			Player player = event.getPlayer();

			if (player.hasTag(FISHING_BOBBER)) {
				FishingBobber bobber = player.getTag(FISHING_BOBBER);

				FishingBobberRetrieveEvent retrieveEvent = new FishingBobberRetrieveEvent(player, bobber);
				EventDispatcher.callCancellable(retrieveEvent, () -> {
					int durability = bobber.retrieve();
					if (player.getGameMode() != GameMode.CREATIVE)
                        this.itemDamageFeature.damageEquipment(player, event.getHand() == PlayerHand.MAIN ?
								EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND, durability);

					ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
							SoundEvent.ENTITY_FISHING_BOBBER_RETRIEVE, Sound.Source.NEUTRAL,
							1.0f, 0.4f / (random.nextFloat() * 0.4f + 0.8f)
					), player);
				});
			} else {
				ViewUtil.viewersAndSelf(player).playSound(Sound.sound(
						SoundEvent.ENTITY_FISHING_BOBBER_THROW, Sound.Source.NEUTRAL,
						0.5f, 0.4f / (random.nextFloat() * 0.4f + 0.8f)
				), player);

				FishingBobber bobber = new FishingBobber(player, this.version.legacy());
				player.setTag(FISHING_BOBBER, bobber);

				EntityShootEvent shootEvent = new EntityShootEvent(player, bobber,
						player.getPosition(), 0, 1.0);
				EventDispatcher.call(shootEvent);
				if (shootEvent.isCancelled()) {
					bobber.remove();
					return;
				}
                var spread = CombatRule.PROJECTILE_ACCURACY.on(player) ? 0.0 : shootEvent.getSpread();

				Pos playerPos = player.getPosition();
				float playerPitch = playerPos.pitch();
				float playerYaw = playerPos.yaw();

				float zDir = (float) Math.cos(Math.toRadians(-playerYaw) - Math.PI);
				float xDir = (float) Math.sin(Math.toRadians(-playerYaw) - Math.PI);
				double x = playerPos.x() - (double) xDir * 0.3D;
				double y = playerPos.y() + player.getEyeHeight();
				double z = playerPos.z() - (double) zDir * 0.3D;

				Vec velocity;

				if (this.version.modern()) {
					velocity = new Vec(
							-xDir,
							Math.clamp(-(
									(float) Math.sin(Math.toRadians(-playerPitch)) /
											(float) -Math.cos(Math.toRadians(-playerPitch))
							), -5.0F, 5.0F),
							-zDir
					);
					double length = velocity.length();
					double velocityMultiplier = 0.6D / length;
					velocity = velocity.mul(
                            velocityMultiplier + this.triangle(random, 0.5, 0.0103365 * spread),
                            velocityMultiplier + this.triangle(random, 0.5, 0.0103365 * spread),
                            velocityMultiplier + this.triangle(random, 0.5, 0.0103365 * spread)
					);
				} else {
                    spread *= 0.0075;
                    var maxVelocity = 0.4F;
					velocity = new Vec(
							-Math.sin(playerYaw / 180.0F * (float) Math.PI)
									* Math.cos(playerPitch / 180.0F * (float) Math.PI) * maxVelocity,
							-Math.sin(playerPitch / 180.0F * (float) Math.PI) * maxVelocity,
							Math.cos(playerYaw / 180.0F * (float) Math.PI)
									* Math.cos(playerPitch / 180.0F * (float) Math.PI) * maxVelocity
					);
					double length = velocity.length();
					velocity = velocity
							.div(length)
							.add(
									random.nextGaussian() * spread,
									random.nextGaussian() * spread,
									random.nextGaussian() * spread
							)
							.mul(1.5);
				}

                var velocityScale = MinecraftServer.TICK_PER_SECOND;

				if (this.version.legacy()) {
					velocityScale *= 0.75;
				}

                bobber.setVelocity(velocity.mul(velocityScale));
                var yaw = (float) Math.toDegrees(Math.atan2(velocity.x(), velocity.z()));
                var pitch = (float) Math.toDegrees(Math.atan2(velocity.y(), Math.hypot(velocity.x(), velocity.z())));
                bobber.setView(yaw, pitch);
                bobber.setInstance(Objects.requireNonNull(player.getInstance()), new Pos(x, y, z, yaw, pitch));
			}
		});
	}

	private double triangle(ThreadLocalRandom random, double mean, double spread) {
		return mean + spread * (random.nextDouble() - random.nextDouble());
	}
}
