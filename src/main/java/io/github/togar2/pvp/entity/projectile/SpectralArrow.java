package io.github.togar2.pvp.entity.projectile;

import io.github.togar2.pvp.feature.enchantment.EnchantmentFeature;
import io.github.togar2.pvp.utils.PotionFlags;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;
import org.jspecify.annotations.Nullable;

public class SpectralArrow extends AbstractArrow {
    private final ItemStack pickupItem;
    private int duration = 200;

    public SpectralArrow(@Nullable Entity shooter, EnchantmentFeature enchantmentFeature) {
        this(shooter, enchantmentFeature, ItemStack.of(Material.SPECTRAL_ARROW));
    }

    public SpectralArrow(@Nullable Entity shooter, EnchantmentFeature enchantmentFeature, ItemStack stack) {
        super(shooter, EntityType.SPECTRAL_ARROW, enchantmentFeature);
        this.pickupItem = stack.withAmount(1);
    }

	public int getDuration() {
		return this.duration;
	}

	public void setDuration(int duration) {
		this.duration = duration;
	}

	@Override
	protected ItemStack getPickupItem() {
        return this.pickupItem;
	}

	@Override
	protected void onHurt(LivingEntity entity) {
		entity.addEffect(new Potion(PotionEffect.GLOWING, (byte) 0, this.duration, PotionFlags.defaultFlags()));
	}
}
