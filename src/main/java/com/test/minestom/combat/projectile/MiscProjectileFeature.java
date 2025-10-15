package com.test.minestom.combat.projectile;

import com.test.minestom.combat.systems.DamageSystem;
import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.sound.SoundEvent;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Misc projectile feature - handles snowballs, eggs, and ender pearls
 * FIXED: Removed all MinestomPvP dependencies
 */
public class MiscProjectileFeature extends InitializableSystem {

	private static MiscProjectileFeature instance;
	private static final LogUtil.SystemLogger log = LogUtil.system("MiscProjectileFeature");

	private MiscProjectileFeature() {}

	public static MiscProjectileFeature initialize() {
		if (instance != null && instance.isInitialized()) {
			LogUtil.logAlreadyInitialized("MiscProjectileFeature");
			return instance;
		}

		instance = new MiscProjectileFeature();
		instance.registerListeners();
		instance.markInitialized();

		LogUtil.logInit("MiscProjectileFeature");
		return instance;
	}

	private void registerListeners() {
		var handler = MinecraftServer.getGlobalEventHandler();

		handler.addListener(PlayerUseItemEvent.class, event -> {
			Material material = event.getItemStack().material();

			if (material != Material.SNOWBALL && material != Material.EGG
					&& material != Material.ENDER_PEARL) {
				return;
			}

			handleThrowProjectile(event.getPlayer(), event.getItemStack(), event.getHand());
		});
	}

	private void handleThrowProjectile(Player player, ItemStack stack, net.minestom.server.entity.PlayerHand hand) {
		boolean snowball = stack.material() == Material.SNOWBALL;
		boolean enderpearl = stack.material() == Material.ENDER_PEARL;
		boolean egg = stack.material() == Material.EGG;

		// Create projectile
		SoundEvent soundEvent;
		CustomEntityProjectile projectile;

		if (snowball) {
			soundEvent = SoundEvent.ENTITY_SNOWBALL_THROW;
			projectile = new Snowball(player);
		} else if (enderpearl) {
			soundEvent = SoundEvent.ENTITY_ENDER_PEARL_THROW;
			projectile = new ThrownEnderpearl(player);
		} else { // egg
			soundEvent = SoundEvent.ENTITY_EGG_THROW;
			projectile = new ThrownEgg(player);
		}

		// Set item appearance
		((ItemHoldingProjectile) projectile).setItem(stack);

		// Play sound
		ThreadLocalRandom random = ThreadLocalRandom.current();
		player.getViewersAsAudience().playSound(Sound.sound(
				soundEvent,
				snowball || enderpearl ? Sound.Source.NEUTRAL : Sound.Source.PLAYER,
				0.5f, 0.4f / (random.nextFloat() * 0.4f + 0.8f)
		), player);

		// ✅ FIX: Spawn in front of player to avoid hitbox collision
		Pos playerPos = player.getPosition();

		// Calculate forward direction
		double yawRad = Math.toRadians(playerPos.yaw());
		double forwardX = -Math.sin(yawRad) * 0.5; // 0.5 blocks forward
		double forwardZ = Math.cos(yawRad) * 0.5;

		Pos spawnPos = playerPos.add(
				forwardX,
				player.getEyeHeight() - 0.1,
				forwardZ
		);

		// Calculate velocity BEFORE spawning
		projectile.shootFromRotation(spawnPos.pitch(), spawnPos.yaw(), 0, 1.5, 1.0);

		// Spawn with velocity already set
		projectile.setInstance(Objects.requireNonNull(player.getInstance()), spawnPos);

		// Consume item
		if (player.getGameMode() != GameMode.CREATIVE) {
			player.setItemInHand(hand, stack.withAmount(stack.amount() - 1));
		}
	}

	public static MiscProjectileFeature getInstance() {
		if (instance == null) {
			throw new IllegalStateException("MiscProjectileFeature not initialized!");
		}
		return instance;
	}
}