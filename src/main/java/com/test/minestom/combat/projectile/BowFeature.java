package com.test.minestom.combat.projectile;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import com.test.minestom.util.ViewerBasedAnimationHandler;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.event.item.PlayerBeginItemUseEvent;
import net.minestom.server.event.item.PlayerCancelItemUseEvent;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.item.ItemAnimation;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.EnchantmentList;
import net.minestom.server.item.enchant.Enchantment;
import net.minestom.server.component.DataComponents;
import net.minestom.server.sound.SoundEvent;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bow shooting feature - WITH VERSION-BASED ANIMATION SYNC
 * ✅ Modern clients: Smooth even when laggy (state change only)
 * ✅ Legacy clients: Constant updates prevent animation breaking
 */
public class BowFeature extends InitializableSystem {

	private static BowFeature instance;
	private static final LogUtil.SystemLogger log = LogUtil.system("BowFeature");

	private final Map<UUID, Boolean> drawingBows = new ConcurrentHashMap<>();

	private BowFeature() {}

	public static BowFeature initialize() {
		if (instance != null && instance.isInitialized()) {
			LogUtil.logAlreadyInitialized("BowFeature");
			return instance;
		}

		instance = new BowFeature();
		instance.registerListeners();
		instance.markInitialized();

		LogUtil.logInit("BowFeature");
		return instance;
	}

	private void registerListeners() {
		var handler = MinecraftServer.getGlobalEventHandler();

		// Start tracking when bow is drawn
		handler.addListener(PlayerBeginItemUseEvent.class, event -> {
			if (event.getAnimation() == ItemAnimation.BOW) {
				if (event.getPlayer().getGameMode() != GameMode.CREATIVE
						&& getArrowFromInventory(event.getPlayer()) == null) {
					event.setCancelled(true);
				} else {
					startDrawing(event.getPlayer());
				}
			}
		});

		// Stop tracking when bow is released
		handler.addListener(PlayerCancelItemUseEvent.class, event -> {
			if (event.getItemStack().material() == Material.BOW) {
				stopDrawing(event.getPlayer());
				handleBowRelease(event);
			}
		});

		// Stop on slot change
		handler.addListener(PlayerChangeHeldSlotEvent.class, event -> {
			if (isDrawingBow(event.getPlayer())) {
				stopDrawing(event.getPlayer());
			}
		});

		// Cleanup on disconnect
		handler.addListener(PlayerDisconnectEvent.class, event -> {
			stopDrawing(event.getPlayer());
			drawingBows.remove(event.getPlayer().getUuid());
		});
	}

	// ===========================
	// BOW DRAWING STATE
	// ===========================

	private void startDrawing(Player player) {
		UUID uuid = player.getUuid();

		if (isDrawingBow(player)) {
			return; // Already drawing
		}

		drawingBows.put(uuid, true);

		// ✅ Register with version-based animation handler
		// Handler will automatically:
		// - Send to modern clients: on state change only
		// - Send to legacy clients: every tick
		ViewerBasedAnimationHandler.getInstance().registerAnimation(
				player,
				"bow_drawing",
				this::isDrawingBow
		);

		log.debug("{} started drawing bow", player.getUsername());
	}

	private void stopDrawing(Player player) {
		UUID uuid = player.getUuid();

		if (!isDrawingBow(player)) {
			return; // Not drawing
		}

		drawingBows.remove(uuid);

		// ✅ Unregister from animation handler
		ViewerBasedAnimationHandler.getInstance().unregisterAnimation(player);

		log.debug("{} stopped drawing bow", player.getUsername());
	}

	private boolean isDrawingBow(Player player) {
		return Boolean.TRUE.equals(drawingBows.get(player.getUuid()));
	}

	// ===========================
	// BOW RELEASE (SHOOTING)
	// ===========================

	private void handleBowRelease(PlayerCancelItemUseEvent event) {
		Player player = event.getPlayer();
		ItemStack stack = event.getItemStack();
		if (stack.material() != Material.BOW) return;

		EnchantmentList enchantments = stack.get(DataComponents.ENCHANTMENTS);
		if (enchantments == null) enchantments = EnchantmentList.EMPTY;

		boolean infinite = player.getGameMode() == GameMode.CREATIVE
				|| enchantments.level(Enchantment.INFINITY) > 0;

		ItemStack arrowStack;
		int arrowSlot;

		ArrowResult arrowResult = getArrowFromInventory(player);
		if (!infinite && arrowResult == null) return;

		if (arrowResult == null) {
			arrowStack = Arrow.DEFAULT_ARROW;
			arrowSlot = -1;
		} else {
			arrowStack = arrowResult.stack;
			arrowSlot = arrowResult.slot;
		}

		long useTicks = player.getCurrentItemUseTime();
		double power = getBowPower(useTicks);
		if (power < 0.1) return;

		// Create arrow
		AbstractArrow arrow = createArrow(arrowStack.withAmount(1), player);

		if (power >= 1) arrow.setCritical(true);

		// Apply enchantments
		int powerLevel = enchantments.level(Enchantment.POWER);
		if (powerLevel > 0) {
			arrow.setBaseDamage(arrow.getBaseDamage() + (double) powerLevel * 0.5 + 0.5);
		}

		int punchLevel = enchantments.level(Enchantment.PUNCH);
		if (punchLevel > 0) arrow.setKnockback(punchLevel);

		if (enchantments.level(Enchantment.FLAME) > 0) {
			arrow.setFireTicksLeft(100 * ServerFlag.SERVER_TICKS_PER_SECOND);
		}

		// Set pickup mode
		boolean reallyInfinite = infinite && arrowStack.material() == Material.ARROW;
		if (reallyInfinite || player.getGameMode() == GameMode.CREATIVE) {
			arrow.setPickupMode(AbstractArrow.PickupMode.CREATIVE_ONLY);
		}

		// Spawn arrow
		Pos playerPos = player.getPosition();
		double yawRad = Math.toRadians(playerPos.yaw());
		double forwardX = -Math.sin(yawRad) * 0.3;
		double forwardZ = Math.cos(yawRad) * 0.3;

		Pos spawnPos = playerPos.add(
				forwardX,
				player.getEyeHeight(),
				forwardZ
		);

		// Set velocity BEFORE spawning
		arrow.shootFromRotation(spawnPos.pitch(), spawnPos.yaw(), 0, power * 3, 1.0);

		// Add player momentum
		Vec finalVel = arrow.getVelocity();
		float spawnYaw = (float) Math.toDegrees(Math.atan2(finalVel.x(), finalVel.z()));
		float spawnPitch = (float) Math.toDegrees(
				Math.atan2(finalVel.y(), Math.sqrt(finalVel.x() * finalVel.x() + finalVel.z() * finalVel.z())));

		spawnPos = spawnPos.withView(spawnYaw, spawnPitch);
		arrow.setInstance(Objects.requireNonNull(player.getInstance()), spawnPos);

		// Play sound
		ThreadLocalRandom random = ThreadLocalRandom.current();
		player.getViewersAsAudience().playSound(Sound.sound(
				SoundEvent.ENTITY_ARROW_SHOOT, Sound.Source.PLAYER,
				1.0f, 1.0f / (random.nextFloat() * 0.4f + 1.2f) + (float) power * 0.5f
		), player);

		// Consume arrow
		if (!reallyInfinite && player.getGameMode() != GameMode.CREATIVE && arrowSlot >= 0) {
			player.getInventory().setItemStack(arrowSlot,
					arrowStack.withAmount(arrowStack.amount() - 1));
		}
	}

	// ===========================
	// UTILITY METHODS
	// ===========================

	private double getBowPower(long ticks) {
		double seconds = ticks / (double) ServerFlag.SERVER_TICKS_PER_SECOND;
		double power = (seconds * seconds + seconds * 2.0) / 3.0;
		return Math.min(power, 1.0);
	}

	private AbstractArrow createArrow(ItemStack stack, Entity shooter) {
		return new Arrow(shooter);
	}

	private ArrowResult getArrowFromInventory(Player player) {
		// Check offhand first
		ItemStack offhand = player.getItemInOffHand();
		if (isArrow(offhand)) {
			return new ArrowResult(offhand, 40);
		}

		// Check main hand
		ItemStack mainHand = player.getItemInMainHand();
		if (isArrow(mainHand)) {
			return new ArrowResult(mainHand, player.getHeldSlot());
		}

		// Search inventory
		ItemStack[] items = player.getInventory().getItemStacks();
		for (int i = 0; i < items.length; i++) {
			ItemStack item = items[i];
			if (item != null && !item.isAir() && isArrow(item)) {
				return new ArrowResult(item, i);
			}
		}

		// Creative mode
		if (player.getGameMode() == GameMode.CREATIVE) {
			return new ArrowResult(Arrow.DEFAULT_ARROW, -1);
		}

		return null;
	}

	private boolean isArrow(ItemStack stack) {
		if (stack == null || stack.isAir()) return false;
		return stack.material() == Material.ARROW;
	}

	private record ArrowResult(ItemStack stack, int slot) {}

	public static BowFeature getInstance() {
		if (instance == null) {
			throw new IllegalStateException("BowFeature not initialized!");
		}
		return instance;
	}
}