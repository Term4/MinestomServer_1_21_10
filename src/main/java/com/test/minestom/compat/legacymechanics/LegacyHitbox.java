package com.test.minestom.compat.legacymechanics;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.Shape;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.*;
import net.minestom.server.instance.block.Block;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LegacyHitbox - Enforces 1.8.9 collision with PRECISE shape checking
 *
 * 1.8.9 Behavior:
 * - Hitbox is ALWAYS 0.6 x 1.8 x 0.6 (doesn't change when sneaking!)
 * - Only visual appearance and eye height change when sneaking
 *
 * FIXED: Checks actual block collision shapes (slabs, stairs, etc.)
 * Prevents modern clients from clipping under low ceilings
 */
public class LegacyHitbox extends InitializableSystem {

    private static LegacyHitbox instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("LegacyHitbox");

    // ===========================
    // 1.8.9 CONSTANTS
    // ===========================

    private static final double HITBOX_WIDTH = 0.6;
    private static final double HITBOX_HEIGHT = 1.8;  // NEVER changes!
    private static final BoundingBox LEGACY_HITBOX = new BoundingBox(HITBOX_WIDTH, HITBOX_HEIGHT, HITBOX_WIDTH);

    // ZERO tolerance for clipping
    private static final double COLLISION_EPSILON = 0.0;
    private static final int TICK_CHECK_INTERVAL = 5;

    // State tracking
    private final Map<UUID, PlayerState> playerStates = new ConcurrentHashMap<>();
    private int tickCounter = 0;

    private LegacyHitbox() {}

    // ===========================
    // INITIALIZATION
    // ===========================

    public static LegacyHitbox initialize() {
        if (instance != null && instance.isInitialized()) {
            LogUtil.logAlreadyInitialized("LegacyHitbox");
            return instance;
        }

        instance = new LegacyHitbox();
        instance.registerListeners();
        instance.markInitialized();

        LogUtil.logInit("LegacyHitbox", "1.8.9 hitbox (always 1.8) with shape-based collision");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        handler.addListener(PlayerSpawnEvent.class, this::onPlayerSpawn);
        handler.addListener(PlayerMoveEvent.class, this::onPlayerMove);
        handler.addListener(PlayerTickEvent.class, this::onPlayerTick);
        handler.addListener(PlayerStartSneakingEvent.class, e -> enforceHitbox(e.getPlayer()));
        handler.addListener(PlayerStopSneakingEvent.class, e -> enforceHitbox(e.getPlayer()));
        handler.addListener(PlayerDisconnectEvent.class, e -> playerStates.remove(e.getPlayer().getUuid()));

        log.info("1.8.9 collision active - precise shape checking (slabs, stairs, etc.)");
    }

    // ===========================
    // EVENT HANDLERS
    // ===========================

    private void onPlayerSpawn(PlayerSpawnEvent event) {
        if (event.isFirstSpawn()) {
            Player player = event.getPlayer();
            playerStates.put(player.getUuid(), new PlayerState());
            enforceHitbox(player);
        }
    }

    /**
     * Validates movement with PRECISE collision shape checking
     */
    private void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        enforceHitbox(player);

        Pos oldPos = player.getPosition();
        Pos newPos = event.getNewPosition();

        // CRITICAL: Check DESTINATION position with full shape collision
        if (!isPositionValid(player, newPos)) {
            // Try sliding
            Pos slidingPos = calculateSlidingPosition(player, oldPos, newPos);

            if (slidingPos != null) {
                event.setNewPosition(slidingPos);
                PlayerState state = playerStates.computeIfAbsent(player.getUuid(), k -> new PlayerState());
                state.slidingCount++;
            } else {
                // Block movement completely
                event.setCancelled(true);
                PlayerState state = playerStates.computeIfAbsent(player.getUuid(), k -> new PlayerState());
                state.blockedCount++;
            }
        }
    }

    private void onPlayerTick(PlayerTickEvent event) {
        tickCounter++;
        if (tickCounter % TICK_CHECK_INTERVAL == 0) {
            Player player = event.getPlayer();
            enforceHitbox(player);

            // Force correction if invalid
            Pos currentPos = player.getPosition();
            if (!isPositionValid(player, currentPos)) {
                Pos correctedPos = findNearestValidPosition(player, currentPos);
                if (correctedPos != null && !correctedPos.samePoint(currentPos)) {
                    player.teleport(correctedPos);
                    log.warn("Corrected clipping for {} (Y: {:.3f} -> {:.3f})",
                            player.getUsername(), currentPos.y(), correctedPos.y());
                }
            }
        }
    }

    // ===========================
    // PRECISE COLLISION CHECKING
    // ===========================

    /**
     * PRECISE collision check using actual block shapes
     *
     * Handles slabs, stairs, and all partial blocks correctly.
     * NO tolerance - if player bounding box intersects block shape, it's invalid.
     */
    private boolean isPositionValid(Player player, Pos pos) {
        var instance = player.getInstance();
        if (instance == null) return true;

        // Calculate block range to check (player hitbox extends 0.3 blocks horizontally, 1.8 up)
        double halfWidth = HITBOX_WIDTH / 2;
        int minBlockX = (int) Math.floor(pos.x() - halfWidth);
        int minBlockY = (int) Math.floor(pos.y());
        int minBlockZ = (int) Math.floor(pos.z() - halfWidth);
        int maxBlockX = (int) Math.floor(pos.x() + halfWidth);
        int maxBlockY = (int) Math.floor(pos.y() + HITBOX_HEIGHT);
        int maxBlockZ = (int) Math.floor(pos.z() + halfWidth);

        // Check each block in range
        for (int bx = minBlockX; bx <= maxBlockX; bx++) {
            for (int by = minBlockY; by <= maxBlockY; by++) {
                for (int bz = minBlockZ; bz <= maxBlockZ; bz++) {
                    Block block = instance.getBlock(bx, by, bz);

                    if (!block.isSolid()) continue;

                    // Get the actual collision shape of this block
                    Shape shape = block.registry().collisionShape();

                    // CRITICAL: Position the BoundingBox at CENTER-BOTTOM (like entity positions)
                    // NOT at the min corner!
                    Point relativePos = new Pos(
                            pos.x() - bx,  // center X relative to block
                            pos.y() - by,  // bottom Y relative to block
                            pos.z() - bz   // center Z relative to block
                    );

                    // Check intersection with player's hitbox
                    if (shape.intersectBox(relativePos, LEGACY_HITBOX)) {
                        return false;  // Collision detected!
                    }
                }
            }
        }

        return true;  // No collisions
    }

    /**
     * Find nearest valid position by pushing player down
     */
    private Pos findNearestValidPosition(Player player, Pos invalidPos) {
        // Try moving down in small increments
        for (double yOffset = 0; yOffset >= -1.0; yOffset -= 0.05) {
            Pos testPos = invalidPos.add(0, yOffset, 0);
            if (isPositionValid(player, testPos)) {
                return testPos;
            }
        }
        return null;
    }

    // ===========================
    // COLLISION SLIDING
    // ===========================

    /**
     * Calculate valid sliding position
     * Every slide is validated with PRECISE collision checking
     */
    private Pos calculateSlidingPosition(Player player, Pos oldPos, Pos newPos) {
        double dx = newPos.x() - oldPos.x();
        double dy = newPos.y() - oldPos.y();
        double dz = newPos.z() - oldPos.z();

        float yaw = newPos.yaw();
        float pitch = newPos.pitch();

        // Try horizontal only
        if (Math.abs(dx) > COLLISION_EPSILON || Math.abs(dz) > COLLISION_EPSILON) {
            Pos horizontal = oldPos.withX(newPos.x()).withZ(newPos.z()).withView(yaw, pitch);
            if (isPositionValid(player, horizontal)) {
                return horizontal;
            }
        }

        // Try X only
        if (Math.abs(dx) > COLLISION_EPSILON) {
            Pos xOnly = oldPos.withX(newPos.x()).withView(yaw, pitch);
            if (isPositionValid(player, xOnly)) {
                return xOnly;
            }
        }

        // Try Z only
        if (Math.abs(dz) > COLLISION_EPSILON) {
            Pos zOnly = oldPos.withZ(newPos.z()).withView(yaw, pitch);
            if (isPositionValid(player, zOnly)) {
                return zOnly;
            }
        }

        // Try vertical only
        if (Math.abs(dy) > COLLISION_EPSILON) {
            Pos vertical = oldPos.withY(newPos.y()).withView(yaw, pitch);
            if (isPositionValid(player, vertical)) {
                return vertical;
            }
        }

        return null;
    }

    // ===========================
    // HITBOX ENFORCEMENT
    // ===========================

    /**
     * Enforce 1.8.9 hitbox (ALWAYS 1.8 - never changes!)
     */
    private void enforceHitbox(Player player) {
        BoundingBox current = player.getBoundingBox();
        if (!current.equals(LEGACY_HITBOX)) {
            player.setBoundingBox(LEGACY_HITBOX);
        }
    }

    // ===========================
    // DEBUGGING
    // ===========================

    public String getStatistics() {
        StringBuilder stats = new StringBuilder();
        stats.append("╔═══════════════════════════════════════╗\n");
        stats.append("║      LegacyHitbox Statistics          ║\n");
        stats.append("╚═══════════════════════════════════════╝\n");
        stats.append(String.format("  Tracked Players: %d\n", playerStates.size()));

        int totalSliding = playerStates.values().stream().mapToInt(s -> s.slidingCount).sum();
        int totalBlocked = playerStates.values().stream().mapToInt(s -> s.blockedCount).sum();
        int total = totalSliding + totalBlocked;

        stats.append(String.format("  Sliding: %d (%.1f%%)\n",
                totalSliding, total > 0 ? 100.0 * totalSliding / total : 0));
        stats.append(String.format("  Blocked: %d (%.1f%%)\n",
                totalBlocked, total > 0 ? 100.0 * totalBlocked / total : 0));

        return stats.toString();
    }

    public void debugPlayer(Player player) {
        Pos pos = player.getPosition();
        double headY = pos.y() + HITBOX_HEIGHT;
        boolean isValid = isPositionValid(player, pos);

        log.info("=== Debug: {} ===", player.getUsername());
        log.info("  Position: {:.3f}, {:.3f}, {:.3f}", pos.x(), pos.y(), pos.z());
        log.info("  Height: {:.2f} (always!)", HITBOX_HEIGHT);
        log.info("  Head at: {:.3f}", headY);
        log.info("  Valid: {}", isValid);
        log.info("  Hitbox: {}", player.getBoundingBox());

        // Check blocks above with shapes
        int baseY = pos.blockY();
        int baseX = pos.blockX();
        int baseZ = pos.blockZ();

        for (int dy = 0; dy <= 2; dy++) {
            Block block = player.getInstance().getBlock(baseX, baseY + dy, baseZ);
            if (block.isSolid()) {
                Shape shape = block.registry().collisionShape();
                log.info("  Y+{}: {} (shape bounds: {})", dy, block.name(),
                        shape.relativeEnd());
            }
        }
    }

    // ===========================
    // STATE TRACKING
    // ===========================

    public static class PlayerState {
        public int slidingCount = 0;
        public int blockedCount = 0;
    }

    public static LegacyHitbox getInstance() {
        if (instance == null) {
            throw new IllegalStateException("LegacyHitbox not initialized!");
        }
        return instance;
    }
}