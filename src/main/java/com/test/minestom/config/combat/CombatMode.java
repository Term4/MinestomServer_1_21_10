package com.test.minestom.config.combat;

import com.test.minestom.config.gameplay.DamageConfig;
import com.test.minestom.config.blocking.BlockingConfig;
import com.test.minestom.combat.features.knockback.KnockbackProfile;

/**
 * Combat mode presets - single source of truth for all PvP configurations.
 * Each mode bundles together all the settings needed for that combat style.
 */
public enum CombatMode {
    /**
     * MinemanClub/MMC style - fast-paced combo combat
     */
    MINEMEN(ModeConfig.builder()
            .name("MinemanClub")
            .description("Fast combo combat with no invulnerability")
            .knockback(KnockbackProfile.MINEMEN)
            .reach(3.0, 5.0)
            .invulnerabilityTicks(10)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(true)
            .blocking(0.5, 0.95, 0.95)
            .sprintWindow(true, false, 5)  // dynamic, not doubled, 5 tick max
            .damageReplacement(true, false)
            .build()),

    /**
     * Vanilla 1.8 - classic Minecraft PvP
     */
    VANILLA(ModeConfig.builder()
            .name("Vanilla 1.8")
            .description("Classic 1.8 PvP mechanics")
            .knockback(KnockbackProfile.VANILLA)
            .reach(3.0, 5.0)
            .invulnerabilityTicks(10)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(false)  // Vanilla prevents sprint crits
            .blocking(0.5, 0.5, 0.5)
            .sprintWindow(false, false, 4)  // fixed 4 ticks
            .damageReplacement(true, false)
            .build()),

    /**
     * Hypixel style - similar to vanilla but tweaked
     */
    HYPIXEL(ModeConfig.builder()
            .name("Hypixel")
            .description("Hypixel network combat style")
            .knockback(KnockbackProfile.HYPIXEL)
            .reach(3.0, 5.0)
            .invulnerabilityTicks(10)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(true)
            .blocking(0.5, 0.5, 0.5)
            .sprintWindow(true, false, 5)  // dynamic
            .damageReplacement(true, false)
            .build()),

    /**
     * Lunar Network style
     */
    LUNAR(ModeConfig.builder()
            .name("Lunar")
            .description("Lunar Network combat style")
            .knockback(KnockbackProfile.MINEMEN)
            .reach(3.0, 5.0)
            .invulnerabilityTicks(5)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(true)
            .blocking(0.4, 0.6, 0.6)
            .sprintWindow(true, true, 5)  // dynamic, doubled for forgiveness
            .damageReplacement(true, false)
            .build()),

    /**
     * Intave/Grim - Modern anticheat friendly
     */
    INTAVE(ModeConfig.builder()
            .name("Intave/Grim")
            .description("Modern anticheat compatible combat")
            .knockback(KnockbackProfile.INTAVE)
            .reach(3.0, 4.5)  // Shorter reach for anticheat
            .invulnerabilityTicks(10)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(true)
            .blocking(0.5, 0.5, 0.5)
            .sprintWindow(true, false, 5)
            .damageReplacement(true, false)
            .build()),

    /**
     * Balanced mode - middle ground for general play
     */
    BALANCED(ModeConfig.builder()
            .name("Balanced")
            .description("Balanced combat for general play")
            .knockback(KnockbackProfile.VANILLA)
            .reach(3.0, 5.0)
            .invulnerabilityTicks(5)
            .criticalMultiplier(1.5f)
            .allowSprintCrits(true)
            .blocking(0.5, 0.5, 0.5)
            .sprintWindow(true, false, 5)
            .damageReplacement(true, false)
            .build()),

    /**
     * Debug mode - for testing extreme cases
     */
    DEBUG(ModeConfig.builder()
            .name("Debug")
            .description("Testing mode with extreme values")
            .knockback(KnockbackProfile.MINEMEN)
            .reach(2.0, 6.0)
            .invulnerabilityTicks(0)
            .criticalMultiplier(2.0f)
            .allowSprintCrits(true)
            .blocking(0.75, 0.2, 0.2)
            .sprintWindow(true, true, 5)  // dynamic, doubled
            .damageReplacement(true, false)
            .build());

    private final ModeConfig config;

    CombatMode(ModeConfig config) {
        this.config = config;
    }

    // ===========================
    // CONFIG BUILDERS
    // ===========================

    public DamageConfig buildDamageConfig() {
        return DamageConfig.builder()
                .fallDamage(true, 1.0f)
                .fireDamage(true, 1.0f)
                .invulnerabilityTicks(config.invulnerabilityTicks)
                .damageReplacement(config.damageReplacementEnabled, config.knockbackOnReplacementEnabled)
                .build();
    }

    public CombatConfig buildCombatConfig() {
        return CombatConfig.builder()
                .reach(config.minReach, config.maxReach)
                .attackCooldownTicks(0)
                .knockback(config.knockbackProfile)
                .criticalMultiplier(config.criticalMultiplier)
                .allowSprintCrits(config.allowSprintCrits)
                .sprintWindow(config.dynamicSprintWindow, config.sprintWindowDouble, config.sprintWindowMaxTicks)
                .build();
    }

    public BlockingConfig buildBlockingConfig() {
        return BlockingConfig.builder()
                .enabled(config.blockingEnabled)
                .damageReduction(config.blockingDamageReduction)
                .knockbackHorizontalMultiplier(config.blockingKnockbackHorizontal)
                .knockbackVerticalMultiplier(config.blockingKnockbackVertical)
                .showDamageMessages(true)
                .showBlockEffects(true)
                .build();
    }

    // ===========================
    // GETTERS
    // ===========================

    public String getDisplayName() { return config.displayName; }
    public String getDescription() { return config.description; }
    public KnockbackProfile getKnockbackProfile() { return config.knockbackProfile; }
    public double getMinReach() { return config.minReach; }
    public double getMaxReach() { return config.maxReach; }
    public int getInvulnerabilityTicks() { return config.invulnerabilityTicks; }
    public float getCriticalMultiplier() { return config.criticalMultiplier; }
    public boolean isAllowSprintCrits() { return config.allowSprintCrits; }
    public boolean isBlockingEnabled() { return config.blockingEnabled; }
    public double getBlockingDamageReduction() { return config.blockingDamageReduction; }
    public double getBlockingKnockbackHorizontalMultiplier() { return config.blockingKnockbackHorizontal; }
    public double getBlockingKnockbackVerticalMultiplier() { return config.blockingKnockbackVertical; }
    public boolean isSprintWindowDouble() { return config.sprintWindowDouble; }
    public int getSprintWindowMaxTicks() { return config.sprintWindowMaxTicks; }

    public String getInvulnerabilityDescription() {
        return switch (config.invulnerabilityTicks) {
            case 0 -> "None (1.8 combo style)";
            case 5 -> "Balanced (5 ticks)";
            case 10 -> "Vanilla (10 ticks)";
            default -> config.invulnerabilityTicks + " ticks";
        };
    }

    public String getBlockingDescription() {
        if (!config.blockingEnabled) return "Disabled";
        return String.format("%.0f%% dmg reduction, %.0f%% KB reduction",
                config.blockingDamageReduction * 100,
                (1.0 - config.blockingKnockbackHorizontal) * 100);
    }

    public String getSprintWindowDescription() {
        if (config.dynamicSprintWindow) {
            String base = "Ping-based";
            if (config.sprintWindowDouble) base += " (2x)";
            return base + ", max " + config.sprintWindowMaxTicks + " ticks";
        } else {
            return config.sprintWindowMaxTicks + " ticks fixed";
        }
    }

    // ===========================
    // INTERNAL CONFIG CLASS
    // ===========================

    private static class ModeConfig {
        // Metadata
        String displayName;
        String description;

        // Combat settings
        KnockbackProfile knockbackProfile;
        double minReach;
        double maxReach;
        int invulnerabilityTicks;
        float criticalMultiplier;
        boolean allowSprintCrits;

        // Blocking settings
        boolean blockingEnabled;
        double blockingDamageReduction;
        double blockingKnockbackHorizontal;
        double blockingKnockbackVertical;

        // Sprint window settings
        boolean dynamicSprintWindow;  // true = dynamic (ping-based), false = fixed
        boolean sprintWindowDouble;
        int sprintWindowMaxTicks;

        // Damage replacement settings
        boolean damageReplacementEnabled;
        boolean knockbackOnReplacementEnabled;

        static Builder builder() {
            return new Builder();
        }

        static class Builder {
            private final ModeConfig config = new ModeConfig();

            Builder name(String name) {
                config.displayName = name;
                return this;
            }

            Builder description(String desc) {
                config.description = desc;
                return this;
            }

            Builder knockback(KnockbackProfile profile) {
                config.knockbackProfile = profile;
                return this;
            }

            Builder reach(double min, double max) {
                config.minReach = min;
                config.maxReach = max;
                return this;
            }

            Builder invulnerabilityTicks(int ticks) {
                config.invulnerabilityTicks = ticks;
                return this;
            }

            Builder criticalMultiplier(float multiplier) {
                config.criticalMultiplier = multiplier;
                return this;
            }

            Builder allowSprintCrits(boolean allow) {
                config.allowSprintCrits = allow;
                return this;
            }

            /**
             * Configure blocking settings.
             *
             * @param damageReduction 0.5 = 50% damage reduction
             * @param kbHorizontal 0.5 = 50% horizontal KB (50% reduction)
             * @param kbVertical 0.5 = 50% vertical KB (50% reduction)
             */
            Builder blocking(double damageReduction, double kbHorizontal, double kbVertical) {
                config.blockingEnabled = true;
                config.blockingDamageReduction = damageReduction;
                config.blockingKnockbackHorizontal = kbHorizontal;
                config.blockingKnockbackVertical = kbVertical;
                return this;
            }

            /**
             * Configure sprint window settings.
             *
             * @param dynamic true = ping-based window, false = fixed window
             * @param doublePing Whether to double the ping-based window (ignored if dynamic=false)
             * @param maxTicks Fixed window size, or max size if dynamic
             */
            Builder sprintWindow(boolean dynamic, boolean doublePing, int maxTicks) {
                config.dynamicSprintWindow = dynamic;
                config.sprintWindowDouble = doublePing;
                config.sprintWindowMaxTicks = maxTicks;
                return this;
            }

            /**
             * Configure damage replacement settings.
             *
             * @param enableReplacement true to allow stronger hits to override weaker damage
             * @param applyKnockback true to apply knockback on replacement hits (MMC style)
             */
            Builder damageReplacement(boolean enableReplacement, boolean applyKnockback) {
                config.damageReplacementEnabled = enableReplacement;
                config.knockbackOnReplacementEnabled = applyKnockback;
                return this;
            }

            ModeConfig build() {
                return config;
            }
        }
    }
}