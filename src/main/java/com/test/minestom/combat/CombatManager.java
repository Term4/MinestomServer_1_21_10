package com.test.minestom.combat;

import com.test.minestom.combat.systems.ArmorSystem;
import com.test.minestom.combat.systems.CombatSystem;
import com.test.minestom.combat.systems.DamageSystem;
import com.test.minestom.combat.features.blocking.BlockingFeature;
import com.test.minestom.combat.features.knockback.KnockbackHandler;
import com.test.minestom.combat.features.knockback.sync.KnockbackSyncHandler;
import com.test.minestom.util.LogUtil;
import com.test.minestom.config.combat.CombatMode;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

/**
 * PvP System Manager - Orchestrates initialization, configuration, and lifecycle
 * of all PvP-related systems in the correct order.
 *
 * NOW WITH BLOCKING SUPPORT!
 *
 * Benefits:
 * - Single point of initialization (one line to set up everything)
 * - Guaranteed correct initialization order
 * - Automatic cleanup on shutdown
 * - Future: Runtime mode switching support
 */
public class CombatManager {

    private static CombatManager instance;

    private static final LogUtil.SystemLogger log = LogUtil.system("CombatManager");

    // Current configuration
    private CombatMode currentMode;
    private boolean initialized = false;

    // System references
    private ArmorSystem armorSystem;
    private DamageSystem damageSystem;
    private BlockingFeature blockingFeature;  // NEW: Blocking system
    private KnockbackHandler knockbackHandler;
    private CombatSystem combatSystem;

    private CombatManager() {}

    public static CombatManager getInstance() {
        if (instance == null) {
            instance = new CombatManager();
        }
        return instance;
    }

    // ===========================
    // INITIALIZATION
    // ===========================

    /**
     * Initialize all PvP systems with the given combat mode.
     * This is the main entry point - call this once at server startup.
     *
     * @param mode The combat mode to use (MINEMEN, VANILLA, etc.)
     * @return this manager for chaining
     */
    public CombatManager initialize(CombatMode mode) {
        if (initialized) {
            MinecraftServer.LOGGER.warn("[CombatManager] Already initialized! Call shutdown() first to reinitialize.");
            return this;
        }

        this.currentMode = mode;

        log.info("╔═══════════════════════════════════════╗");
        log.info("║   PvP System Manager - Initializing  ║");
        log.info("╠═══════════════════════════════════════╣");
        log.info("║ Mode: {}", String.format("%-32s", mode.getDisplayName()) + "║");
        log.info("╚═══════════════════════════════════════╝");

        // Initialize systems in correct order
        // Order is CRITICAL - don't change without understanding dependencies!
        try {
            // Step 1: ArmorSystem (must be first - modifies damage before other systems)
            initializeArmorSystem();

            // Step 2: DamageSystem (handles environmental damage + invulnerability)
            initializeDamageSystem(mode);

            // Step 3: BlockingFeature (modifies damage when blocking)
            initializeBlockingFeature(mode);

            // Step 4: KnockbackHandler (must be ready before combat system needs it)
            initializeKnockbackHandler(mode);

            // Step 5: CombatSystem (player attacks - depends on knockback)
            initializeCombatSystem(mode);

            initialized = true;

            log.info("╔═══════════════════════════════════════╗");
            log.info("║   PvP Systems Initialized ✓          ║");
            log.info("╚═══════════════════════════════════════╝");

            printConfiguration();

        } catch (Exception e) {
            log.error("Initialization failed!", e);
            cleanup();
            throw new RuntimeException("Failed to initialize PvP systems", e);
        }

        return this;
    }

    /**
     * Initialize with default MINEMEN mode
     */
    public CombatManager initialize() {
        return initialize(CombatMode.MINEMEN);
    }

    // ===========================
    // INDIVIDUAL SYSTEM INITIALIZATION
    // ===========================

    private void initializeArmorSystem() {
        log.info("[1/5] Initializing ArmorSystem...");
        armorSystem = ArmorSystem.initialize();
    }

    private void initializeDamageSystem(CombatMode mode) {
        log.info("[2/5] Initializing DamageSystem...");
        damageSystem = DamageSystem.initialize(mode.buildDamageConfig());
    }

    private void initializeBlockingFeature(CombatMode mode) {
        log.info("[3/5] Initializing BlockingFeature...");
        blockingFeature = BlockingFeature.initialize(mode.buildBlockingConfig());
    }

    private void initializeKnockbackHandler(CombatMode mode) {
        log.info("[4/5] Initializing KnockbackHandler...");

        knockbackHandler = KnockbackHandler.initialize(mode.getKnockbackProfile());
        knockbackHandler.setKnockbackSyncEnabled(false);
    }

    private void initializeCombatSystem(CombatMode mode) {
        log.info("[5/5] Initializing CombatSystem...");
        combatSystem = CombatSystem.initialize(mode.buildCombatConfig());
    }

    // ===========================
    // RUNTIME CONFIGURATION
    // ===========================

    /**
     * Change knockback sync setting at runtime
     */
    public void setKnockbackSyncEnabled(boolean enabled) {
        if (!initialized) {
            throw new IllegalStateException("Cannot configure before initialization!");
        }
        knockbackHandler.setKnockbackSyncEnabled(enabled);
    }

    /**
     * Enable or disable blocking at runtime
     */
    public void setBlockingEnabled(boolean enabled) {
        requireInitialized();
        blockingFeature.setEnabled(enabled);
        log.info("Blocking {}", enabled ? "enabled" : "disabled");
    }

    /**
     * Get the current combat mode
     */
    public CombatMode getCurrentMode() {
        return currentMode;
    }

    /**
     * Check if systems are initialized
     */
    public boolean isInitialized() {
        return initialized;
    }

    // ===========================
    // CLEANUP
    // ===========================

    /**
     * Clean up player data when they disconnect
     */
    public void cleanupPlayer(Player player) {
        if (!initialized) return;

        if (damageSystem != null) {
            damageSystem.cleanup(player);
        }
        if (blockingFeature != null) {
            blockingFeature.cleanup(player);
        }
        if (combatSystem != null) {
            combatSystem.cleanup(player);
        }
        if (knockbackHandler != null) {
            knockbackHandler.removePlayerData(player);
        }
    }

    /**
     * Shutdown all systems (for server stop or reinitialize)
     */
    public void shutdown() {
        if (!initialized) {
            log.warn("Not initialized, nothing to shutdown");
            return;
        }

        log.info("Shutting down all PvP systems...");

        // Cleanup all players first
        MinecraftServer.getConnectionManager().getOnlinePlayers()
                .forEach(this::cleanupPlayer);

        // Shutdown each system
        if (damageSystem != null) {
            try {
                damageSystem.shutdown();
            } catch (Exception e) {
                log.error("DamageSystem shutdown failed", e);
            }
        }

        if (blockingFeature != null) {
            try {
                blockingFeature.shutdown();
            } catch (Exception e) {
                log.error("BlockingFeature shutdown failed", e);
            }
        }

        if (knockbackHandler != null) {
            try {
                knockbackHandler.shutdown();
            } catch (Exception e) {
                log.error("KnockbackHandler shutdown failed", e);
            }
        }

        if (combatSystem != null) {
            try {
                combatSystem.shutdown();
            } catch (Exception e) {
                log.error("CombatSystem shutdown failed", e);
            }
        }

        // Shutdown sync handler
        try {
            KnockbackSyncHandler.getInstance().shutdown();
        } catch (Exception e) {
            log.error("KnockbackSyncHandler shutdown failed", e);
        }

        // Reset references
        armorSystem = null;
        damageSystem = null;
        blockingFeature = null;
        knockbackHandler = null;
        combatSystem = null;

        initialized = false;
        log.info("Shutdown complete");
    }

    private void cleanup() {
        // Clear all player data
        MinecraftServer.getConnectionManager().getOnlinePlayers().forEach(this::cleanupPlayer);

        // Reset references
        armorSystem = null;
        damageSystem = null;
        blockingFeature = null;
        knockbackHandler = null;
        combatSystem = null;

        initialized = false;
    }

    // ===========================
    // INFORMATION / DEBUGGING
    // ===========================

    private void printConfiguration() {
        log.info("");
        log.info("Configuration Summary:");
        log.info("  Mode: {}", currentMode.getDisplayName());
        log.info("  Description: {}", currentMode.getDescription());
        log.info("  Knockback: {}", currentMode.getKnockbackProfile().name());
        log.info("  Reach: {}-{} blocks", currentMode.getMinReach(), currentMode.getMaxReach());
        log.info("  Invulnerability: {}", currentMode.getInvulnerabilityDescription());
        log.info("  Critical Multiplier: {}x", currentMode.getCriticalMultiplier());
        log.info("  Blocking: {}", currentMode.getBlockingDescription());
        log.info("");
    }

    /**
     * Get detailed status of all systems
     */
    public String getStatus() {
        if (!initialized) {
            return "PvP Systems: NOT INITIALIZED";
        }

        StringBuilder status = new StringBuilder();
        status.append("PvP Systems Status:\n");
        status.append("  Mode: ").append(currentMode.getDisplayName()).append("\n");
        status.append("  ArmorSystem: ").append(armorSystem != null ? "✓" : "✗").append("\n");
        status.append("  DamageSystem: ").append(damageSystem != null ? "✓" : "✗").append("\n");
        status.append("  BlockingFeature: ").append(blockingFeature != null ? "✓" : "✗").append("\n");
        status.append("  KnockbackHandler: ").append(knockbackHandler != null ? "✓" : "✗").append("\n");
        status.append("  CombatSystem: ").append(combatSystem != null ? "✓" : "✗").append("\n");

        return status.toString();
    }

    // ===========================
    // SYSTEM ACCESS (for advanced use)
    // ===========================

    public ArmorSystem getArmorSystem() {
        requireInitialized();
        return armorSystem;
    }

    public DamageSystem getDamageSystem() {
        requireInitialized();
        return damageSystem;
    }

    public BlockingFeature getBlockingFeature() {
        requireInitialized();
        return blockingFeature;
    }

    public KnockbackHandler getKnockbackHandler() {
        requireInitialized();
        return knockbackHandler;
    }

    public CombatSystem getCombatSystem() {
        requireInitialized();
        return combatSystem;
    }

    private void requireInitialized() {
        if (!initialized) {
            throw new IllegalStateException("PvP systems not initialized! Call initialize() first.");
        }
    }
}