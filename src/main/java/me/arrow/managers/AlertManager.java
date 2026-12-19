package me.arrow.managers;

import lombok.Getter;
import me.arrow.Arrow;
import me.arrow.enums.Permissions;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.webhook.DiscordWebhookQueue;
import me.arrow.backend.bukkit.PlatformBackend;
import me.arrow.utils.TaskUtils;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * An alert manager class holding information about players with alerts
 */
@Getter
public class AlertManager implements Listener, Initializer {

    ExecutorService alertExecutor;
    ExecutorService verboseExecutor;

    @Getter(lombok.AccessLevel.NONE)
    private final Map<UUID, Recipient> recipients = new ConcurrentHashMap<>();
    private volatile boolean running;
    private final DiscordWebhookQueue webhookQueue = new DiscordWebhookQueue();

    @Override
    public void initialize() {
        this.webhookQueue.start();
        this.alertExecutor = createExecutor("Arrow-Alerts");
        this.verboseExecutor = createExecutor("Arrow-Verbose-Alerts");
        running = true;
        PlatformBackend.get().registerListener(this);
        Arrow.getInstance().getProfileManager().getProfileMap().values().forEach(this::refresh);
    }

    /** Immutable snapshots shared by the alert and verbose workers. */
    public static final class Recipient {
        public final Player player;
        public final boolean alerts, verbose, debug, hover, basic, setbacks, velocity, hasAlertsPermission;

        private Recipient(Profile profile, boolean hasAlertsPermission, boolean verbose, boolean setbacks, boolean velocity) {
            player = profile.getPlayer();
            this.hasAlertsPermission = hasAlertsPermission;
            this.alerts = profile.isAlerts() && hasAlertsPermission;
            this.verbose = verbose;
            this.setbacks = setbacks;
            this.velocity = velocity;
            debug = alerts && player.hasPermission(Permissions.DEBUG.getPermission());
            hover = alerts && player.hasPermission(Permissions.HOVER.getPermission());
            basic = alerts && !debug && player.hasPermission(Permissions.BASIC_ALERTS.getPermission());
        }
    }

    public Iterable<Recipient> recipients() {
        return recipients.values();
    }

    public boolean hasAlertsPermission(Player player) {
        Recipient staff = recipients.get(player.getUniqueId());
        return staff != null && staff.player == player && staff.hasAlertsPermission;
    }

    public boolean hasVerboseRecipients() {
        for (Recipient staff : recipients.values()) {
            if (staff.verbose) return true;
        }
        return false;
    }

    // Piggyback on the profile tick. Spread permission lookups across ticks, even on mass joins.
    public void tick(Profile profile) {
        int phase = profile.getTick() + profile.getUUID().hashCode();
        if (phase % 5 != 0) return;
        if (phase % 40 == 0 || profile.isAlerts() || profile.isSetbackDebug() || recipients.containsKey(profile.getUUID())) {
            refresh(profile);
        }
    }

    public void refresh(Profile profile) {
        Player player = profile.getPlayer();
        if (TaskUtils.isOwnedByCurrentRegion(player)) refreshOwned(profile);
        else TaskUtils.player(player, () -> refreshOwned(profile));
    }

    private void refreshOwned(Profile profile) {
        UUID id = profile.getUUID();
        Player player = profile.getPlayer();
        if (!running || !player.isOnline() || Arrow.getInstance().getProfileManager().getProfile(id) != profile) return;
        try {
            boolean allowed = player.hasPermission(Permissions.ALERTS.getPermission());
            boolean verbose = profile.isAlerts() && player.hasPermission(Permissions.VERBOSE.getPermission());
            boolean setbacks = profile.isSetbackDebug() && player.hasPermission(Permissions.SETBACKS.getPermission());
            boolean velocity = profile.isVelocityAlerts() && (allowed || player.isOp());
            if (allowed || verbose || setbacks || velocity) {
                recipients.put(id, new Recipient(profile, allowed, verbose, setbacks, velocity));
            } else {
                recipients.remove(id);
            }
        } catch (RuntimeException error) {
            recipients.remove(id);
            me.arrow.managers.errors.ErrorMonitor.report("AlertManager", "refresh-permissions", error, "player=" + id);
        }
    }

    public void broadcast(String message) {
        for (Recipient staff : recipients.values()) {
            if (staff.alerts && staff.player.isOnline()) staff.player.sendMessage(message);
        }
    }

    public void queueAlert(Runnable alert) {
        execute(this.alertExecutor, alert);
    }

    public void queueVerbose(Runnable alert) {
        execute(this.verboseExecutor, alert);
    }

    private void execute(ExecutorService executor, Runnable alert) {
        try {
            executor.execute(alert);
        } catch (RejectedExecutionException ignored) {
            // The plugin is already shutting down.
        }
    }

    private static ExecutorService createExecutor(String threadName) {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        });
    }

    public void queueWebhook(String webhookUrl, String payload, String failureMessage) {
        this.webhookQueue.enqueue(webhookUrl, payload, failureMessage);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Profile profile = Arrow.getInstance().getProfileManager().getProfile(event.getPlayer());
        if (profile != null) refresh(profile);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        recipients.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        running = false;
        HandlerList.unregisterAll(this);
        recipients.clear();
        this.alertExecutor.shutdownNow();
        this.verboseExecutor.shutdownNow();
        this.webhookQueue.shutdown();
    }
}
