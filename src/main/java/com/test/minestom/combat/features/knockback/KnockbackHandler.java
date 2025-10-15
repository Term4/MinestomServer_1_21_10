package com.test.minestom.combat.features.knockback;

import com.test.minestom.combat.features.blocking.BlockingFeature;
import com.test.minestom.combat.features.knockback.sync.KnockbackSyncHandler;
import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.server.tag.Tag;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static com.test.minestom.config.combat.CombatConstants.*;

/**
 * Core knockback handler for 1.8-style PvP knockback calculations.
 * STANDARDIZED VERSION with full knockback calculation logic
 */
public class KnockbackHandler extends InitializableSystem { // ✅ EXTENDS BASE CLASS

    private static KnockbackHandler instance;

    private static final LogUtil.SystemLogger log = LogUtil.system("KnockbackHandler");

    public enum KnockbackType {
        ATTACK, DAMAGE, SWEEPING, EXPLOSION, PROJECTILE
    }

    // Core configuration
    private KnockbackProfile currentProfile;
    private boolean knockbackSyncEnabled = false;

    // Custom overrides
    private Double customAirHorizontalMultiplier = null;
    private Double customAirVerticalMultiplier = null;
    private Double customLookWeight = null;

    // Player data tracking
    private final Map<UUID, PlayerKnockbackData> playerDataMap = new ConcurrentHashMap<>();
    private final Set<UUID> knockbackThisTick = ConcurrentHashMap.newKeySet();

    // ✅ REFACTORED: Using constants
    private static final Tag<Long> LAST_GROUND_TIME = Tag.Long("last_ground_time");
    private static final Tag<Boolean> KB_GROUNDED = Tag.Boolean("kb_grounded").defaultValue(true);

    private KnockbackHandler() {}

    // ===========================
    // INITIALIZATION (STANDARDIZED!)
    // ===========================

    public static KnockbackHandler initialize(KnockbackProfile profile) {
        if (instance != null && instance.initialized) {
            LogUtil.logAlreadyInitialized("KnockbackHandler");
            return instance;
        }

        if (instance == null) {
            instance = new KnockbackHandler();
        }

        instance.currentProfile = profile;
        instance.registerEventHandlers();
        instance.markInitialized();

        log.debug("Initialized with profile: {}", profile.name());

        return instance;
    }

    private void registerEventHandlers() {
        MinestomVelocityFix.initialize();

        var eventHandler = MinecraftServer.getGlobalEventHandler();

        eventHandler.addListener(PlayerTickEvent.class, event -> {
            trackGroundState(event.getPlayer());
            if (knockbackSyncEnabled) {
                KnockbackSyncHandler.getInstance().updatePlayerState(event.getPlayer());
            }
        });

        eventHandler.addListener(PlayerDisconnectEvent.class, event -> {
            removePlayerData(event.getPlayer());
            if (knockbackSyncEnabled) {
                KnockbackSyncHandler.getInstance().removePlayer(event.getPlayer());
            }
        });

        eventHandler.addListener(ServerTickMonitorEvent.class, event -> {
            knockbackThisTick.clear();
        });

        if (knockbackSyncEnabled) {
            KnockbackSyncHandler.getInstance().initialize();
        }
    }

    public static KnockbackHandler getInstance() {
        if (instance == null || !instance.initialized) {
            throw new IllegalStateException("KnockbackHandler not initialized!");
        }
        return instance;
    }

    // ===========================
    // KNOCKBACK APPLICATION (FULL LOGIC!)
    // ===========================

    public void applyKnockback(LivingEntity victim, Entity attacker, KnockbackType type, boolean wasSprinting) {
        requireInitialized();

        // Prevent double knockback in same tick
        if (!knockbackThisTick.add(victim.getUuid())) {
            return;
        }

        // Update combat state
        if (victim instanceof Player player) {
            PlayerKnockbackData data = getOrCreatePlayerData(player);
            data.lastCombatTime = System.currentTimeMillis();
        }

        // Calculate knockback components
        Vec knockbackDirection = calculateKnockbackDirection(victim, attacker);
        KnockbackStrength strength = calculateKnockbackStrength(victim, attacker, type, wasSprinting);
        KnockbackStrength modifiedStrength = applyModifiers(victim, strength);

        // Convert to velocity
        Vec newVelocity = calculateFinalVelocity(victim, knockbackDirection, modifiedStrength, type);

        // Apply sync compensation if enabled
        if (victim instanceof Player player && knockbackSyncEnabled) {
            newVelocity = KnockbackSyncHandler.getInstance()
                    .compensateKnockback(player, newVelocity, attacker, player.isOnGround());
        }

        // Apply the velocity
        victim.setVelocity(newVelocity);

        // CRITICAL: Send velocity packet to client!
        if (victim instanceof Player player) {
            EntityVelocityPacket velocityPacket = new EntityVelocityPacket(
                    player.getEntityId(),
                    newVelocity  // Just pass the Vec directly - packet handles conversion
            );
            player.sendPacket(velocityPacket);
        }

        // Track knockback application
        if (victim instanceof Player player) {
            PlayerKnockbackData data = getPlayerData(player);
            if (data != null) {
                data.lastKnockback = newVelocity;
                data.lastKnockbackTime = System.currentTimeMillis();
            }
        }
    }

    /**
     * Calculate knockback direction from victim to attacker position.
     * ✅ REFACTORED: Using MIN_KNOCKBACK_DISTANCE constant
     */
    private Vec calculateKnockbackDirection(LivingEntity victim, Entity attacker) {
        double dx = victim.getPosition().x() - attacker.getPosition().x();
        double dz = victim.getPosition().z() - attacker.getPosition().z();

        double distance = Math.sqrt(dx * dx + dz * dz);

        // ✅ REFACTORED: Using constant instead of magic number
        if (distance < MIN_KNOCKBACK_DISTANCE) {
            dx = Math.random() * 0.02 - 0.01;
            dz = Math.random() * 0.02 - 0.01;
            distance = Math.sqrt(dx * dx + dz * dz);
        }

        dx /= distance;
        dz /= distance;

        // Apply look weight if configured
        double lookWeight = getLookWeight();
        if (lookWeight > 0 && attacker instanceof Player) {
            double yaw = Math.toRadians(attacker.getPosition().yaw());
            double lookX = -Math.sin(yaw);
            double lookZ = Math.cos(yaw);

            dx = dx * (1 - lookWeight) + lookX * lookWeight;
            dz = dz * (1 - lookWeight) + lookZ * lookWeight;

            double finalDistance = Math.sqrt(dx * dx + dz * dz);
            if (finalDistance > MIN_KNOCKBACK_DISTANCE) {
                dx /= finalDistance;
                dz /= finalDistance;
            }
        }

        return new Vec(dx, 0, dz);
    }

    private KnockbackStrength calculateKnockbackStrength(LivingEntity victim,
                                                         Entity attacker,
                                                         KnockbackType type,
                                                         boolean wasSprinting) {
        KnockbackSettings settings = currentProfile.getSettings();
        double horizontal = settings.horizontal();
        double vertical = settings.vertical();

        // ✅ USE CAPTURED SPRINT STATE instead of checking current state
        if (attacker instanceof Player player &&
                wasSprinting &&  // ← Use passed-in value, not player.isSprinting()!
                (type == KnockbackType.ATTACK || type == KnockbackType.DAMAGE)) {

            horizontal += settings.extraHorizontal();
            vertical += settings.extraVertical();
            player.setSprinting(false);
            log.debug("Sprint bonus applied for: " + player.getUsername());
        }

        // Apply sweeping reduction
        if (type == KnockbackType.SWEEPING) {
            horizontal *= 0.5;
            vertical *= 0.5;
        }

        return new KnockbackStrength(horizontal, vertical);
    }

    /**
     * Apply modifiers to knockback strength.
     * ✅ REFACTORED: Using FALLING_VELOCITY_THRESHOLD and MIN_FALLING_KNOCKBACK constants
     */
    private KnockbackStrength applyModifiers(LivingEntity victim, KnockbackStrength base) {
        double horizontal = base.horizontal;
        double vertical = base.vertical;

        Vec velocity = victim.getVelocity();
        boolean isInAir = !victim.isOnGround();

        // ✅ REFACTORED: Using constant for falling detection
        boolean isFalling = isInAir && velocity.y() < FALLING_VELOCITY_THRESHOLD;

        // Apply air multipliers
        if (isInAir) {
            horizontal *= getAirHorizontalMultiplier();
            vertical *= getAirVerticalMultiplier();
        }

        // ✅ REFACTORED: Using constant for 1.8 no-falling knockback
        if (isFalling) {
            vertical = Math.max(Math.abs(vertical), MIN_FALLING_KNOCKBACK);
        }

        // Apply knockback resistance
        double kbResistance = victim.getAttributeValue(Attribute.KNOCKBACK_RESISTANCE);
        horizontal *= (1 - kbResistance);
        vertical *= (1 - kbResistance);

        // Apply blocking reduction
        if (victim instanceof Player player) {
            try {
                BlockingFeature blocking = BlockingFeature.getInstance();
                if (blocking.isBlocking(player) && blocking.isEnabled()) {
                    double hMultiplier = blocking.getConfig().getKnockbackHorizontalMultiplier();
                    double vMultiplier = blocking.getConfig().getKnockbackVerticalMultiplier();

                    horizontal *= hMultiplier;
                    vertical *= vMultiplier;

                    log.debug("{} blocked knockback (h: {:.0f}%, v: {:.0f}%)",
                            player.getUsername(),
                            (1-hMultiplier)*100,
                            (1-vMultiplier)*100);
                }
            } catch (IllegalStateException e) {
                // BlockingFeature not initialized yet
            }
        }

        return new KnockbackStrength(horizontal, vertical);
    }

    private Vec calculateFinalVelocity(LivingEntity victim, Vec direction, KnockbackStrength strength,
                                       KnockbackType type) {
        double tps = ServerFlag.SERVER_TICKS_PER_SECOND;
        double horizontal = strength.horizontal / tps;
        double vertical = strength.vertical / tps;

        Vec oldVelocity = victim.getVelocity();

        // Handle ground state velocity correction
        if (victim.isOnGround()) {
            Vec minestomVel = victim.getVelocity();
            if (minestomVel.y() > 0.1) {
                oldVelocity = oldVelocity.withY(minestomVel.y());
            } else {
                oldVelocity = oldVelocity.withY(Math.max(oldVelocity.y(), 0));
            }
        }

        // Calculate final vertical component
        double finalVertical = calculateVerticalComponent(victim, oldVelocity, vertical, tps);

        // 1.8 legacy calculation
        return new Vec(
                oldVelocity.x() / 2.0 + direction.x() * horizontal * tps,
                finalVertical,
                oldVelocity.z() / 2.0 + direction.z() * horizontal * tps
        );
    }

    /**
     * Calculate final vertical component of knockback.
     * ✅ REFACTORED: Using MIN_FALLING_KNOCKBACK constant
     */
    private double calculateVerticalComponent(LivingEntity victim, Vec oldVelocity,
                                              double vertical, double tps) {
        boolean isInAir = !victim.isOnGround();
        boolean isFalling = isInAir && oldVelocity.y() <= 0.0;

        if (victim.isOnGround()) {
            return oldVelocity.y() / 2.0 + vertical * tps;
        }

        // ✅ REFACTORED: Using constant for no-falling KB
        if (isFalling) {
            return Math.max(vertical * tps, MIN_FALLING_KNOCKBACK);
        }

        return oldVelocity.y() / 2.0 + vertical * tps;
    }

    /**
     * Track ground state for knockback calculations.
     * ✅ REFACTORED: Using GROUND_STATE_DELAY_MS constant
     */
    private void trackGroundState(Player player) {
        long now = System.currentTimeMillis();

        if (player.isOnGround()) {
            player.setTag(LAST_GROUND_TIME, now);
            player.setTag(KB_GROUNDED, true);
        } else {
            Long lastGround = player.getTag(LAST_GROUND_TIME);
            // ✅ REFACTORED: Using constant for delay
            if (lastGround != null && (now - lastGround) > GROUND_STATE_DELAY_MS) {
                player.setTag(KB_GROUNDED, false);
            }
        }
    }

    // ===========================
    // CONFIGURATION
    // ===========================

    public void setProfile(KnockbackProfile profile) {
        requireInitialized();
        this.currentProfile = profile;
        this.knockbackSyncEnabled = profile.isKnockbackSyncSupported() && knockbackSyncEnabled;
        log.debug("Profile set to: {}", profile.name());
    }

    public KnockbackProfile getCurrentProfile() {
        requireInitialized();
        return currentProfile;
    }

    public void setKnockbackSyncEnabled(boolean enabled) {
        requireInitialized();
        if (enabled && !currentProfile.isKnockbackSyncSupported()) {
            log.warn("Cannot enable sync for profile: {}", currentProfile.name());
            return;
        }

        this.knockbackSyncEnabled = enabled;

        if (enabled) {
            KnockbackSyncHandler.getInstance().initialize();
            KnockbackSyncHandler.getInstance().setEnabled(true);
            log.debug("Knockback sync enabled");
        } else {
            KnockbackSyncHandler.getInstance().setEnabled(false);
            log.debug("Knockback sync disabled");
        }
    }

    public boolean isKnockbackSyncEnabled() {
        return knockbackSyncEnabled && currentProfile.isKnockbackSyncSupported();
    }

    public void setCustomAirMultipliers(double horizontal, double vertical) {
        requireInitialized();
        this.customAirHorizontalMultiplier = horizontal;
        this.customAirVerticalMultiplier = vertical;
    }

    public void resetAirMultipliers() {
        requireInitialized();
        this.customAirHorizontalMultiplier = null;
        this.customAirVerticalMultiplier = null;
    }

    public boolean hasCustomAirMultipliers() {
        return customAirHorizontalMultiplier != null || customAirVerticalMultiplier != null;
    }

    public double getAirHorizontalMultiplier() {
        return customAirHorizontalMultiplier != null ?
                customAirHorizontalMultiplier : currentProfile.getAirHorizontalMultiplier();
    }

    public double getAirVerticalMultiplier() {
        return customAirVerticalMultiplier != null ?
                customAirVerticalMultiplier : currentProfile.getAirVerticalMultiplier();
    }

    public double getLookWeight() {
        return customLookWeight != null ?
                customLookWeight : currentProfile.getLookWeight();
    }

    public int getTrackedPlayers() {
        return playerDataMap.size();
    }

    // ===========================
    // PLAYER DATA
    // ===========================

    public PlayerKnockbackData getOrCreatePlayerData(Player player) {
        return playerDataMap.computeIfAbsent(player.getUuid(), PlayerKnockbackData::new);
    }

    public PlayerKnockbackData getPlayerData(Player player) {
        return playerDataMap.get(player.getUuid());
    }

    public void removePlayerData(Player player) {
        UUID uuid = player.getUuid();

        // Remove from maps
        PlayerKnockbackData data = playerDataMap.remove(uuid);
        if (data != null) {
            // Clear any references inside the data
            data.lastKnockback = Vec.ZERO;
        }

        knockbackThisTick.remove(uuid);

        // Remove all tags
        player.removeTag(LAST_GROUND_TIME);
        player.removeTag(KB_GROUNDED);

        log.debug("Cleaned up knockback data for: {}", player.getUsername());
    }

    public void cleanup(Player player) {
        removePlayerData(player);
    }

    public void shutdown() {
        log.debug("Shutting down KnockbackHandler");

        // Cleanup all players
        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            removePlayerData(player);
        }

        // Clear data
        playerDataMap.clear();
        knockbackThisTick.clear();

        log.debug("KnockbackHandler shutdown complete");
    }

    // ===========================
    // INNER CLASSES
    // ===========================

    public static class PlayerKnockbackData {
        public final UUID uuid;
        public Vec lastKnockback = Vec.ZERO;
        public long lastKnockbackTime = 0;
        public long lastCombatTime = 0;
        public double lastPing = 0;

        public PlayerKnockbackData(UUID uuid) {
            this.uuid = uuid;
        }

        /**
         * Check if player is in combat.
         * ✅ REFACTORED: Using COMBAT_TIMEOUT_MS constant
         */
        public boolean isInCombat() {
            return System.currentTimeMillis() - lastCombatTime < COMBAT_TIMEOUT_MS;
        }
    }

    private static class KnockbackStrength {
        public final double horizontal;
        public final double vertical;

        public KnockbackStrength(double horizontal, double vertical) {
            this.horizontal = horizontal;
            this.vertical = vertical;
        }
    }

    public static class KnockbackSettings {
        private final double horizontal;
        private final double vertical;
        private final double verticalLimit;
        private final double extraHorizontal;
        private final double extraVertical;

        public KnockbackSettings(double horizontal, double vertical, double verticalLimit,
                                 double extraHorizontal, double extraVertical) {
            this.horizontal = horizontal;
            this.vertical = vertical;
            this.verticalLimit = verticalLimit;
            this.extraHorizontal = extraHorizontal;
            this.extraVertical = extraVertical;
        }

        public double horizontal() { return horizontal; }
        public double vertical() { return vertical; }
        public double verticalLimit() { return verticalLimit; }
        public double extraHorizontal() { return extraHorizontal; }
        public double extraVertical() { return extraVertical; }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private double horizontal = 0.4;
            private double vertical = 0.4;
            private double verticalLimit = 0.5;
            private double extraHorizontal = 0.5;
            private double extraVertical = 0.1;

            public Builder horizontal(double horizontal) {
                this.horizontal = horizontal;
                return this;
            }

            public Builder vertical(double vertical) {
                this.vertical = vertical;
                return this;
            }

            public Builder verticalLimit(double verticalLimit) {
                this.verticalLimit = verticalLimit;
                return this;
            }

            public Builder extraHorizontal(double extraHorizontal) {
                this.extraHorizontal = extraHorizontal;
                return this;
            }

            public Builder extraVertical(double extraVertical) {
                this.extraVertical = extraVertical;
                return this;
            }

            public KnockbackSettings build() {
                return new KnockbackSettings(horizontal, vertical, verticalLimit,
                        extraHorizontal, extraVertical);
            }
        }
    }
}