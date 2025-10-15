package com.test.minestom.combat.systems;

import com.test.minestom.combat.features.blocking.BlockingFeature;
import com.test.minestom.config.blocking.BlockingPreferences;
import com.test.minestom.config.gameplay.DamageConfig;
import com.test.minestom.util.InitializableSystem;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import com.test.minestom.util.LogUtil;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static com.test.minestom.config.combat.CombatConstants.DEFAULT_FIRE_DAMAGE_MULTIPLIER;
import static com.test.minestom.config.combat.CombatConstants.SAFE_FALL_DISTANCE;

/**
 * Unified damage system handling environmental damage and invulnerability.
 * ✅ REFACTORED: Standardized logging with LogUtil
 */
public class DamageSystem extends InitializableSystem {
    private static DamageSystem instance;

    // ✅ REFACTORED: Create system-specific logger
    private static final LogUtil.SystemLogger log = LogUtil.system("DamageSystem");

    private final DamageConfig config;
    private static final Tag<Double> FALL_DISTANCE = Tag.Double("fall_distance").defaultValue(0.0);
    private static final Tag<Boolean> WAS_ON_GROUND = Tag.Boolean("was_on_ground").defaultValue(true);
    private static final Tag<Double> LAST_Y_POS = Tag.Double("last_y_pos").defaultValue(0.0);
    private final Map<UUID, Long> lastDamageTick = new ConcurrentHashMap<>();
    private final Map<UUID, Float> lastDamageAmount = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> wasReplacement = new ConcurrentHashMap<>();
    private long currentTick = 0;

    private Task tickCounterTask;

    private Task cleanupTask;

    private DamageSystem(DamageConfig config) {
        this.config = config;
    }

    // ===========================
    // INITIALIZATION
    // ===========================

    public static DamageSystem initialize(DamageConfig config) {
        if (instance != null && instance.isInitialized()) { // ✅ USE INHERITED
            LogUtil.logAlreadyInitialized("DamageSystem");
            return instance;
        }

        instance = new DamageSystem(config);
        instance.registerListeners();
        instance.markInitialized(); // ✅ ADD THIS

        LogUtil.logInit("DamageSystem");
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        // ✅ Store task reference
        this.tickCounterTask = MinecraftServer.getSchedulerManager()
                .buildTask(() -> currentTick++)
                .repeat(TaskSchedule.tick(1))
                .schedule();

        handler.addListener(PlayerTickEvent.class, this::trackFallDamage);

        handler.addListener(EntityDamageEvent.class, event -> {
            if (event.getEntity() instanceof LivingEntity victim) {
                float damageAmount = event.getDamage().getAmount();

                if (!canTakeDamage(victim, damageAmount)) {
                    event.setCancelled(true);
                    return;
                }

                // NEW: Check if this is a replacement hit BEFORE setting invulnerable
                boolean isReplacement = wasReplacement.getOrDefault(victim.getUuid(), false);

                if (isReplacement) {
                    // For replacement hits: manually update health without animation
                    event.setCancelled(true);  // Cancel the event to prevent animation

                    // Manually apply the damage to health
                    float currentHealth = victim.getHealth();
                    float newHealth = Math.max(0, currentHealth - damageAmount);
                    victim.setHealth(newHealth);

                    // Update invulnerability tracking
                    lastDamageAmount.put(victim.getUuid(), damageAmount);

                    log.debug("{} took {} damage silently (replacement hit)",
                            getEntityName(victim), String.format("%.1f", damageAmount));
                    return;
                }

                // Normal hit - let it process naturally
                setInvulnerable(victim, damageAmount);
            }
        });

        handler.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            // Reset fall distance on any spawn (includes respawn after death)
            player.setTag(FALL_DISTANCE, 0.0);
            log.debug("Reset fall distance for {} on spawn", player.getUsername());
        });

        handler.addListener(PlayerDeathEvent.class, event -> {
            Player player = event.getPlayer();
            // Reset fall distance immediately on death
            player.setTag(FALL_DISTANCE, 0.0);
            log.debug("Reset fall distance for {} on death", player.getUsername());
        });

        startPeriodicCleanup();

        handler.addListener(EntityDamageEvent.class, this::modifyDamage);
    }

    // ===========================
    // INVULNERABILITY
    // ===========================

    public boolean canTakeDamage(LivingEntity entity, float incomingDamage) {
        Long lastDamage = lastDamageTick.get(entity.getUuid());
        if (lastDamage == null) {
            wasReplacement.put(entity.getUuid(), false);  // NOT a replacement
            return true;
        }

        long ticksSinceLastDamage = currentTick - lastDamage;
        boolean isInIFrames = ticksSinceLastDamage < config.getInvulnerabilityTicks();

        if (!isInIFrames) {
            wasReplacement.put(entity.getUuid(), false);  // NOT a replacement
            return true;
        }

        // Inside i-frame window
        if (config.isDamageReplacementEnabled()) {
            Float previousDamage = lastDamageAmount.get(entity.getUuid());
            if (previousDamage == null) {
                wasReplacement.put(entity.getUuid(), false);
                return false;
            }

            if (incomingDamage > previousDamage) {
                // REPLACEMENT HIT
                wasReplacement.put(entity.getUuid(), true);  // THIS IS A REPLACEMENT
                log.debug("{} damage replacement: {} -> {} ({}/{} ticks)",
                        getEntityName(entity),
                        String.format("%.1f", previousDamage),
                        String.format("%.1f", incomingDamage),
                        ticksSinceLastDamage,
                        config.getInvulnerabilityTicks());
                return true;
            } else {
                wasReplacement.put(entity.getUuid(), false);
                log.debug("{} damage rejected (weaker): {} <= {} ({}/{} ticks)",
                        getEntityName(entity),
                        String.format("%.1f", incomingDamage),
                        String.format("%.1f", previousDamage),
                        ticksSinceLastDamage,
                        config.getInvulnerabilityTicks());
                return false;
            }
        } else {
            wasReplacement.put(entity.getUuid(), false);
            log.debug("{} is invulnerable ({}/{} ticks)",
                    getEntityName(entity),
                    ticksSinceLastDamage,
                    config.getInvulnerabilityTicks());
            return false;
        }
    }

    private void setInvulnerable(LivingEntity entity, float damageAmount) {
        lastDamageTick.put(entity.getUuid(), currentTick);
        lastDamageAmount.put(entity.getUuid(), damageAmount);

        if (config.getInvulnerabilityTicks() > 0) {
            log.debug("{} now invulnerable for {} ticks (damage: {})",
                    getEntityName(entity),
                    config.getInvulnerabilityTicks(),
                    String.format("%.1f", damageAmount));
        }
    }

    public void cleanup(LivingEntity entity) {
        lastDamageTick.remove(entity.getUuid());
        lastDamageAmount.remove(entity.getUuid());
        wasReplacement.remove(entity.getUuid());  // ADD THIS
        if (entity instanceof Player player) {
            LogUtil.logCleanup("DamageSystem", player.getUsername());
        }
    }

    // ===========================
    // DAMAGE MODIFIERS
    // ===========================

    private void modifyDamage(EntityDamageEvent event) {
        var damageType = event.getDamage().getType();

        if (damageType.equals(DamageType.ON_FIRE) ||
                damageType.equals(DamageType.IN_FIRE) ||
                damageType.equals(DamageType.LAVA)) {
            modifyFireDamage(event);
        }

        if (event.getEntity() instanceof Player player) {
            applyBlockingReduction(player, event);
        }
    }

    private void modifyFireDamage(EntityDamageEvent event) {
        if (!config.isFireDamageEnabled()) {
            event.setCancelled(true);
            return;
        }

        if (config.getFireDamageMultiplier() != DEFAULT_FIRE_DAMAGE_MULTIPLIER) {
            float newDamage = event.getDamage().getAmount() * config.getFireDamageMultiplier();
            event.getDamage().setAmount(newDamage);
        }
    }

    private void applyBlockingReduction(Player player, EntityDamageEvent event) {
        try {
            BlockingFeature blocking = BlockingFeature.getInstance();

            if (blocking.isBlocking(player) && blocking.isEnabled()) {
                float originalDamage = event.getDamage().getAmount();
                double reduction = blocking.getDamageReduction();
                float reducedDamage = originalDamage * (float)(1.0 - reduction);

                event.getDamage().setAmount(reducedDamage);

                log.debug("{} blocked {:.2f} damage",
                        player.getUsername(),
                        originalDamage - reducedDamage);

                BlockingPreferences prefs = blocking.getPlayerPreferences(player);
                if (prefs != null && originalDamage > reducedDamage) {
                    if (prefs.playAnvilSoundOnSuccessfulBlock) {
                        player.playSound(
                                Sound.sound(SoundEvent.BLOCK_ANVIL_LAND, Sound.Source.PLAYER, 1.0f, 1.0f),
                                player.getPosition()
                        );
                        log.debug("Playing anvil sound for {}", player.getUsername());
                    }

                    if (prefs.showActionBarOnBlock && blocking.getConfig().isShowDamageMessages()) {
                        float blocked = originalDamage - reducedDamage;
                        player.sendActionBar(Component.text()
                                .append(Component.text("⛨ Blocked! ", NamedTextColor.GOLD))
                                .append(Component.text(String.format("%.1f → %.1f",
                                                originalDamage, reducedDamage),
                                        NamedTextColor.YELLOW))
                                .build());
                    }
                }
            }
        } catch (IllegalStateException e) {
            // BlockingFeature not initialized yet - skip blocking check
        }
    }

    // Add method to check if last damage was a replacement:
    public boolean wasLastDamageReplacement(LivingEntity entity) {
        return wasReplacement.getOrDefault(entity.getUuid(), false);
    }

    // Add method to check if knockback should be applied:
    public boolean shouldApplyKnockback(LivingEntity entity) {
        boolean wasReplacementHit = wasLastDamageReplacement(entity);

        if (!wasReplacementHit) {
            return true;  // Normal hit, always apply knockback
        }

        // This was a replacement hit - check config
        return config.isKnockbackOnReplacement();
    }

    // ===========================
    // FALL DAMAGE
    // ===========================

    private void trackFallDamage(PlayerTickEvent event) {
        if (!config.isFallDamageEnabled()) return;

        Player player = event.getPlayer();
        Pos currentPos = player.getPosition();

        double currentY = currentPos.y();
        double lastY = player.getTag(LAST_Y_POS);
        boolean isGrounded = player.isOnGround();
        boolean wasGrounded = player.getTag(WAS_ON_GROUND);

        // Accumulate fall distance while falling
        if (currentY < lastY && !isGrounded) {
            double currentFall = player.getTag(FALL_DISTANCE);
            double fallDelta = lastY - currentY;
            player.setTag(FALL_DISTANCE, currentFall + fallDelta);
        }

        // ✅ CRITICAL: Detect landing transition (was airborne, now grounded)
        // This fires IMMEDIATELY when player touches ground, no movement needed!
        if (isGrounded && !wasGrounded) {
            applyFallDamage(player);
        }

        // Update state for next tick
        player.setTag(LAST_Y_POS, currentY);
        player.setTag(WAS_ON_GROUND, isGrounded);
    }

    private void applyFallDamage(Player player) {
        double fallDistance = player.getTag(FALL_DISTANCE);

        if (fallDistance > SAFE_FALL_DISTANCE) {
            float baseDamage = (float) (fallDistance - SAFE_FALL_DISTANCE);
            float finalDamage = baseDamage * config.getFallDamageMultiplier();

            if (player.hasEffect(PotionEffect.SLOW_FALLING)) {
                finalDamage = 0;
            }

            if (finalDamage > 0) {
                player.damage(new Damage(
                        DamageType.FALL,
                        null,
                        null,
                        player.getPosition(),
                        finalDamage
                ));

                log.debug("{} took {:.2f} fall damage (fell {:.2f} blocks)",
                        player.getUsername(),
                        finalDamage,
                        fallDistance);
            }
        }

        // Always reset after checking, even if no damage dealt
        player.setTag(FALL_DISTANCE, 0.0);
    }

    // ===========================
    // PUBLIC API
    // ===========================

    public double getFallDistance(Player player) {
        return player.getTag(FALL_DISTANCE);
    }

    private void startPeriodicCleanup() {
        this.cleanupTask = MinecraftServer.getSchedulerManager()
                .buildTask(() -> {
                    // Get current online player UUIDs
                    Set<UUID> onlineUUIDs = MinecraftServer.getConnectionManager()
                            .getOnlinePlayers()
                            .stream()
                            .map(Player::getUuid)
                            .collect(Collectors.toSet());

                    // Remove stale entries
                    int beforeSize = lastDamageTick.size();
                    lastDamageTick.keySet().removeIf(uuid -> !onlineUUIDs.contains(uuid));
                    int removed = beforeSize - lastDamageTick.size();

                    if (removed > 0) {
                        log.warn("Cleaned up {} stale damage entries!", removed);
                    }
                })
                .repeat(TaskSchedule.seconds(60)) // Every minute
                .schedule();
    }

    public void resetFallDistance(Player player) {
        player.setTag(FALL_DISTANCE, 0.0);
    }

    private String getEntityName(LivingEntity entity) {
        if (entity instanceof Player player) {
            return player.getUsername();
        }
        return entity.getClass().getSimpleName();
    }

    public static DamageSystem getInstance() {
        if (instance == null) {
            throw new IllegalStateException("Damage system not initialized!");
        }
        return instance;
    }

    public DamageConfig getConfig() {
        return config;
    }

    public long getCurrentTick() {
        return currentTick;
    }

    public int getTrackedPlayers() {
        return lastDamageTick.size();
    }

    // ✅ Add shutdown method
    public void shutdown() {
        if (tickCounterTask != null) {
            tickCounterTask.cancel();
            tickCounterTask = null;
        }
        if (cleanupTask != null) {  // ADD THIS
            cleanupTask.cancel();
            cleanupTask = null;
        }
        lastDamageTick.clear();
    }
}