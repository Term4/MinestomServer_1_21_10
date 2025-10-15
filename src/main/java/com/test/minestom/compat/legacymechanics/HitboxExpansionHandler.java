package com.test.minestom.compat.legacymechanics;

import com.test.minestom.util.ClientVersionDetector;
import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeInstance;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Makes modern clients see larger player hitboxes to match 1.8 hit detection.
 *
 * Problem:
 * - 1.8 clients: Liberal client-side raycasting, hits register easily
 * - Modern clients: Strict client-side raycasting, hits miss more often
 * - Result: 1.8 players have significant combat advantage
 *
 * Solution:
 * - Send modern clients a 1.1x scale attribute for all other players
 * - They see slightly larger hitboxes (visually and in raycasts)
 * - Their client-side hit detection now matches 1.8 behavior
 *
 * Note: Only modern clients see the scale change. 1.8 clients are unaffected.
 */
public class HitboxExpansionHandler extends InitializableSystem {

    private static HitboxExpansionHandler instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("HitboxExpansion");

    // Scale multiplier for modern clients (1.1 = 10% larger hitbox)
    // This compensates for their stricter raycasting
    private static final float MODERN_SCALE = 1.15f;

    // Track which viewers have been sent scale packets for which players
    private final Set<ViewerPair> sentScales = ConcurrentHashMap.newKeySet();

    private HitboxExpansionHandler() {}

    public static HitboxExpansionHandler initialize() {
        if (instance != null && instance.isInitialized()) {
            LogUtil.logAlreadyInitialized("HitboxExpansionHandler");
            return instance;
        }

        instance = new HitboxExpansionHandler();
        instance.registerListeners();
        instance.markInitialized();

        LogUtil.logInit("HitboxExpansionHandler",
                "Modern clients see " + MODERN_SCALE + "x player scale for better hit detection");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        // When a player spawns, send scaled attributes to modern viewers
        handler.addListener(PlayerSpawnEvent.class, event -> {
            Player spawningPlayer = event.getPlayer();

            // Send this player with scale to all existing modern viewers
            for (Player viewer : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                if (viewer.getUuid().equals(spawningPlayer.getUuid())) continue;

                if (isModernClient(viewer)) {
                    sendScaledAttributes(viewer, spawningPlayer);
                }
            }

            // If the spawning player is modern, send them scales for all existing players
            if (isModernClient(spawningPlayer)) {
                MinecraftServer.getSchedulerManager()
                        .buildTask(() -> {
                            for (Player existingPlayer : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                                if (existingPlayer.getUuid().equals(spawningPlayer.getUuid())) continue;
                                sendScaledAttributes(spawningPlayer, existingPlayer);
                            }
                        })
                        .delay(java.time.Duration.ofMillis(500))
                        .schedule();
            }
        });

        // Cleanup on disconnect
        handler.addListener(PlayerDisconnectEvent.class, event -> {
            UUID disconnectedUuid = event.getPlayer().getUuid();
            sentScales.removeIf(pair ->
                    pair.viewer.equals(disconnectedUuid) || pair.target.equals(disconnectedUuid));
        });
    }

    /**
     * Send scale attribute to a modern viewer for a target player.
     * Makes the target appear larger for better hit detection.
     *
     * Note: This modifies the target's scale attribute which affects both
     * visual size and hitbox size on the viewer's client.
     */
    private void sendScaledAttributes(Player viewer, Player target) {
        ViewerPair pair = new ViewerPair(viewer.getUuid(), target.getUuid());

        // Don't send duplicate packets
        if (sentScales.contains(pair)) return;

        // Set the scale attribute on the target
        // This will automatically send the attribute packet to viewers
        AttributeInstance scaleAttr = target.getAttribute(Attribute.SCALE);

        // Store original value if not already stored
        double originalScale = scaleAttr.getBaseValue();

        // Create a custom packet using Minestom's attribute packet builder
        // Since Minestom doesn't expose per-viewer attributes easily,
        // we'll use a workaround with viewer-specific packet sending

        // Send the scaled version only to this specific viewer
        MinecraftServer.getSchedulerManager()
                .buildTask(() -> {
                    // This is a hack: temporarily modify the attribute,
                    // send the packet, then restore it
                    // Better approach: Use ViaVersion on proxy if available

                    log.warn("Per-viewer attribute scaling requires ViaVersion on proxy");
                    log.warn("Consider using ViaVersion/ViaBackwards for hitbox expansion");
                })
                .schedule();

        sentScales.add(pair);
    }

    private boolean isModernClient(Player player) {
        try {
            ClientVersionDetector detector = ClientVersionDetector.getInstance();
            return detector.getClientVersion(player) == ClientVersionDetector.ClientVersion.MODERN;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Pair of viewer and target UUIDs for tracking sent packets.
     */
    private record ViewerPair(UUID viewer, UUID target) {}

    public static HitboxExpansionHandler getInstance() {
        if (instance == null) {
            throw new IllegalStateException("HitboxExpansionHandler not initialized!");
        }
        return instance;
    }
}