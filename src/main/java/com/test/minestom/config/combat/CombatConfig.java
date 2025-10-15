package com.test.minestom.config.combat;

import com.test.minestom.combat.features.knockback.KnockbackProfile;

import static com.test.minestom.config.combat.CombatConstants.*;

/**
 * Configuration for combat system with VALIDATION.
 * All settings have sensible defaults and comprehensive validation.
 */
public class CombatConfig {
    // Combat settings
    private double minReach = STANDARD_REACH_DISTANCE;
    private double maxReach = CREATIVE_REACH_DISTANCE;
    private int attackCooldownTicks = STANDARD_ATTACK_COOLDOWN;
    private float criticalMultiplier = CRITICAL_HIT_MULTIPLIER;
    private KnockbackProfile knockbackProfile = KnockbackProfile.MINEMEN;

    // Critical hit settings
    private boolean allowSprintCrits = true;  // Default: allow (common in modern PvP)

    // Sprint bonus window configuration
    private boolean dynamicSprintWindow = true;  // true = ping-based, false = fixed
    private boolean sprintWindowDouble = false;
    private int sprintWindowMaxTicks = DEFAULT_SPRINT_WINDOW_MAX_TICKS;

    private CombatConfig() {}

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final CombatConfig config = new CombatConfig();

        /**
         * Set reach with validation.
         */
        public Builder reach(double min, double max) {
            if (min <= 0) {
                throw new IllegalArgumentException("Minimum reach must be positive: " + min);
            }
            if (min < MIN_REACH_DISTANCE) {
                throw new IllegalArgumentException(
                        "Minimum reach too low (min " + MIN_REACH_DISTANCE + "): " + min);
            }
            if (min > MAX_REACH_VALIDATION) {
                throw new IllegalArgumentException(
                        "Minimum reach too high (max " + MAX_REACH_VALIDATION + "): " + min);
            }
            if (max <= 0) {
                throw new IllegalArgumentException("Maximum reach must be positive: " + max);
            }
            if (max > MAX_REACH_VALIDATION) {
                throw new IllegalArgumentException(
                        "Maximum reach too high (max " + MAX_REACH_VALIDATION + "): " + max);
            }
            if (min > max) {
                throw new IllegalArgumentException(
                        "Minimum reach cannot exceed maximum reach: " + min + " > " + max);
            }

            config.minReach = min;
            config.maxReach = max;
            return this;
        }

        /**
         * Set attack cooldown with validation.
         */
        public Builder attackCooldownTicks(int ticks) {
            if (ticks < 0) {
                throw new IllegalArgumentException("Attack cooldown cannot be negative: " + ticks);
            }
            if (ticks > MAX_ATTACK_COOLDOWN_TICKS) {
                throw new IllegalArgumentException(
                        "Attack cooldown too high (max " + MAX_ATTACK_COOLDOWN_TICKS + "): " + ticks);
            }

            config.attackCooldownTicks = ticks;
            return this;
        }

        /**
         * Set critical multiplier with validation.
         */
        public Builder criticalMultiplier(float multiplier) {
            if (multiplier < MIN_CRITICAL_MULTIPLIER) {
                throw new IllegalArgumentException(
                        "Critical multiplier must be at least " + MIN_CRITICAL_MULTIPLIER + ": " + multiplier);
            }
            if (multiplier > MAX_CRITICAL_MULTIPLIER) {
                throw new IllegalArgumentException(
                        "Critical multiplier too high (max " + MAX_CRITICAL_MULTIPLIER + "): " + multiplier);
            }

            config.criticalMultiplier = multiplier;
            return this;
        }

        public Builder knockback(KnockbackProfile profile) {
            if (profile == null) {
                throw new IllegalArgumentException(
                        "Knockback profile cannot be null - use KnockbackProfile.VANILLA for default");
            }

            config.knockbackProfile = profile;
            return this;
        }

        /**
         * Configure whether critical hits can happen while sprinting.
         *
         * @param allow true = allow sprint crits (non-vanilla, common in PvP servers)
         *              false = vanilla 1.8 behavior (sprint prevents crits)
         */
        public Builder allowSprintCrits(boolean allow) {
            config.allowSprintCrits = allow;
            return this;
        }

        /**
         * Configure sprint bonus window settings.
         * Compensates for packet ordering issues with high ping players.
         *
         * @param dynamic true = window scales with player ping, false = fixed window for all
         * @param doublePing Whether to double the ping-based window (ignored if dynamic=false)
         * @param maxTicks Fixed window size (if dynamic=false) or maximum size (if dynamic=true)
         */
        public Builder sprintWindow(boolean dynamic, boolean doublePing, int maxTicks) {
            if (maxTicks < 1) {
                throw new IllegalArgumentException("Sprint window max ticks must be at least 1: " + maxTicks);
            }
            if (maxTicks > 20) {
                throw new IllegalArgumentException(
                        "Sprint window max ticks too high (max 20 = 1 second): " + maxTicks);
            }

            config.dynamicSprintWindow = dynamic;
            config.sprintWindowDouble = doublePing;
            config.sprintWindowMaxTicks = maxTicks;
            return this;
        }

        public CombatConfig build() {
            return config;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Getters
    // ═══════════════════════════════════════════════════════════════════

    public double getMinReach() { return minReach; }
    public double getMaxReach() { return maxReach; }
    public int getAttackCooldownTicks() { return attackCooldownTicks; }
    public float getCriticalMultiplier() { return criticalMultiplier; }
    public KnockbackProfile getKnockbackProfile() { return knockbackProfile; }

    // Critical hit settings
    public boolean isAllowSprintCrits() { return allowSprintCrits; }

    // Sprint window settings
    public boolean isDynamicSprintWindow() { return dynamicSprintWindow; }
    public boolean isSprintWindowDouble() { return sprintWindowDouble; }
    public int getSprintWindowMaxTicks() { return sprintWindowMaxTicks; }
}