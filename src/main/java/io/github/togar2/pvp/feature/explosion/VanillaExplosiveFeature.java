package io.github.togar2.pvp.feature.explosion;

import io.github.togar2.pvp.entity.explosion.CrystalEntity;
import io.github.togar2.pvp.entity.projectile.AbstractArrow;
import io.github.togar2.pvp.entity.projectile.CustomEntityProjectile;
import io.github.togar2.pvp.events.AnchorChargeEvent;
import io.github.togar2.pvp.events.AnchorExplodeEvent;
import io.github.togar2.pvp.events.BedExplodeEvent;
import io.github.togar2.pvp.events.CrystalPlaceEvent;
import io.github.togar2.pvp.feature.FeatureType;
import io.github.togar2.pvp.feature.RegistrableFeature;
import io.github.togar2.pvp.feature.config.DefinedFeature;
import io.github.togar2.pvp.feature.config.FeatureConfiguration;
import io.github.togar2.pvp.feature.explosion.ExplosionFeature.IgnitionCause.ByPlayer;
import io.github.togar2.pvp.feature.item.ItemDamageFeature;
import io.github.togar2.pvp.utils.EntityUtil;
import io.github.togar2.pvp.utils.FluidUtil;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.Sound.Source;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.projectile.ProjectileCollideWithBlockEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.event.player.PlayerUseItemOnBlockEvent;
import net.minestom.server.event.trait.EntityInstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.BlockPredicates;
import net.minestom.server.item.component.SwingAnimation;
import net.minestom.server.network.packet.server.play.SwingAnimationPacket;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.world.attribute.EnvironmentAttribute;
import net.minestom.server.world.attribute.EnvironmentAttribute.Modifier;
import net.minestom.server.world.attribute.EnvironmentAttributeMap;

import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Vanilla implementation of {@link ExplosiveFeature}
 */
public final class VanillaExplosiveFeature implements ExplosiveFeature, RegistrableFeature {
    private static final Set<String> WOOD_TYPES = Set.of(
            "oak", "spruce", "birch", "jungle", "acacia", "cherry",
            "dark_oak", "pale_oak", "mangrove", "bamboo", "poplar"
    );
    private static final Set<String> LOG_WOOD_TYPES = Set.of(
            "oak", "spruce", "birch", "jungle", "acacia", "cherry",
            "dark_oak", "pale_oak", "mangrove", "poplar"
    );
    private static final Set<String> COLORS = Set.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime",
            "pink", "gray", "light_gray", "cyan", "purple", "blue",
            "brown", "green", "red", "black"
    );
    private static final Set<String> FLAMMABLE_BLOCKS = Set.of(
            "mangrove_roots", "bookshelf", "tnt", "short_grass", "fern",
            "dead_bush", "short_dry_grass", "tall_dry_grass", "sunflower",
            "lilac", "rose_bush", "peony", "tall_grass", "large_fern",
            "dandelion", "golden_dandelion", "poppy", "open_eyeblossom",
            "closed_eyeblossom", "blue_orchid", "allium", "azure_bluet",
            "red_tulip", "orange_tulip", "white_tulip", "pink_tulip",
            "oxeye_daisy", "cornflower", "lily_of_the_valley", "torchflower",
            "pitcher_plant", "wither_rose", "pink_petals", "wildflowers",
            "leaf_litter", "cactus_flower", "vine", "coal_block", "hay_block",
            "target", "pale_moss_block", "pale_moss_carpet", "pale_hanging_moss",
            "dried_kelp_block", "bamboo", "bamboo_block", "stripped_bamboo_block",
            "bamboo_mosaic", "bamboo_mosaic_slab", "bamboo_mosaic_stairs",
            "scaffolding", "lectern", "composter", "sweet_berry_bush",
            "beehive", "bee_nest", "azalea_leaves", "flowering_azalea_leaves",
            "cave_vines", "cave_vines_plant", "spore_blossom", "azalea",
            "flowering_azalea", "big_dripleaf", "big_dripleaf_stem",
            "small_dripleaf", "hanging_roots", "glow_lichen", "firefly_bush",
            "bush"
    );

    public static final DefinedFeature<VanillaExplosiveFeature> DEFINED = new DefinedFeature<>(
            FeatureType.EXPLOSIVE, VanillaExplosiveFeature::new,
            FeatureType.EXPLOSION, FeatureType.ITEM_DAMAGE
    );

    private final FeatureConfiguration configuration;

    private ExplosionFeature explosionFeature;
    private ItemDamageFeature itemDamageFeature;

    public VanillaExplosiveFeature(FeatureConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initDependencies() {
        this.explosionFeature = this.configuration.get(FeatureType.EXPLOSION);
        this.itemDamageFeature = this.configuration.get(FeatureType.ITEM_DAMAGE);
    }

    @Override
    public void init(EventNode<EntityInstanceEvent> node) {
        node.addListener(PlayerUseItemOnBlockEvent.class, this::handleIgnitionItem);
        node.addListener(ProjectileCollideWithBlockEvent.class, this::handleProjectileIgnition);
        node.addListener(PlayerUseItemOnBlockEvent.class, event ->
            this.placeCrystal(event.getPlayer(), event.getHand(), event.getPosition()));
        FastCrystals.register(node, this);

        node.addListener(PlayerBlockInteractEvent.class, event -> {
            var instance = event.getInstance();
            var block = instance.getBlock(event.getBlockPosition());
            var player = event.getPlayer();

            if (event.isCancelled() || player.getGameMode() == GameMode.SPECTATOR || !block.compare(Block.RESPAWN_ANCHOR)) return;

            var charges = Integer.parseInt(block.getProperty("charges"));

            if (charges < 4 && event.getHand() == PlayerHand.MAIN
                    && player.getItemInMainHand().material() != Material.GLOWSTONE
                    && player.getItemInOffHand().material() == Material.GLOWSTONE)
                return;

            var stack = player.getItemInHand(event.getHand());

            if (this.shouldSuppressUse(player)) return;

            if (stack.material() == Material.GLOWSTONE && charges < 4) {
                var anchorChargeEvent = new AnchorChargeEvent(player, event.getBlockPosition());
                EventDispatcher.call(anchorChargeEvent);

                event.setBlockingItemUse(true);

                if (!anchorChargeEvent.isCancelled()) {
                    instance.setBlock(event.getBlockPosition(),
                            block.withProperty("charges", String.valueOf(charges + 1)));
                    instance.playSoundExcept(null, Sound.sound(SoundEvent.BLOCK_RESPAWN_ANCHOR_CHARGE, Source.BLOCK,
                        1.0F, 1.0F), event.getBlockPosition().add(0.5, 0.5, 0.5));

                    if (player.getGameMode() != GameMode.CREATIVE) {
                        player.setItemInHand(event.getHand(), player.getItemInHand(event.getHand()).consume(1));
                    }
                }

                return;
            }

            if (charges == 0 || event.getHand() != PlayerHand.MAIN) return;

            var respawnAnchorWorks = this.resolve(instance, event.getBlockPosition(), EnvironmentAttribute.RESPAWN_ANCHOR_WORKS);

            this.installExplosionSupplier(instance);

            if (instance.getExplosionSupplier() != null && !respawnAnchorWorks) {
                var anchorExplodeEvent = new AnchorExplodeEvent(player, event.getBlockPosition());
                EventDispatcher.callCancellable(anchorExplodeEvent, () -> {
                    instance.setBlock(event.getBlockPosition(), Block.AIR);
                    this.explodeRespawnPoint(instance, event.getBlockPosition(), this.isAnchorInWater(instance, event.getBlockPosition()));
                    this.swingForSelf(player);
                });
            }

            event.setBlockingItemUse(true);
        });

        node.addListener(PlayerBlockInteractEvent.class, event -> {
            if (event.isCancelled() || event.getHand() != PlayerHand.MAIN) return;

            var instance = event.getInstance();
            var clickedPosition = event.getBlockPosition();
            var clickedBlock = instance.getBlock(clickedPosition);

            if (!this.isBed(clickedBlock)) return;

            var player = event.getPlayer();

            if (player.getGameMode() == GameMode.SPECTATOR || this.shouldSuppressUse(player)) return;

            var facing = clickedBlock.getProperty("facing");
            var head = "head".equals(clickedBlock.getProperty("part"));
            var other = this.offsetByFacing(clickedPosition, head ? this.opposite(facing) : facing);

            if (!instance.isChunkLoaded(other)) return;

            var otherBlock = instance.getBlock(other);

            if (!otherBlock.compare(clickedBlock) || !(head ? "foot" : "head").equals(otherBlock.getProperty("part"))) return;

            var headPosition = head ? clickedPosition : other;
            var footPosition = head ? other : clickedPosition;
            var straw = clickedBlock.compare(Block.STRAW_BED);
            var rule = this.resolve(instance, headPosition, straw ? EnvironmentAttribute.STRAW_BED_RULE : EnvironmentAttribute.BED_RULE);

            if (!rule.destroyOnUse()) return;
            if (rule.errorMessage() != null) player.sendActionBar(rule.errorMessage());

            if (straw) {
                instance.playSoundExcept(null, Sound.sound(SoundEvent.BLOCK_STRAW_BED_BREAK_LEAVE, Source.BLOCK, 1.0F, 1.0F),
                    headPosition.add(0.5, 0.5, 0.5));
                instance.setBlock(headPosition, Block.AIR);
                instance.setBlock(footPosition, Block.AIR);
                this.swingForSelf(player);
                event.setBlockingItemUse(true);
                return;
            }

            this.installExplosionSupplier(instance);

            if (instance.getExplosionSupplier() == null) return;

            var bedExplodeEvent = new BedExplodeEvent(player, headPosition);
            EventDispatcher.callCancellable(bedExplodeEvent, () -> {
                instance.setBlock(headPosition, Block.AIR);

                if (instance.getBlock(footPosition).compare(clickedBlock)) {
                    instance.setBlock(footPosition, Block.AIR);
                }

                this.explodeRespawnPoint(instance, headPosition, false);
                this.swingForSelf(player);
            });

            event.setBlockingItemUse(true);
        });
    }

    void placeCrystal(Player player, PlayerHand hand, Point position) {
        var stack = player.getItemInHand(hand);
        var instance = player.getInstance();

        if (stack.material() != Material.END_CRYSTAL || instance == null || player.isDead()
            || player.getGameMode() == GameMode.SPECTATOR || !instance.isChunkLoaded(position)) return;

        var block = instance.getBlock(position);

        if (!block.compare(Block.OBSIDIAN) && !block.compare(Block.BEDROCK)) return;
        if (player.getGameMode() == GameMode.ADVENTURE
            && !stack.get(DataComponents.CAN_PLACE_ON, BlockPredicates.NEVER).test(block, instance.registries())) return;

        var above = position.add(0, 1, 0);

        if (!instance.getBlock(above).air()) return;

        var spawn = above.add(0.5, 0.0, 0.5);
        var box = new BoundingBox(above.asVec(), above.asVec().add(1.0, 2.0, 1.0));

        if (!EntityUtil.intersecting(instance, box, null).isEmpty()) return;

        this.installExplosionSupplier(instance);
        var event = new CrystalPlaceEvent(player, spawn);
        EventDispatcher.callCancellable(event, () -> {
            new CrystalEntity().setInstance(instance, event.getSpawnPosition());
            this.swingForViewers(player, hand, stack);

            if (player.getGameMode() != GameMode.CREATIVE) player.setItemInHand(hand, stack.consume(1));
        });
    }

    private void swingForSelf(Player player) {
        var animation = player.getItemInMainHand().get(DataComponents.INTERACT_ANIMATION, SwingAnimation.DEFAULT);
        player.sendPacket(new SwingAnimationPacket(player.getEntityId(), PlayerHand.MAIN, animation));
    }

    private void swingForViewers(Player player, PlayerHand hand, ItemStack stack) {
        var animation = stack.get(DataComponents.INTERACT_ANIMATION, SwingAnimation.DEFAULT);
        EventDispatcher.callCancellable(new PlayerHandAnimationEvent(player, hand), () ->
            player.sendPacketToViewers(new SwingAnimationPacket(player.getEntityId(), hand, animation)));
    }

    private void explodeRespawnPoint(Instance instance, Point position, boolean water) {
        var center = position.add(0.5, 0.5, 0.5);
        var data = CompoundBinaryTag.builder().putBoolean("fire", true).putBoolean("anchor", true)
            .putBoolean("anchorWater", water).build();

        if (instance.getExplosionSupplier() instanceof VanillaExplosionSupplier supplier) {
            supplier.createExplosion(center, 5.0F, data, null, null).apply(instance);
        } else {
            instance.explode((float) center.x(), (float) center.y(), (float) center.z(), 5.0F, data);
        }
    }

    private boolean isBed(Block block) {
        return block.key().value().endsWith("_bed");
    }

    private void handleProjectileIgnition(ProjectileCollideWithBlockEvent event) {
        if (event.isCancelled() || !event.getBlock().compare(Block.TNT) || !event.getEntity().isOnFire()) return;
        if (!(event.getEntity() instanceof CustomEntityProjectile projectile)) return;

        var owner = projectile.getShooter() instanceof LivingEntity living ? living : null;
        var instance = event.getInstance();

        if (owner instanceof Player player) {
            if (player.getGameMode() == GameMode.SPECTATOR) return;
            if (player.getGameMode() == GameMode.ADVENTURE && (!(projectile instanceof AbstractArrow arrow)
                    || !arrow.getPickupItemStackOrigin().get(DataComponents.CAN_BREAK, BlockPredicates.NEVER)
                            .test(event.getBlock(), instance.registries()))) return;
        }

        var velocity = projectile.getVelocity();
        var hit = event.getCollisionPosition();
        var position = velocity.isZero() ? hit.asBlockVec() : hit.add(velocity.normalize().mul(1.0E-6)).asBlockVec();

        if (!instance.isChunkLoaded(position) || !instance.getBlock(position).compare(Block.TNT)) return;

        this.prime(instance, position, new ExplosionFeature.IgnitionCause.Projectile(owner));
    }

    private boolean prime(Instance instance, Point position, ExplosionFeature.IgnitionCause cause) {
        this.installExplosionSupplier(instance);

        if (this.explosionFeature instanceof VanillaExplosionFeature vanilla) {
            if (!vanilla.tryPrimeExplosive(instance, position, cause, 80)) return false;
        } else {
            this.explosionFeature.primeExplosive(instance, position, cause, 80);
        }

        instance.setBlock(position, Block.AIR);
        return true;
    }

    private void handleIgnitionItem(PlayerUseItemOnBlockEvent event) {
        var stack = event.getItemStack();
        if (!this.isIgnitionItem(stack.material())) return;

        var instance = event.getInstance();
        var position = event.getPosition();
        var player = event.getPlayer();
        var block = instance.getBlock(position);

        if (player.getGameMode() == GameMode.SPECTATOR) return;

        if (block.compare(Block.TNT) && !this.shouldSuppressUse(player)) {
            if (player.getGameMode() == GameMode.ADVENTURE
                && !stack.get(DataComponents.CAN_BREAK, BlockPredicates.NEVER).test(block, instance.registries())) return;

            if (!this.prime(instance, position, new ByPlayer(player))) return;

            this.playIgnitionSound(player, stack.material(), position);
            this.useIgnitionItem(player, event.getHand(), stack);
            return;
        }

        if (player.getGameMode() == GameMode.ADVENTURE
                && !stack.get(DataComponents.CAN_PLACE_ON, BlockPredicates.NEVER).test(block, instance.registries())) return;

        if (this.lightBlock(instance, position, block, stack.material(), player)) {
            this.useIgnitionItem(player, event.getHand(), stack);
            return;
        }

        var firePosition = position.relative(event.getBlockFace());
        if (!this.canPlaceFireAt(instance, firePosition)) return;

        this.playIgnitionSound(player, stack.material(), firePosition);
        instance.setBlock(firePosition, this.createFireBlock(instance, firePosition));
        this.useIgnitionItem(player, event.getHand(), stack);
    }

    private boolean isIgnitionItem(Material material) {
        return material == Material.FLINT_AND_STEEL || material == Material.FIRE_CHARGE;
    }

    private boolean lightBlock(Instance instance, Point position, Block block, Material material, Player player) {
        if (!this.canLight(block)) return false;

        this.playIgnitionSound(player, material, position);
        instance.setBlock(position, block.withProperty("lit", "true"));
        return true;
    }

    private boolean canLight(Block block) {
        var lit = block.getProperty("lit");
        if (!"false".equals(lit)) return false;

        var blockKey = block.key().value();
        if (blockKey.endsWith("campfire")) {
            return "false".equals(block.getProperty("waterlogged"));
        }

        if (this.isCandle(blockKey)) {
            return "false".equals(block.getProperty("waterlogged"));
        }

        return this.isCandleCake(blockKey);
    }

    private boolean isCandle(String blockKey) {
        return "candle".equals(blockKey) || blockKey.endsWith("_candle") && !blockKey.endsWith("_candle_cake");
    }

    private boolean isCandleCake(String blockKey) {
        return "candle_cake".equals(blockKey) || blockKey.endsWith("_candle_cake");
    }

    private boolean canPlaceFireAt(Instance instance, Point position) {
        if (!instance.getBlock(position).air()) return false;

        var belowBlock = instance.getBlock(position.add(0, -1, 0));
        if (this.isSoulFireBase(belowBlock)) return true;

        return belowBlock.collisionShape().isFaceFull(BlockFace.TOP) || this.hasFlammableNeighbor(instance, position);
    }

    private Block createFireBlock(Instance instance, Point position) {
        var belowBlock = instance.getBlock(position.add(0, -1, 0));
        if (this.isSoulFireBase(belowBlock)) return Block.SOUL_FIRE;

        var fire = Block.FIRE.withProperty("age", "0");
        if (belowBlock.collisionShape().isFaceFull(BlockFace.TOP) || this.isFlammable(belowBlock)) return fire;

        return fire
                .withProperty("north", String.valueOf(this.isFlammable(instance.getBlock(position.add(0, 0, -1)))))
                .withProperty("east", String.valueOf(this.isFlammable(instance.getBlock(position.add(1, 0, 0)))))
                .withProperty("south", String.valueOf(this.isFlammable(instance.getBlock(position.add(0, 0, 1)))))
                .withProperty("west", String.valueOf(this.isFlammable(instance.getBlock(position.add(-1, 0, 0)))))
                .withProperty("up", String.valueOf(this.isFlammable(instance.getBlock(position.add(0, 1, 0)))));
    }

    private boolean hasFlammableNeighbor(Instance instance, Point position) {
        return this.isFlammable(instance.getBlock(position.add(0, -1, 0)))
                || this.isFlammable(instance.getBlock(position.add(0, 1, 0)))
                || this.isFlammable(instance.getBlock(position.add(0, 0, -1)))
                || this.isFlammable(instance.getBlock(position.add(0, 0, 1)))
                || this.isFlammable(instance.getBlock(position.add(-1, 0, 0)))
                || this.isFlammable(instance.getBlock(position.add(1, 0, 0)));
    }

    private boolean isSoulFireBase(Block block) {
        return block.compare(Block.SOUL_SAND) || block.compare(Block.SOUL_SOIL);
    }

    private boolean isFlammable(Block block) {
        if ("true".equals(block.getProperty("waterlogged"))) return false;

        var blockKey = block.key().value();
        if (FLAMMABLE_BLOCKS.contains(blockKey)) return true;

        for (var woodType : WOOD_TYPES) {

            if (blockKey.equals(woodType + "_planks")
                    || blockKey.equals(woodType + "_slab")
                    || blockKey.equals(woodType + "_fence_gate")
                    || blockKey.equals(woodType + "_fence")
                    || blockKey.equals(woodType + "_stairs")
                    || blockKey.equals(woodType + "_shelf")) {
                return true;
            }
        }

        for (var woodType : LOG_WOOD_TYPES) {

            if (blockKey.equals(woodType + "_log")
                    || blockKey.equals("stripped_" + woodType + "_log")
                    || blockKey.equals(woodType + "_wood")
                    || blockKey.equals("stripped_" + woodType + "_wood")
                    || blockKey.equals(woodType + "_leaves")) {
                return true;
            }
        }

        for (var color : COLORS) {

            if (blockKey.equals(color + "_wool") || blockKey.equals(color + "_carpet")) {
                return true;
            }
        }

        return false;
    }

    private void useIgnitionItem(Player player, PlayerHand hand, ItemStack stack) {
        this.swingForViewers(player, hand, stack);

        if (player.getGameMode() == GameMode.CREATIVE) return;

        if (stack.material() == Material.FLINT_AND_STEEL) {
            this.itemDamageFeature.damageEquipment(player, hand == PlayerHand.MAIN
                    ? EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND, 1);
        } else {
            player.setItemInHand(hand, stack.consume(1));
        }
    }

    private void playIgnitionSound(Player player, Material material, Point position) {
        var random = ThreadLocalRandom.current();
        var soundEvent = material == Material.FLINT_AND_STEEL
                ? SoundEvent.ITEM_FLINTANDSTEEL_USE : SoundEvent.ITEM_FIRECHARGE_USE;
        var pitch = material == Material.FLINT_AND_STEEL
                ? random.nextFloat() * 0.4F + 0.8F : (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F;

        var source = material == Material.FLINT_AND_STEEL ? Source.PLAYER : Source.BLOCK;
        player.getInstance().playSoundExcept(null, Sound.sound(soundEvent, source, 1.0F, pitch), position.add(0.5, 0.5, 0.5));
    }

    private boolean shouldSuppressUse(Player player) {
        return (player.isSneaking() || player.inputs().shift())
                && (!player.getItemInMainHand().isAir() || !player.getItemInOffHand().isAir());
    }

    private <T> T resolve(Instance instance, Point position, EnvironmentAttribute<T> attribute) {
        var dimension = instance.getCachedDimensionType().attributes();
        var base = this.applyAttribute(dimension, attribute, attribute.defaultValue());
        var biome = MinecraftServer.getBiomeRegistry().get(instance.getChunkAt(position).getBiome(position));
        return this.applyAttribute(biome.attributes(), attribute, base);
    }

    @SuppressWarnings("unchecked")
    private <T> T applyAttribute(EnvironmentAttributeMap map, EnvironmentAttribute<T> attribute, T base) {
        var entry = map.entries().get(attribute);

        if (entry == null) return base;

        return ((Modifier<T, Object>) entry.modifier()).modify(base, entry.argument());
    }

    private Point offsetByFacing(Point position, String facing) {
        if (facing == null) return position;

        return switch (facing) {
            case "north" -> position.add(0, 0, -1);
            case "south" -> position.add(0, 0, 1);
            case "east" -> position.add(1, 0, 0);
            case "west" -> position.add(-1, 0, 0);
            default -> position;
        };
    }

    private String opposite(String facing) {
        if (facing == null) return null;

        return switch (facing) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            default -> facing;
        };
    }

    private void installExplosionSupplier(Instance instance) {
        if (instance.getExplosionSupplier() != null) return;

        var explosionSupplier = this.explosionFeature.getExplosionSupplier();
        if (explosionSupplier == null) return;

        instance.setExplosionSupplier(explosionSupplier);
    }

    private boolean isAnchorInWater(Instance instance, Point position) {
        if (FluidUtil.isWater(instance.getBlock(position.add(0, 1, 0)))) return true;

        return this.isWaterThatWouldFlow(instance, position.add(1, 0, 0))
                || this.isWaterThatWouldFlow(instance, position.add(-1, 0, 0))
                || this.isWaterThatWouldFlow(instance, position.add(0, 0, 1))
                || this.isWaterThatWouldFlow(instance, position.add(0, 0, -1));
    }

    private boolean isWaterThatWouldFlow(Instance instance, Point position) {
        if (!instance.isChunkLoaded(position)) return false;

        var block = instance.getBlock(position);
        if (!FluidUtil.isWater(block)) return false;

        var level = block.getProperty("level");
        if (level == null || "0".equals(level)) return true;

        var depth = Integer.parseInt(level);
        var amount = depth >= 8 ? 8 : 8 - depth;
        if (amount < 2) return false;

        return !FluidUtil.isWater(instance.getBlock(position.sub(0, 1, 0)));
    }
}
