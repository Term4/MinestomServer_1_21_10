package com.test.minestom.combat.features.blocking;

import com.test.minestom.util.InitializableSystem;
import com.test.minestom.util.LogUtil;
import com.test.minestom.config.blocking.BlockingConfig;
import com.test.minestom.config.blocking.BlockingPreferences;
import com.test.minestom.util.ViewerBasedAnimationHandler;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityVelocityEvent;
import net.minestom.server.event.player.*;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientPlayerDiggingPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.sound.Sound;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.test.minestom.config.combat.CombatConstants.*;

/**
 * Pure Minestom blocking system - NO MinestomPvP dependency!
 * ✅ Uses only native Minestom events
 * ✅ Fixed memory leaks (uses UUID keys)
 * ✅ Proper cleanup on disconnect
 */
public class BlockingFeature extends InitializableSystem {
    private static BlockingFeature instance;

    private static final LogUtil.SystemLogger log = LogUtil.system("BlockingFeature");

    // Core tags
    public static final Tag<Boolean> BLOCKING = Tag.Boolean("blocking").defaultValue(false);
    public static final Tag<ItemStack> ORIGINAL_OFFHAND = Tag.ItemStack("original_offhand");
    public static final Tag<BlockingPreferences> PREFERENCES = Tag.Transient("blocking_prefs");

    // ✅ FIXED: Use UUID instead of entity ID to prevent leaks
    private final Map<UUID, Boolean> blockingPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, Task> particleTasks = new ConcurrentHashMap<>();

    // Configuration
    private final BlockingConfig config;
    private boolean initialized = false;

    private BlockingFeature(BlockingConfig config) {
        this.config = config;
    }

    // ===========================
    // INITIALIZATION
    // ===========================

    public static BlockingFeature initialize(BlockingConfig config) {
        if (instance != null && instance.isInitialized()) { // ✅ USE INHERITED
            LogUtil.logAlreadyInitialized("BlockingFeature");
            return instance;
        }

        instance = new BlockingFeature(config);
        instance.registerListeners();
        instance.markInitialized(); // ✅ ADD THIS

        LogUtil.logInit("BlockingFeature");
        return instance;
    }

    public static BlockingFeature getInstance() {
        if (instance == null) {
            throw new IllegalStateException("BlockingFeature not initialized! Call initialize() first.");
        }
        return instance;
    }

    private void registerListeners() {
        var handler = MinecraftServer.getGlobalEventHandler();

        // Initialize preferences on spawn
        handler.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            if (player.getTag(PREFERENCES) == null) {
                BlockingPreferences prefs = new BlockingPreferences();
                prefs.showShieldOnSelf = true;
                prefs.showShieldOnOthers = true;
                prefs.showParticlesOnSelf = true;
                prefs.showParticlesOnOthers = false;
                prefs.showActionBarOnBlock = true;
                prefs.particleType = BlockingPreferences.ParticleType.CRIT;
                prefs.particleCount = 8;
                player.setTag(PREFERENCES, prefs);
            }
        });

        // Handle blocking start/stop via packets
        handler.addListener(PlayerPacketEvent.class, event -> {
            if (!config.isEnabled()) return;

            Player player = event.getPlayer();

            if (event.getPacket() instanceof ClientUseItemPacket) {
                ItemStack mainHand = player.getItemInMainHand();
                if (isSword(mainHand) && !isBlocking(player)) {
                    startBlocking(player);
                }
            } else if (event.getPacket() instanceof ClientPlayerDiggingPacket digging) {
                if (digging.status() == ClientPlayerDiggingPacket.Status.UPDATE_ITEM_STATE && isBlocking(player)) {
                    stopBlocking(player);
                }
            }
        });

        // Stop blocking on slot change
        handler.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            if (isBlocking(event.getPlayer())) {
                stopBlocking(event.getPlayer());
            }
        });

        // Stop blocking on death to prevent ghost blocking
        handler.addListener(PlayerDeathEvent.class, event -> {
            Player player = event.getPlayer();
            if (isBlocking(player)) {
                stopBlocking(player);
                log.debug("Stopped blocking for {} on death", player.getUsername());
            }
        });

        // Cleanup on disconnect
        handler.addListener(PlayerDisconnectEvent.class, event -> {
            cleanup(event.getPlayer());
        });

        // ✅ NATIVE MINESTOM: Damage reduction using EntityDamageEvent
        handler.addListener(EntityDamageEvent.class, this::handleDamage);

        // ✅ NATIVE MINESTOM: Knockback reduction using EntityVelocityEvent
        handler.addListener(EntityVelocityEvent.class, this::handleVelocity);
    }

    // ===========================
    // EVENT HANDLERS (PURE MINESTOM)
    // ===========================

    /**
     * ✅ REPLACES: FinalDamageEvent from MinestomPvP
     * Uses native EntityDamageEvent instead
     */
    private void handleDamage(EntityDamageEvent event) {
        if (!config.isEnabled()) return;
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!isBlocking(victim)) return;

        Damage damage = event.getDamage();
        float originalAmount = damage.getAmount();

        // Apply damage reduction
        double currentReduction = config.getDamageReduction();
        float reducedAmount = originalAmount * (float)(1.0 - currentReduction);
        damage.setAmount(reducedAmount);

        log.debug("{} blocked {:.2f} damage (from {:.2f} to {:.2f})",
                victim.getUsername(), originalAmount - reducedAmount,
                originalAmount, reducedAmount);

        // Feedback based on preferences
        BlockingPreferences prefs = victim.getTag(PREFERENCES);
        if (prefs != null) {
            if (prefs.showActionBarOnBlock && config.isShowDamageMessages()) {
                victim.sendActionBar(Component.text(
                        String.format("⛨ Blocked! %.1f → %.1f", originalAmount, reducedAmount),
                        NamedTextColor.GOLD));
            }

            // Play anvil sound if enabled and damage was actually reduced
            if (prefs.playAnvilSoundOnSuccessfulBlock && originalAmount > reducedAmount) {
                victim.playSound(
                        Sound.sound(SoundEvent.BLOCK_ANVIL_LAND.key(), Sound.Source.PLAYER, 1.0f, 1f),
                        victim.getPosition()
                );
            }
        }
    }

    /**
     * ✅ REPLACES: EntityKnockbackEvent from MinestomPvP
     * Uses native EntityVelocityEvent and directly modifies velocity
     */
    private void handleVelocity(EntityVelocityEvent event) {
        if (!config.isEnabled()) return;
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!isBlocking(victim)) return;

        Vec originalVelocity = event.getVelocity();

        // Apply knockback reduction
        double hMultiplier = config.getKnockbackHorizontalMultiplier();
        double vMultiplier = config.getKnockbackVerticalMultiplier();

        // Split velocity into horizontal and vertical components
        Vec reducedVelocity = new Vec(
                originalVelocity.x() * hMultiplier,
                originalVelocity.y() * vMultiplier,
                originalVelocity.z() * hMultiplier
        );

        event.setVelocity(reducedVelocity);

        double hReduction = (1.0 - hMultiplier) * 100;
        double vReduction = (1.0 - vMultiplier) * 100;

        log.debug("{} blocked knockback (h: {:.0f}%, v: {:.0f}%)",
                victim.getUsername(), hReduction, vReduction);
    }

    // ===========================
    // BLOCKING MECHANICS
    // ===========================

    private void startBlocking(Player player) {
        if (!config.isEnabled()) return;
        if (isBlocking(player)) return;

        UUID uuid = player.getUuid();
        player.setTag(BLOCKING, true);
        blockingPlayers.put(uuid, true);
        player.setTag(ORIGINAL_OFFHAND, player.getItemInOffHand());

        BlockingPreferences prefs = player.getTag(PREFERENCES);

        // Update visuals
        updateBlockingVisuals(player, true);

        // Notifications
        if (prefs != null && prefs.showActionBarOnBlock) {
            player.sendActionBar(Component.text("⚔ Blocking ⚔", NamedTextColor.YELLOW));
        }

        // Start particles
        startParticleTask(player);

        ViewerBasedAnimationHandler.getInstance().registerAnimation(
                player,
                "blocking",
                this::isBlocking  // No 4th parameter!
        );

        log.debug("{} started blocking", player.getUsername());
    }

    private void stopBlocking(Player player) {
        if (!isBlocking(player)) return;

        ViewerBasedAnimationHandler.getInstance().unregisterAnimation(player);

        UUID uuid = player.getUuid();
        player.setTag(BLOCKING, false);
        blockingPlayers.remove(uuid);

        updateBlockingVisuals(player, false);
        stopParticleTask(player);

        BlockingPreferences prefs = player.getTag(PREFERENCES);
        if (prefs != null && prefs.showActionBarOnBlock) {
            player.sendActionBar(Component.empty());
        }

        player.removeTag(ORIGINAL_OFFHAND);

        log.debug("{} stopped blocking", player.getUsername());
    }

    // ===========================
    // VISUAL EFFECTS
    // ===========================

    private void updateBlockingVisuals(Player blockingPlayer, boolean blocking) {
        BlockingPreferences selfPrefs = blockingPlayer.getTag(PREFERENCES);
        ItemStack original = blockingPlayer.getTag(ORIGINAL_OFFHAND);
        if (original == null) original = ItemStack.AIR;

        // Update for other viewers
        for (Player viewer : blockingPlayer.getViewers()) {
            BlockingPreferences viewerPrefs = viewer.getTag(PREFERENCES);

            ItemStack toShow = blocking && viewerPrefs != null && viewerPrefs.showShieldOnOthers
                    ? ItemStack.of(Material.SHIELD)
                    : original;

            viewer.sendPacket(new EntityEquipmentPacket(
                    blockingPlayer.getEntityId(),
                    Map.of(EquipmentSlot.OFF_HAND, toShow)
            ));
        }

        // Update for self
        ItemStack selfOffhand = blocking && selfPrefs != null && selfPrefs.showShieldOnSelf
                ? ItemStack.of(Material.SHIELD)
                : original;

        blockingPlayer.sendPacket(new EntityEquipmentPacket(
                blockingPlayer.getEntityId(),
                Map.of(EquipmentSlot.OFF_HAND, selfOffhand)
        ));
    }

    private void startParticleTask(Player player) {
        UUID uuid = player.getUuid();

        // Cancel existing task if any
        stopParticleTask(player);

        BlockingPreferences prefs = player.getTag(PREFERENCES);
        if (prefs == null) return;

        // Check if particles should be shown
        boolean showParticles = prefs.showParticlesOnSelf || prefs.showParticlesOnOthers;
        if (!showParticles || !config.isShowBlockEffects()) return;

        Task task = MinecraftServer.getSchedulerManager()
                .buildTask(() -> {
                    if (!isBlocking(player)) {
                        stopParticleTask(player);
                        return;
                    }
                    spawnBlockingParticles(player, prefs);
                })
                .repeat(Duration.ofMillis(PARTICLE_UPDATE_INTERVAL_MS))
                .schedule();

        particleTasks.put(uuid, task);
    }

    private void stopParticleTask(Player player) {
        UUID uuid = player.getUuid();
        Task task = particleTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    private void spawnBlockingParticles(Player player, BlockingPreferences prefs) {
        Pos pos = player.getPosition();
        double x = pos.x();
        double y = pos.y() + PARTICLE_Y_OFFSET;
        double z = pos.z();

        int count = prefs.particleCount;
        double radius = BLOCKING_PARTICLE_RADIUS;

        // Pre-calculate all particle positions
        List<ParticlePacket> packets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;
            double px = x + radius * Math.cos(angle);
            double pz = z + radius * Math.sin(angle);
            packets.add(createParticlePacket(prefs.particleType, px, y, pz));
        }

        // Batch send to viewers
        for (Player viewer : player.getViewers()) {
            BlockingPreferences viewerPrefs = viewer.getTag(PREFERENCES);
            if (viewerPrefs != null && viewerPrefs.showParticlesOnOthers) {
                packets.forEach(viewer::sendPacket);
            }
        }

        // Batch send to self
        if (prefs.showParticlesOnSelf) {
            packets.forEach(player::sendPacket);
        }
    }

    private ParticlePacket createParticlePacket(BlockingPreferences.ParticleType type,
                                                double x, double y, double z) {
        return switch (type) {
            case DUST -> new ParticlePacket(
                    Particle.DUST.withColor(new net.minestom.server.color.Color(255, 0, 0)),
                    x, y, z, 0, 0, 0, 0, 1
            );
            case BLOCK -> new ParticlePacket(
                    Particle.BLOCK.withBlock(net.minestom.server.instance.block.Block.STONE),
                    x, y, z, 0, 0, 0, 0, 1
            );
            case ITEM -> new ParticlePacket(
                    Particle.ITEM.withItem(ItemStack.of(Material.SLIME_BALL)),
                    x, y, z, 0, 0, 0, 0, 1
            );
            default -> new ParticlePacket(
                    type.particle,
                    x, y, z, 0, 0, 0, 0, 1
            );
        };
    }

    // ===========================
    // PUBLIC API
    // ===========================

    public boolean isBlocking(Player player) {
        return Boolean.TRUE.equals(blockingPlayers.get(player.getUuid()));
    }

    public void setPlayerPreferences(Player player, BlockingPreferences preferences) {
        player.setTag(PREFERENCES, preferences);
    }

    public BlockingPreferences getPlayerPreferences(Player player) {
        return player.getTag(PREFERENCES);
    }

    // ===========================
    // CONFIGURATION
    // ===========================

    public BlockingConfig getConfig() {
        return config;
    }

    public void setEnabled(boolean enabled) {
        config.setEnabled(enabled);

        // If disabling, stop all active blocks
        if (!enabled) {
            for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                if (isBlocking(player)) {
                    stopBlocking(player);
                }
            }
        }
    }

    public boolean isEnabled() {
        return config.isEnabled();
    }

    public void setDamageReduction(double reduction) {
        config.setDamageReduction(reduction);
    }

    public void setKnockbackHorizontalReduction(double reduction) {
        config.setKnockbackHorizontalMultiplier(1.0 - reduction);
    }

    public void setKnockbackVerticalReduction(double reduction) {
        config.setKnockbackVerticalMultiplier(1.0 - reduction);
    }

    public double getDamageReduction() {
        return config.getDamageReduction();
    }

    public double getKnockbackHorizontalReduction() {
        return 1.0 - config.getKnockbackHorizontalMultiplier();
    }

    public double getKnockbackVerticalReduction() {
        return 1.0 - config.getKnockbackVerticalMultiplier();
    }

    // ===========================
    // CLEANUP (FIXED FOR MEMORY LEAKS)
    // ===========================

    /**
     * ✅ FIXED: Now uses UUID and cleans up properly
     */
    public void cleanup(Player player) {
        UUID uuid = player.getUuid();

        stopBlocking(player);
        blockingPlayers.remove(uuid);

        Task task = particleTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }

        player.removeTag(BLOCKING);
        player.removeTag(ORIGINAL_OFFHAND);
        player.removeTag(PREFERENCES);

        log.debug("Cleaned up blocking data for: {}", player.getUsername());
    }

    /**
     * Get active player count (for memory leak checking)
     */
    public int getActiveCount() {
        return blockingPlayers.size();
    }

    // ===========================
    // UTILITY
    // ===========================

    private boolean isSword(ItemStack stack) {
        if (stack == null || stack.isAir()) return false;
        Material mat = stack.material();
        return mat == Material.WOODEN_SWORD ||
                mat == Material.STONE_SWORD ||
                mat == Material.IRON_SWORD ||
                mat == Material.GOLDEN_SWORD ||
                mat == Material.DIAMOND_SWORD ||
                mat == Material.NETHERITE_SWORD;
    }

    public void shutdown() {
        log.info("Shutting down BlockingFeature");

        // Stop all active blocking
        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (isBlocking(player)) {
                stopBlocking(player);
            }
            cleanup(player);
        }

        // Clear maps
        blockingPlayers.clear();

        // Cancel all particle tasks
        for (Task task : particleTasks.values()) {
            if (task != null) task.cancel();
        }
        particleTasks.clear();

        log.info("BlockingFeature shutdown complete");
    }
}