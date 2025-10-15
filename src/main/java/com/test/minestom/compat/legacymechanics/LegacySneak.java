package com.test.minestom.compat.legacymechanics;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerStartSneakingEvent;
import net.minestom.server.event.player.PlayerStopSneakingEvent;
import net.minestom.server.instance.block.BlockFace;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enforce 1.8.9 reach mechanics for competitive fairness.
 *
 * Key Insight: Minestom normalizes all clients to 1.27 sneaking eye height,
 * so we don't need version detection - just override eye position for reach calcs.
 *
 * Handles:
 * - Corrected eye heights for reach calculations (1.62 standing, 1.54 sneaking)
 * - Block placement reach validation (4.5 survival, 5.0 creative)
 * - Generalizable for combat reach (future use)
 *
 * Note: Hitbox and pose enforcement handled separately by LegacyHitbox
 */
public final class LegacySneak extends InitializableSystem {
    private static LegacySneak instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("LegacySneak");

    // ===========================
    // CONSTANTS - 1.8.9 VALUES
    // ===========================

    /** 1.8.9 standing eye height */
    public static final double STANDING_EYE_HEIGHT = 1.62;

    /** 1.8.9 sneaking eye height */
    public static final double SNEAKING_EYE_HEIGHT = 1.54;

    /** Block placement reach in survival/adventure (eye to clicked face) */
    public static final double SURVIVAL_BLOCK_PLACEMENT_REACH = 4.5;

    /** Block placement reach in creative (eye to clicked face) */
    public static final double CREATIVE_BLOCK_PLACEMENT_REACH = 5.0;

    /** Combat reach (eye to entity center) - for future use */
    public static final double MAX_COMBAT_REACH = 3.0;

    /** Standard block size in Minecraft */
    private static final double BLOCK_SIZE = 1.0;

    /** Y offset for adding eye height to position */
    private static final double EYE_HEIGHT_Y_OFFSET = 0.0;

    // ===========================
    // STATE TRACKING
    // ===========================

    private final Map<UUID, Boolean> sneakingPlayers = new ConcurrentHashMap<>();

    private LegacySneak() {}

    // ===========================
    // INITIALIZATION
    // ===========================

    public static LegacySneak initialize() {
        if (instance != null && instance.isInitialized()) {
            LogUtil.logAlreadyInitialized("LegacySneak");
            return instance;
        }
        instance = new LegacySneak();
        instance.registerListeners();
        instance.markInitialized();
        LogUtil.logInit("LegacySneak", "1.8.9 reach enforced (4.5 survival, 5.0 creative)");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        // Track sneaking state
        handler.addListener(PlayerStartSneakingEvent.class, e -> {
            sneakingPlayers.put(e.getPlayer().getUuid(), true);
            log.debug("{} started sneaking (eye: {:.2f})",
                    e.getPlayer().getUsername(), SNEAKING_EYE_HEIGHT);
        });

        handler.addListener(PlayerStopSneakingEvent.class, e -> {
            sneakingPlayers.remove(e.getPlayer().getUuid());
            log.debug("{} stopped sneaking (eye: {:.2f})",
                    e.getPlayer().getUsername(), STANDING_EYE_HEIGHT);
        });

        // Validate block placement reach
        handler.addListener(PlayerBlockPlaceEvent.class, this::validateBlockPlacement);

        // Cleanup on disconnect
        handler.addListener(PlayerDisconnectEvent.class, e ->
                sneakingPlayers.remove(e.getPlayer().getUuid()));

        log.info("Enforcing 1.8.9 reach mechanics");
    }

    // ===========================
    // BLOCK PLACEMENT VALIDATION
    // ===========================

    private void validateBlockPlacement(PlayerBlockPlaceEvent event) {
        Player player = event.getPlayer();

        // Get corrected 1.8.9 eye position
        Pos eye = getLegacyEyePosition(player);

        // Get appropriate reach distance for player's game mode
        double maxReach = getBlockPlacementReach(player);

        // Calculate distance to clicked face of neighbor block
        BlockFace clickedFace = event.getBlockFace();
        Point placedPos = event.getBlockPosition();
        Point neighbor = getNeighborBlock(placedPos, clickedFace);

        double distance = distanceToFace(eye, neighbor, clickedFace);

        // Enforce 1.8.9 reach limit
        if (distance > maxReach) {
            event.setCancelled(true);

            log.debug("[DENY] {} placing at {} | face={} neighbor={} | " +
                            "eye={} dist={:.3f} > {:.1f} (mode={} sneaking={})",
                    player.getUsername(),
                    formatPoint(placedPos),
                    clickedFace.name(),
                    formatPoint(neighbor),
                    formatPos(eye),
                    distance,
                    maxReach,
                    player.getGameMode().name(),
                    isSneaking(player));
        }
    }

    // ===========================
    // CORE UTILITIES
    // ===========================

    /**
     * Get player's eye position using 1.8.9 eye heights.
     * This is the corrected position for ALL reach calculations.
     *
     * @param player The player
     * @return Eye position with 1.8.9 height (1.62 standing, 1.54 sneaking)
     */
    public Pos getLegacyEyePosition(Player player) {
        double eyeHeight = isSneaking(player) ? SNEAKING_EYE_HEIGHT : STANDING_EYE_HEIGHT;
        return player.getPosition().add(EYE_HEIGHT_Y_OFFSET, eyeHeight, EYE_HEIGHT_Y_OFFSET);
    }

    /**
     * Get the appropriate block placement reach for a player based on game mode.
     *
     * @param player The player
     * @return 5.0 for creative, 4.5 for survival/adventure/spectator
     */
    public double getBlockPlacementReach(Player player) {
        return player.getGameMode() == GameMode.CREATIVE
                ? CREATIVE_BLOCK_PLACEMENT_REACH
                : SURVIVAL_BLOCK_PLACEMENT_REACH;
    }

    /**
     * Check if player is currently sneaking.
     *
     * @param player The player
     * @return true if sneaking, false otherwise
     */
    public boolean isSneaking(Player player) {
        return sneakingPlayers.getOrDefault(player.getUuid(), false);
    }

    /**
     * Calculate distance from point to the nearest point on a block face.
     *
     * @param point The point to measure from (usually eye position)
     * @param block The block containing the face
     * @param face Which face of the block to measure to
     * @return Distance to the face
     */
    public double distanceToFace(Pos point, Point block, BlockFace face) {
        // Calculate block bounds
        double minX = block.blockX();
        double minY = block.blockY();
        double minZ = block.blockZ();
        double maxX = minX + BLOCK_SIZE;
        double maxY = minY + BLOCK_SIZE;
        double maxZ = minZ + BLOCK_SIZE;

        // Find closest point on the face rectangle
        double closestX, closestY, closestZ;

        switch (face) {
            case TOP:    // y = maxY plane
                closestY = maxY;
                closestX = clamp(point.x(), minX, maxX);
                closestZ = clamp(point.z(), minZ, maxZ);
                break;
            case BOTTOM: // y = minY plane
                closestY = minY;
                closestX = clamp(point.x(), minX, maxX);
                closestZ = clamp(point.z(), minZ, maxZ);
                break;
            case NORTH:  // z = minZ plane
                closestZ = minZ;
                closestX = clamp(point.x(), minX, maxX);
                closestY = clamp(point.y(), minY, maxY);
                break;
            case SOUTH:  // z = maxZ plane
                closestZ = maxZ;
                closestX = clamp(point.x(), minX, maxX);
                closestY = clamp(point.y(), minY, maxY);
                break;
            case WEST:   // x = minX plane
                closestX = minX;
                closestY = clamp(point.y(), minY, maxY);
                closestZ = clamp(point.z(), minZ, maxZ);
                break;
            case EAST:   // x = maxX plane
                closestX = maxX;
                closestY = clamp(point.y(), minY, maxY);
                closestZ = clamp(point.z(), minZ, maxZ);
                break;
            default:
                // Fallback to closest point on entire AABB
                closestX = clamp(point.x(), minX, maxX);
                closestY = clamp(point.y(), minY, maxY);
                closestZ = clamp(point.z(), minZ, maxZ);
        }

        // Calculate Euclidean distance
        double dx = point.x() - closestX;
        double dy = point.y() - closestY;
        double dz = point.z() - closestZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Get the neighbor block that was clicked to place a block.
     *
     * @param placedPos Position where block will be placed
     * @param clickedFace Face that was clicked on the neighbor
     * @return Position of the neighbor block
     */
    private Point getNeighborBlock(Point placedPos, BlockFace clickedFace) {
        int x = placedPos.blockX();
        int y = placedPos.blockY();
        int z = placedPos.blockZ();

        // Calculate neighbor position based on face
        // (opposite direction of the face normal)
        return switch (clickedFace) {
            case TOP    -> new Pos(x, y - 1, z); // Clicked top of block below
            case BOTTOM -> new Pos(x, y + 1, z); // Clicked bottom of block above
            case NORTH  -> new Pos(x, y, z + 1); // Clicked north face of block south
            case SOUTH  -> new Pos(x, y, z - 1); // Clicked south face of block north
            case WEST   -> new Pos(x + 1, y, z); // Clicked west face of block east
            case EAST   -> new Pos(x - 1, y, z); // Clicked east face of block west
        };
    }

    // ===========================
    // HELPER METHODS
    // ===========================

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private String formatPoint(Point p) {
        return String.format("(%d,%d,%d)", p.blockX(), p.blockY(), p.blockZ());
    }

    private String formatPos(Pos p) {
        return String.format("(%.3f,%.3f,%.3f)", p.x(), p.y(), p.z());
    }

    public static LegacySneak getInstance() {
        if (instance == null) {
            throw new IllegalStateException("LegacySneak not initialized!");
        }
        return instance;
    }
}