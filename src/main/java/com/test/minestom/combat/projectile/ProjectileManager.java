package com.test.minestom.combat.projectile;

import com.test.minestom.util.LogUtil;

/**
 * Projectile Manager - Initializes all projectile systems
 *
 * Handles:
 * - Bows & Arrows
 * - Fishing Rods
 * - Snowballs, Eggs, Ender Pearls
 *
 * Usage:
 * <pre>
 * // In Main.java, after CombatManager.initialize()
 * ProjectileManager.getInstance().initialize();
 * </pre>
 */
public class ProjectileManager {

    private static ProjectileManager instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("ProjectileManager");

    private boolean initialized = false;

    // Projectile features
    private BowFeature bowFeature;
    private FishingRodFeature fishingRodFeature;
    private MiscProjectileFeature miscProjectileFeature;

    private ProjectileManager() {}

    public static ProjectileManager getInstance() {
        if (instance == null) {
            instance = new ProjectileManager();
        }
        return instance;
    }

    /**
     * Initialize all projectile systems.
     * Call this once at server startup, after CombatManager.
     */
    public ProjectileManager initialize() {
        if (initialized) {
            log.warn("Already initialized!");
            return this;
        }

        log.info("╔═══════════════════════════════════════╗");
        log.info("║  Projectile Manager - Initializing   ║");
        log.info("╚═══════════════════════════════════════╝");

        try {
            // Initialize bow feature
            log.info("[1/3] Initializing BowFeature...");
            bowFeature = BowFeature.initialize();

            // Initialize fishing rod feature
            log.info("[2/3] Initializing FishingRodFeature...");
            fishingRodFeature = FishingRodFeature.initialize();

            // Initialize misc projectile feature
            log.info("[3/3] Initializing MiscProjectileFeature...");
            miscProjectileFeature = MiscProjectileFeature.initialize();

            initialized = true;

            log.info("╔═══════════════════════════════════════╗");
            log.info("║   Projectile Systems Initialized ✓   ║");
            log.info("╚═══════════════════════════════════════╝");

            printConfiguration();

        } catch (Exception e) {
            log.error("Initialization failed!", e);
            cleanup();
            throw new RuntimeException("Failed to initialize projectile systems", e);
        }

        return this;
    }

    private void printConfiguration() {
        log.info("");
        log.info("Configuration Summary:");
        log.info("  Bows & Arrows: ✓");
        log.info("  Fishing Rods: ✓");
        log.info("  Snowballs: ✓");
        log.info("  Eggs: ✓");
        log.info("  Ender Pearls: ✓");
        log.info("  Version: 1.8 (Legacy)");
        log.info("");
    }

    public boolean isInitialized() {
        return initialized;
    }

    public String getStatus() {
        if (!initialized) {
            return "Projectile Systems: NOT INITIALIZED";
        }

        StringBuilder status = new StringBuilder();
        status.append("Projectile Systems Status:\n");
        status.append("  BowFeature: ").append(bowFeature != null ? "✓" : "✗").append("\n");
        status.append("  FishingRodFeature: ").append(fishingRodFeature != null ? "✓" : "✗").append("\n");
        status.append("  MiscProjectileFeature: ").append(miscProjectileFeature != null ? "✓" : "✗").append("\n");

        return status.toString();
    }

    // System access
    public BowFeature getBowFeature() {
        requireInitialized();
        return bowFeature;
    }

    public FishingRodFeature getFishingRodFeature() {
        requireInitialized();
        return fishingRodFeature;
    }

    public MiscProjectileFeature getMiscProjectileFeature() {
        requireInitialized();
        return miscProjectileFeature;
    }

    public void shutdown() {
        if (!initialized) {
            log.warn("Not initialized, nothing to shutdown");
            return;
        }

        log.info("Shutting down all projectile systems...");
        cleanup();
        log.info("Shutdown complete");
    }

    private void cleanup() {
        bowFeature = null;
        fishingRodFeature = null;
        miscProjectileFeature = null;
        initialized = false;
    }

    private void requireInitialized() {
        if (!initialized) {
            throw new IllegalStateException("Projectile systems not initialized! Call initialize() first.");
        }
    }
}