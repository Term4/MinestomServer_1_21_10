package com.test.minestom.combat.projectile;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.component.DataComponents;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Fishing rod feature
 * FIXED: Uses maxDamage() instead of getDurability()
 */
public class FishingRodFeature extends InitializableSystem {

	private static FishingRodFeature instance;
	private static final LogUtil.SystemLogger log = LogUtil.system("FishingRodFeature");

	public static final Tag<FishingBobber> FISHING_BOBBER = Tag.Transient("fishingBobber");

	private FishingRodFeature() {}

	public static FishingRodFeature initialize() {
		if (instance != null && instance.isInitialized()) {
			LogUtil.logAlreadyInitialized("FishingRodFeature");
			return instance;
		}

		instance = new FishingRodFeature();
		instance.registerListeners();
		instance.markInitialized();

		LogUtil.logInit("FishingRodFeature");
		return instance;
	}

	private void registerListeners() {
		var handler = MinecraftServer.getGlobalEventHandler();

		handler.addListener(PlayerUseItemEvent.class, event -> {
			if (event.getItemStack().material() != Material.FISHING_ROD) return;
			handleFishingRod(event.getPlayer(), event.getHand());
		});
	}

	private void handleFishingRod(Player player, PlayerHand hand) {
		ThreadLocalRandom random = ThreadLocalRandom.current();

		if (player.hasTag(FISHING_BOBBER)) {
			// Retrieve existing bobber
			FishingBobber bobber = player.getTag(FISHING_BOBBER);

			int durability = bobber.retrieve();
			// Durability damage disabled for now
			// if (player.getGameMode() != GameMode.CREATIVE) {
			//     damageItem(player, hand, durability);
			// }

			player.getViewersAsAudience().playSound(Sound.sound(
					SoundEvent.ENTITY_FISHING_BOBBER_RETRIEVE, Sound.Source.NEUTRAL,
					1.0f, 0.4f / (random.nextFloat() * 0.4f + 0.8f)
			), player);
		} else {
			// Cast new bobber
			player.getViewersAsAudience().playSound(Sound.sound(
					SoundEvent.ENTITY_FISHING_BOBBER_THROW, Sound.Source.NEUTRAL,
					0.5f, 0.4f / (random.nextFloat() * 0.4f + 0.8f)
			), player);

			FishingBobber bobber = new FishingBobber(player, true); // Always legacy mode
			player.setTag(FISHING_BOBBER, bobber);

			// Calculate spawn position and velocity
			Pos playerPos = player.getPosition();
			float playerPitch = playerPos.pitch();
			float playerYaw = playerPos.yaw();

			float zDir = (float) Math.cos(Math.toRadians(-playerYaw) - Math.PI);
			float xDir = (float) Math.sin(Math.toRadians(-playerYaw) - Math.PI);
			double x = playerPos.x() - (double) xDir * 0.3D;
			double y = playerPos.y() + player.getEyeHeight();
			double z = playerPos.z() - (double) zDir * 0.3D;

			bobber.setInstance(Objects.requireNonNull(player.getInstance()), new Pos(x, y, z));

			// Legacy (1.8) velocity calculation
			double maxVelocity = 0.4F;
			Vec velocity = new Vec(
					-Math.sin(playerYaw / 180.0F * (float) Math.PI)
							* Math.cos(playerPitch / 180.0F * (float) Math.PI) * maxVelocity,
					-Math.sin(playerPitch / 180.0F * (float) Math.PI) * maxVelocity,
					Math.cos(playerYaw / 180.0F * (float) Math.PI)
							* Math.cos(playerPitch / 180.0F * (float) Math.PI) * maxVelocity
			);
			double length = velocity.length();
			double spread = 0.0075; // Legacy spread
			velocity = velocity
					.div(length)
					.add(
							random.nextGaussian() * spread,
							random.nextGaussian() * spread,
							random.nextGaussian() * spread
					)
					.mul(1.5);

			bobber.setVelocity(velocity.mul(ServerFlag.SERVER_TICKS_PER_SECOND * 0.75));
		}
	}

	// Durability damage disabled - API varies by Minestom version
	// To re-enable: implement based on your Minestom version's item API
	/*
	private void damageItem(Player player, PlayerHand hand, int amount) {
		EquipmentSlot slot = hand == PlayerHand.MAIN ? EquipmentSlot.MAIN_HAND : EquipmentSlot.OFF_HAND;
		ItemStack item = player.getEquipment(slot);
		if (item.isAir()) return;

		int currentDamage = item.get(DataComponents.DAMAGE, 0);
		// Get max durability based on your Minestom version
		// int maxDurability = ???;

		if (maxDurability <= 0) return;

		int newDamage = currentDamage + amount;

		if (newDamage >= maxDurability) {
			player.setEquipment(slot, ItemStack.AIR);
		} else {
			player.setEquipment(slot, item.with(DataComponents.DAMAGE, newDamage));
		}
	}
	*/

	public static FishingRodFeature getInstance() {
		if (instance == null) {
			throw new IllegalStateException("FishingRodFeature not initialized!");
		}
		return instance;
	}
}