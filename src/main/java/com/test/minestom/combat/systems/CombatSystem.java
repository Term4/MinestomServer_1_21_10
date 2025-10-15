package com.test.minestom.combat.systems;

import com.test.minestom.combat.features.knockback.KnockbackHandler;
import com.test.minestom.compat.legacymechanics.LegacySneak;
import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import com.test.minestom.config.combat.CombatConfig;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.test.minestom.config.combat.CombatConstants.*;

/**
 * Combat system handling player attacks with 1.8-style mechanics.
 *
 * Features:
 * - Reach validation with 1.8.9 eye position and hitbox expansion
 * - Critical hit detection using fall distance
 * - Sprint bonus with packet ordering compensation
 * - No attacker-side cooldown (unlimited attack speed)
 *
 * Note: Uses client-side hit detection (attack packets) with server-side validation.
 * Victim invulnerability is handled by DamageSystem.
 */
public class CombatSystem extends InitializableSystem {
    private static CombatSystem instance;
    private static final LogUtil.SystemLogger log = LogUtil.system("CombatSystem");

    private final CombatConfig config;
    private final Map<UUID, SprintStateBuffer> sprintBuffers = new ConcurrentHashMap<>();
    private Task sprintTrackingTask;

    private CombatSystem(CombatConfig config) {
        this.config = config;
    }

    // ===========================
    // INITIALIZATION
    // ===========================

    public static CombatSystem initialize(CombatConfig config) {
        if (instance != null && instance.isInitialized()) {
            LogUtil.logAlreadyInitialized("CombatSystem");
            return instance;
        }

        instance = new CombatSystem(config);
        instance.registerListeners();
        instance.startSprintTracking();
        instance.markInitialized();

        LogUtil.logInit("CombatSystem");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        handler.addListener(PlayerSpawnEvent.class, event -> {
            removeAttackCooldown(event.getPlayer());
        });

        handler.addListener(EntityAttackEvent.class, this::handleAttack);
    }

    // ===========================
    // ATTACK HANDLING
    // ===========================

    private void handleAttack(EntityAttackEvent event) {
        if (!(event.getEntity() instanceof Player attacker)) return;
        if (!(event.getTarget() instanceof LivingEntity victim)) return;

        // Validate reach using 1.8-style hitbox expansion
        if (!isReachValid(attacker, victim)) return;

        // Calculate damage
        AttackResult result = calculateAttack(attacker);

        // Apply damage
        Damage damage = new Damage(
                DamageType.PLAYER_ATTACK,
                attacker,
                attacker,
                attacker.getPosition(),
                result.damage
        );

        if (!victim.damage(damage)) {
            return; // Damage was cancelled or victim is invulnerable
        }

        // Apply knockback if allowed
        if (shouldApplyKnockback(victim)) {
            KnockbackHandler.getInstance().applyKnockback(
                    victim,
                    attacker,
                    KnockbackHandler.KnockbackType.ATTACK,
                    result.hadSprintBonus
            );
        }

        // Debug logging
        logAttack(attacker, victim, result);
    }

    /**
     * Validates reach using 1.8-style hitbox expansion.
     * Returns true if the attack is within valid range.
     */
    private boolean isReachValid(Player attacker, LivingEntity victim) {
        Pos legacyEye = LegacySneak.getInstance().getLegacyEyePosition(attacker);
        double distance = getHitboxDistance(legacyEye, victim);

        if (distance > config.getMaxReach()) {
            log.warn("{} attacked from too far: {:.2f} blocks (hitbox-based)",
                    attacker.getUsername(), distance);
            return false;
        }
        return true;
    }

    /**
     * Calculate damage and combat modifiers for this attack.
     */
    private AttackResult calculateAttack(Player attacker) {
        float baseDamage = calculateBaseDamage(attacker);
        boolean isCritical = isCriticalHit(attacker);
        boolean hadSprintBonus = attacker.isSprinting() || wasRecentlySprinting(attacker);

        float finalDamage = isCritical
                ? baseDamage * config.getCriticalMultiplier()
                : baseDamage;

        return new AttackResult(finalDamage, isCritical, hadSprintBonus);
    }

    private boolean shouldApplyKnockback(LivingEntity victim) {
        DamageSystem damageSystem = DamageSystem.getInstance();
        return damageSystem.shouldApplyKnockback(victim);
    }

    private void logAttack(Player attacker, LivingEntity victim, AttackResult result) {
        Pos legacyEye = LegacySneak.getInstance().getLegacyEyePosition(attacker);
        double distance = getHitboxDistance(legacyEye, victim);

        log.debug("{} attacked {} for {:.2f} damage{} at {:.2f} blocks{}",
                attacker.getUsername(),
                getEntityName(victim),
                result.damage,
                result.wasCritical ? " (CRIT)" : "",
                distance,
                result.hadSprintBonus ? " +SPRINT" : "");
    }

    // ===========================
    // REACH CALCULATION (1.8 HITBOX EXPANSION)
    // ===========================

    /**
     * Calculate distance from eye to nearest point on victim's expanded hitbox.
     * This matches 1.8.9 behavior where the victim's bounding box is expanded
     * by 0.1 blocks on all sides for hit detection.
     */
    private double getHitboxDistance(Pos attackerEye, LivingEntity victim) {
        Pos victimPos = victim.getPosition();

        // 1.8 player hitbox: 0.6 width, 1.8 height
        // Expanded by 0.1 on all sides for hit detection
        double halfWidth = (0.6 / 2.0) + HITBOX_EXPANSION;  // 0.3 + 0.1 = 0.4
        double height = 1.8 + (HITBOX_EXPANSION * 2);        // 1.8 + 0.2 = 2.0

        // Find nearest point on the expanded box
        double nearestX = clamp(attackerEye.x(),
                victimPos.x() - halfWidth,
                victimPos.x() + halfWidth);
        double nearestY = clamp(attackerEye.y(),
                victimPos.y(),
                victimPos.y() + height);
        double nearestZ = clamp(attackerEye.z(),
                victimPos.z() - halfWidth,
                victimPos.z() + halfWidth);

        // Distance from eye to nearest point on hitbox
        double dx = attackerEye.x() - nearestX;
        double dy = attackerEye.y() - nearestY;
        double dz = attackerEye.z() - nearestZ;

        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // ===========================
    // DAMAGE CALCULATION
    // ===========================

    private float calculateBaseDamage(Player attacker) {
        ItemStack weapon = attacker.getItemInMainHand();
        if (weapon.isAir()) return DAMAGE_FIST;

        Material material = weapon.material();

        // Swords
        if (material == Material.WOODEN_SWORD) return DAMAGE_WOODEN_SWORD;
        if (material == Material.STONE_SWORD) return DAMAGE_STONE_SWORD;
        if (material == Material.IRON_SWORD) return DAMAGE_IRON_SWORD;
        if (material == Material.GOLDEN_SWORD) return DAMAGE_GOLDEN_SWORD;
        if (material == Material.DIAMOND_SWORD) return DAMAGE_DIAMOND_SWORD;
        if (material == Material.NETHERITE_SWORD) return DAMAGE_NETHERITE_SWORD;

        // Axes
        if (material == Material.WOODEN_AXE) return DAMAGE_WOODEN_AXE;
        if (material == Material.STONE_AXE) return DAMAGE_STONE_AXE;
        if (material == Material.IRON_AXE) return DAMAGE_IRON_AXE;
        if (material == Material.GOLDEN_AXE) return DAMAGE_GOLDEN_AXE;
        if (material == Material.DIAMOND_AXE) return DAMAGE_DIAMOND_AXE;
        if (material == Material.NETHERITE_AXE) return DAMAGE_NETHERITE_AXE;

        // Pickaxes
        if (material == Material.WOODEN_PICKAXE) return DAMAGE_WOODEN_PICKAXE;
        if (material == Material.STONE_PICKAXE) return DAMAGE_STONE_PICKAXE;
        if (material == Material.IRON_PICKAXE) return DAMAGE_IRON_PICKAXE;
        if (material == Material.GOLDEN_PICKAXE) return DAMAGE_GOLDEN_PICKAXE;
        if (material == Material.DIAMOND_PICKAXE) return DAMAGE_DIAMOND_PICKAXE;
        if (material == Material.NETHERITE_PICKAXE) return DAMAGE_NETHERITE_PICKAXE;

        // Shovels
        if (material == Material.WOODEN_SHOVEL) return DAMAGE_WOODEN_SHOVEL;
        if (material == Material.STONE_SHOVEL) return DAMAGE_STONE_SHOVEL;
        if (material == Material.IRON_SHOVEL) return DAMAGE_IRON_SHOVEL;
        if (material == Material.GOLDEN_SHOVEL) return DAMAGE_GOLDEN_SHOVEL;
        if (material == Material.DIAMOND_SHOVEL) return DAMAGE_DIAMOND_SHOVEL;
        if (material == Material.NETHERITE_SHOVEL) return DAMAGE_NETHERITE_SHOVEL;

        return DAMAGE_FIST;
    }

    // ===========================
    // CRITICAL HIT DETECTION
    // ===========================

    private boolean isCriticalHit(Player attacker) {
        if (attacker.isOnGround()) return false;

        // Check sprint requirement based on config
        if (!config.isAllowSprintCrits() && attacker.isSprinting()) {
            return false;
        }

        // Use fall distance to detect actual falling (not just "in air")
        double fallDistance = getFallDistance(attacker);
        return fallDistance > 0;
    }

    private double getFallDistance(Player player) {
        try {
            return DamageSystem.getInstance().getFallDistance(player);
        } catch (IllegalStateException e) {
            return 0.0; // DamageSystem not initialized
        }
    }

    // ===========================
    // SPRINT BONUS DETECTION
    // ===========================

    private void startSprintTracking() {
        sprintTrackingTask = MinecraftServer.getSchedulerManager()
                .buildTask(() -> {
                    for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                        SprintStateBuffer buffer = sprintBuffers.computeIfAbsent(
                                player.getUuid(),
                                k -> new SprintStateBuffer()
                        );
                        buffer.recordState(player.isSprinting());
                    }
                })
                .repeat(TaskSchedule.tick(1))
                .schedule();
    }

    private boolean wasRecentlySprinting(Player player) {
        SprintStateBuffer buffer = sprintBuffers.get(player.getUuid());
        if (buffer == null) return player.isSprinting();

        int windowTicks = calculateSprintWindowTicks(player);
        return buffer.wasSprintingInLastTicks(windowTicks);
    }

    private int calculateSprintWindowTicks(Player player) {
        int windowTicks;

        if (config.isDynamicSprintWindow()) {
            // Dynamic: scales with player's ping (one-way latency)
            long rttMs = player.getLatency();
            long oneWayLatency = rttMs / 2;

            windowTicks = (int) Math.ceil(
                    (double) (oneWayLatency * ServerFlag.SERVER_TICKS_PER_SECOND) / 1000
            );

            if (config.isSprintWindowDouble()) {
                windowTicks *= 2;
            }
        } else {
            // Fixed: use configured value
            windowTicks = config.getSprintWindowMaxTicks();
        }

        // Enforce limits
        windowTicks = Math.min(windowTicks, config.getSprintWindowMaxTicks());
        windowTicks = Math.max(windowTicks, 1);

        return windowTicks;
    }

    // ===========================
    // UTILITY
    // ===========================

    private String getEntityName(Entity entity) {
        if (entity instanceof Player player) {
            return player.getUsername();
        }
        return entity.getClass().getSimpleName();
    }

    private void removeAttackCooldown(Player player) {
        player.getAttribute(Attribute.ATTACK_SPEED).setBaseValue(1024.0);
    }

    // ===========================
    // INNER CLASSES
    // ===========================

    /**
     * Result of an attack calculation.
     */
    private record AttackResult(
            float damage,
            boolean wasCritical,
            boolean hadSprintBonus
    ) {}

    /**
     * Thread-safe ring buffer tracking recent sprint states.
     * Compensates for packet ordering issues by checking last N ticks.
     */
    private static class SprintStateBuffer {
        private static final int BUFFER_SIZE = SPRINTWINDOW_TRACKING_TICKS;
        private final boolean[] states = new boolean[BUFFER_SIZE];
        private volatile int index = 0;

        public synchronized void recordState(boolean sprinting) {
            states[index] = sprinting;
            index = (index + 1) % BUFFER_SIZE;
        }

        public synchronized boolean wasSprintingInLastTicks(int ticks) {
            ticks = Math.min(ticks, BUFFER_SIZE);
            for (int i = 0; i < ticks; i++) {
                int checkIndex = (index - 1 - i + BUFFER_SIZE) % BUFFER_SIZE;
                if (states[checkIndex]) {
                    return true;
                }
            }
            return false;
        }
    }

    // ===========================
    // LIFECYCLE MANAGEMENT
    // ===========================

    public void cleanup(Player player) {
        sprintBuffers.remove(player.getUuid());
    }

    public void shutdown() {
        if (sprintTrackingTask != null) {
            sprintTrackingTask.cancel();
            sprintTrackingTask = null;
        }
        sprintBuffers.clear();
        log.info("Shutdown complete");
    }

    // ===========================
    // PUBLIC API
    // ===========================

    public static CombatSystem getInstance() {
        if (instance == null) {
            throw new IllegalStateException("CombatSystem not initialized!");
        }
        return instance;
    }

    public CombatConfig getConfig() {
        return config;
    }
}