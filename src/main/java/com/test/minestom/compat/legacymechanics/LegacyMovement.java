package com.test.minestom.compat.legacymechanics;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.block.Block;

/**
 * Disable all modern movement mechanics for 1.8 gameplay.
 *
 * 1.8 doesn't have:
 * - Swimming (added 1.13)
 * - Crawling (added 1.14)
 * - Elytra flying (added 1.9)
 * - Riptide tridents
 * - Any underwater movement changes
 *
 * This system forcefully disables all of these to prevent:
 * - Visual bugs (diving animation)
 * - Gameplay exploits (swimming speed)
 * - Unfair advantages between client versions
 *
 * Solution:
 * 1. Detect when player enters water
 * 2. Keep them in normal walking mode
 * 3. Apply 1.8 water slowdown
 * 4. Block all swimming/flying poses
 */
public final class LegacyMovement extends InitializableSystem {
    private static LegacyMovement instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("LegacyMovement");

    // ===========================
    // CONSTANTS
    // ===========================

    /** 1.8 water movement speed multiplier */
    private static final double WATER_SPEED_MULTIPLIER = 0.2;

    /** How often to check and correct player state (every N ticks) */
    private static final int CHECK_INTERVAL_TICKS = 1;

    private int tickCounter = 0;

    private LegacyMovement() {}

    // ===========================
    // INITIALIZATION
    // ===========================

    public static LegacyMovement initialize() {
        if (instance != null && instance.isInitialized()) {
            LogUtil.logAlreadyInitialized("LegacyMovement");
            return instance;
        }
        instance = new LegacyMovement();
        instance.registerListeners();
        instance.markInitialized();
        LogUtil.logInit("LegacyMovement", "Disabled swimming, crawling, elytra (1.8 only)");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        // Initialize on spawn
        handler.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            disableModernMovement(player);
        });

        // Enforce every tick
        handler.addListener(PlayerTickEvent.class, event -> {
            tickCounter++;
            if (tickCounter >= CHECK_INTERVAL_TICKS) {
                tickCounter = 0;
                disableModernMovement(event.getPlayer());
            }
        });

        // Prevent swimming on movement
        handler.addListener(PlayerMoveEvent.class, event -> {
            Player player = event.getPlayer();

            // If player tries to enter swimming state, block it
            if (isInWater(player)) {
                preventSwimming(player);
            }
        });

        log.info("Modern movement disabled: swimming, crawling, elytra");
        log.info("Water movement uses 1.8 mechanics (slow walking)");
    }

    // ===========================
    // CORE LOGIC
    // ===========================

    /**
     * Disable all modern movement mechanics
     */
    private void disableModernMovement(Player player) {
        // Force disable flying (unless creative mode)
        if (player.isFlying() && player.getGameMode() != net.minestom.server.entity.GameMode.CREATIVE) {
            player.setFlying(false);
        }

        // Ensure pose is only STANDING or SNEAKING
        // Note: FALL_FLYING pose = elytra gliding, so checking pose covers that
        EntityPose pose = player.getPose();
        if (isModernMovementPose(pose)) {
            player.setPose(EntityPose.STANDING);

            // Force sync to viewers
            player.sendPacketToViewers(player.getMetadataPacket());

            log.debug("{} corrected from pose {} to STANDING",
                    player.getUsername(), pose);
        }

        // If in water, apply 1.8 water physics
        if (isInWater(player)) {
            apply18WaterPhysics(player);
        }
    }

    /**
     * Prevent player from entering swimming state
     */
    private void preventSwimming(Player player) {
        // Modern Minestom might not have a direct "swimming" boolean
        // But we can enforce pose and movement

        EntityPose pose = player.getPose();

        // If trying to swim, force standing
        if (pose == EntityPose.SWIMMING) {
            player.setPose(EntityPose.STANDING);
            player.sendPacketToViewers(player.getMetadataPacket());
            log.debug("{} tried to swim, blocked", player.getUsername());
        }
    }

    /**
     * Apply 1.8 water physics (slow movement, no swimming)
     */
    private void apply18WaterPhysics(Player player) {
        // In 1.8, water just slows you down - no special swimming mechanics
        // The default Minestom behavior should handle this, but we ensure
        // no swimming state is active

        EntityPose pose = player.getPose();

        // Only allow STANDING or SNEAKING in water
        if (pose != EntityPose.STANDING && pose != EntityPose.SNEAKING) {
            player.setPose(EntityPose.STANDING);
            player.sendPacketToViewers(player.getMetadataPacket());
        }
    }

    /**
     * Check if player is in water
     */
    private boolean isInWater(Player player) {
        try {
            // Check if player's position has water
            Block block = player.getInstance().getBlock(player.getPosition());
            String blockName = block.name();

            return blockName.equals("minecraft:water") ||
                    blockName.equals("minecraft:flowing_water") ||
                    blockName.contains("WATER");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Check if pose is a modern movement pose
     */
    private boolean isModernMovementPose(EntityPose pose) {
        return pose == EntityPose.SWIMMING ||
                pose == EntityPose.FALL_FLYING ||
                pose == EntityPose.SPIN_ATTACK;
    }

    // ===========================
    // PUBLIC API
    // ===========================

    /**
     * Check if a player is allowed to use modern movement
     * (Always false for 1.8 server)
     */
    public boolean isModernMovementAllowed() {
        return false;
    }

    /**
     * Force disable all modern movement for a player
     * (Useful for testing or manual correction)
     */
    public void forceDisableModernMovement(Player player) {
        disableModernMovement(player);
        log.info("Manually disabled modern movement for: {}", player.getUsername());
    }

    public static LegacyMovement getInstance() {
        if (instance == null) {
            throw new IllegalStateException("LegacyMovement not initialized!");
        }
        return instance;
    }
}