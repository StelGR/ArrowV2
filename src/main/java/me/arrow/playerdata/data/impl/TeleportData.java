package me.arrow.playerdata.data.impl;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUseBed;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.Getter;
import me.arrow.files.Config;
import me.arrow.managers.profile.Profile;
import me.arrow.playerdata.data.Data;
import me.arrow.playerdata.processors.impl.SetbackProcessor;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.customutils.OtherUtility;
import org.bukkit.util.Vector;

import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Packet-based teleport tracking across Minecraft 1.7 through 26.3+.
 *
 * Protocol details:
 * 1. A server PLAYER_POSITION_AND_LOOK packet creates a pending teleport record.
 * 2. 1.9+ clients confirm with the native teleport ID; 1.7/1.8 clients have no such ID.
 * 3. While a server teleport is pending, movement checks are exempt because the server may
 *    ignore stale client movement until the teleport is acknowledged or applied.
 * 4. The destination movement packet matches the server-sent position and clears the pending
 *    record. This position match also supports legacy clients without a teleport ID.
 * 5. Pending records expire after a bounded number of flying packets if the client never lands.
 *
 * No synthetic keepalive or inventory-confirmation packets are sent. PONG and window
 * confirmations are not teleport acknowledgements.
 */
@Getter
public class TeleportData implements Data {

    private final Profile profile;

    private final List<TeleportRecord> pendingTeleports = new CopyOnWriteArrayList<>();

    public int teleportAmount;
    public int zeroAmount;
    public int teleportTicks = 1000;
    public int teleportsPending;
    public int trackedTps;

    /**
     * Match tolerance for confirmed teleport landing.
     * 1.0 block is tight enough that cheaters cannot divert to another position,
     * yet accounts for Bedrock single-precision floats and landing on block edges/slabs.
     */
    private static final double TELEPORT_ACCEPT_DISTANCE = 1.0D;

    // Exempt at most two movement packets, and never for longer than 100 ms.
    private static final long EXEMPT_NANOS = 100_000_000L;
    private static final long RECORD_TIMEOUT_NANOS = 3_000_000_000L;
    private volatile long lastTeleportNanos;
    private int mountedEntityId = -1;
    private boolean teleportAppliedThisTick;
    private int exemptTicksRemaining;
    private int ticksSinceTeleportMatch = 1000;

    private Vector lastTeleportTarget;
    private boolean wasSleeping;

    public TeleportData(Profile profile) {
        this.profile = profile;
    }

    @Override
    public void processSend(PacketSendEvent event) {
        PacketTypeCommon pkt = event.getPacketType();

        // Bed enter (pre-1.14) – USE_BED packet contains bed block position
        if (pkt.equals(PacketType.Play.Server.USE_BED)) {
            try {
                WrapperPlayServerUseBed bed = new WrapperPlayServerUseBed(event);
                if (bed.getEntityId() == profile.getPlayer().getEntityId()) {
                    Vector3i pos = bed.getPosition();
                    Vector bedTarget = new Vector(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    addSyntheticTeleport(bedTarget);
                }
            } catch (Throwable ignored) {}
            return;
        }

        // Bed enter (1.14+) – sleeping position in entity metadata
        if (pkt.equals(PacketType.Play.Server.ENTITY_METADATA)) {
            try {
                if (PacketEvents.getAPI().getServerManager().getVersion()
                        .isNewerThanOrEquals(ServerVersion.V_1_14)) {
                    WrapperPlayServerEntityMetadata meta = new WrapperPlayServerEntityMetadata(event);
                    if (meta.getEntityId() == profile.getPlayer().getEntityId()) {
                        for (com.github.retrooper.packetevents.protocol.entity.data.EntityData<?> entry
                                : meta.getEntityMetadata()) {
                            Object value = entry.getValue();
                            if (value instanceof Optional) {
                                Optional<?> opt = (Optional<?>) value;
                                if (opt.isPresent() && opt.get() instanceof Vector3i) {
                                    // Entering bed – create synthetic teleport to bed position
                                    Vector3i pos = (Vector3i) opt.get();
                                    Vector bedTarget = new Vector(
                                            pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                                    addSyntheticTeleport(bedTarget);
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
            return;
        }

        // Wake up animation – grant exemption for position shift back from bed
        if (pkt.equals(PacketType.Play.Server.ENTITY_ANIMATION)) {
            try {
                WrapperPlayServerEntityAnimation anim = new WrapperPlayServerEntityAnimation(event);
                if (anim.getEntityId() == profile.getPlayer().getEntityId()
                        && anim.getType() == WrapperPlayServerEntityAnimation.EntityAnimationType.WAKE_UP) {
                    beginTeleportGrace();
                    updateExemptState();
                }
            } catch (Throwable ignored) {}
            return;
        }

        // Vehicle dismount – SET_PASSENGERS removing the player from a vehicle
        if (pkt.equals(PacketType.Play.Server.SET_PASSENGERS)) {
            try {
                WrapperPlayServerSetPassengers passengers = new WrapperPlayServerSetPassengers(event);
                int playerEntityId = profile.getPlayer().getEntityId();
                boolean isPassenger = false;
                for (int id : passengers.getPassengers()) {
                    if (id == playerEntityId) {
                        isPassenger = true;
                        break;
                    }
                }
                if (isPassenger) {
                    mountedEntityId = passengers.getEntityId();
                } else if (mountedEntityId == passengers.getEntityId()) {
                    mountedEntityId = -1;
                    beginTeleportGrace();
                    updateExemptState();
                }
            } catch (Throwable ignored) {}
            return;
        }

        // Standard teleport – PLAYER_POSITION_AND_LOOK
        if (!pkt.equals(PacketType.Play.Server.PLAYER_POSITION_AND_LOOK)) {
            return;
        }

        WrapperPlayServerPlayerPositionAndLook packet = new WrapperPlayServerPlayerPositionAndLook(event);
        Vector targetPos = resolveTargetVector(packet);

        if (targetPos == null) {
            return;
        }

        int teleportId = -1;
        try {
            teleportId = packet.getTeleportId();
        } catch (Throwable ignored) {
        }

        TeleportRecord record = new TeleportRecord(
                teleportId,
                targetPos,
                packet.getYaw(),
                packet.getPitch(),
                System.currentTimeMillis(),
                getCurrentWorldId()
        );

        if (profile.getMovementData() != null && profile.getMovementData().getSetbackProcessor() != null) {
            SetbackProcessor sp = profile.getMovementData().getSetbackProcessor();
            if (sp.isSetbackAwaitingMatch() && sp.getLastSetbackTarget() != null) {
                if (targetPos.distance(sp.getLastSetbackTarget().toVector()) < 0.5) {
                    record.setSetback(true);
                }
            }
        }

        pendingTeleports.add(record);
        teleportsPending = pendingTeleports.size();
        teleportAmount++;

        // Begin exempting immediately. Vanilla treats movement around a teleport as
        // untrusted until the client acknowledges/applies the server position. This is
        // especially important for legacy clients, which have no teleport ID to confirm.
        beginTeleportGrace();
        updateExemptState();

        if (Config.Setting.DEBUG.getBoolean()) {
            OtherUtility.log(profile.getPlayer().getName()
                    + " [Teleport] Queued server teleport. pending=" + teleportsPending
                    + " target=" + targetPos
                    + " teleportId=" + teleportId);
        }
    }

    @Override
    public void processReceive(PacketReceiveEvent event) {
        PacketTypeCommon pkt = event.getPacketType();

        // 1. Handle 1.9+ TeleportConfirm
        if (pkt.equals(PacketType.Play.Client.TELEPORT_CONFIRM)) {
            WrapperPlayClientTeleportConfirm confirm = new WrapperPlayClientTeleportConfirm(event);
            int confirmId = confirm.getTeleportId();

            for (TeleportRecord record : pendingTeleports) {
                if (record.getTeleportId() == confirmId) {
                    record.setConfirmed(true);
                    record.setConfirmTimestamp(System.currentTimeMillis());
                    if (Config.Setting.DEBUG.getBoolean()) {
                        OtherUtility.log(profile.getPlayer().getName()
                                + " [Teleport] TeleportConfirm received for id=" + confirmId);
                    }
                    break;
                }
            }
            return;
        }

        // 2. Handle client movement packets
        if (!(pkt.equals(PacketType.Play.Client.PLAYER_FLYING)
                || pkt.equals(PacketType.Play.Client.PLAYER_POSITION)
                || pkt.equals(PacketType.Play.Client.PLAYER_ROTATION)
                || pkt.equals(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION))) {
            return;
        }

        WrapperPlayClientPlayerFlying flying = profile.getWrapperPlayClientPlayerFlying(event);
        if (flying != null) {
            handleFlying(flying);
        }
    }

    private void handleFlying(WrapperPlayClientPlayerFlying packet) {

        if (teleportTicks < 1000) teleportTicks++;
        teleportAppliedThisTick = false;

        if (ticksSinceTeleportMatch < 1000) {
            ticksSinceTeleportMatch++;
        }

        if (exemptTicksRemaining > 0) {
            exemptTicksRemaining--;
        }

        Vector currentPos = null;
        UUID currentWorldId = getCurrentWorldId();
        if (packet.hasPositionChanged()) {
            Location loc = packet.getLocation();
            currentPos = new Vector(loc.getX(), loc.getY(), loc.getZ());
        }

        TeleportRecord matched = null;

        if (currentPos != null && !pendingTeleports.isEmpty()) {
            for (TeleportRecord record : pendingTeleports) {
                if (recordExpired(record, System.nanoTime())) continue;
                if (record.getTargetWorldId() != null && currentWorldId != null
                        && !record.getTargetWorldId().equals(currentWorldId)) {
                    continue;
                }

                // Records originate only from server teleports. Position matching lets
                // legacy clients land without a native teleport-confirm packet.
                double dist = currentPos.distance(record.getTargetPosition());
                if (dist <= TELEPORT_ACCEPT_DISTANCE) {
                    matched = record;
                    break;
                }
            }
        }

        if (matched != null) {
            // Remove matched record and any prior records superseded by it
            int index = pendingTeleports.indexOf(matched);
            if (index >= 0) {
                for (int i = 0; i <= index; i++) {
                    if (!pendingTeleports.isEmpty()) {
                        pendingTeleports.remove(0);
                    }
                }
            } else {
                pendingTeleports.remove(matched);
            }

            teleportsPending = pendingTeleports.size();
            teleportAppliedThisTick = true;
            exemptTicksRemaining = 1;
            teleportTicks = 0;
            lastTeleportNanos = System.nanoTime();
            ticksSinceTeleportMatch = 0;
            lastTeleportTarget = matched.getTargetPosition();
            zeroAmount++;
            trackedTps++;

            if (matched.isSetback()) {
                if (profile.getMovementData() != null && profile.getMovementData().getSetbackProcessor() != null) {
                    profile.getMovementData().getSetbackProcessor().onSetbackLanded();
                }
            } else {
                if (profile.getMovementData() != null && profile.getMovementData().getSetbackProcessor() != null) {
                    profile.getMovementData().getSetbackProcessor().onExternalTeleportLanded();
                }
            }

            if (Config.Setting.DEBUG.getBoolean()) {
                OtherUtility.log(profile.getPlayer().getName()
                        + " [Teleport] MATCHED " + (matched.isSetback() ? "setback" : "confirmed")
                        + " teleport. Target=" + matched.getTargetPosition()
                        + " Pos=" + currentPos
                        + " Pending remaining=" + teleportsPending);
            }
        }

        // Age pending records and prune expired ones
        Iterator<TeleportRecord> iterator = pendingTeleports.iterator();
        while (iterator.hasNext()) {
            TeleportRecord record = iterator.next();
            if (recordExpired(record, System.nanoTime())) {
                if (record.isSetback()) {
                    if (profile.getMovementData() != null && profile.getMovementData().getSetbackProcessor() != null) {
                        profile.getMovementData().getSetbackProcessor().onSetbackTimeout();
                    }
                }
                pendingTeleports.remove(record);
                teleportsPending = pendingTeleports.size();
            }
        }

        updateExemptState();
    }

    private Vector resolveTargetVector(WrapperPlayServerPlayerPositionAndLook packet) {
        try {
            double x = packet.getX();
            double y = packet.getY();
            double z = packet.getZ();

            CustomLocation current = profile.getMovementData() != null ? profile.getMovementData().getLocation() : null;
            org.bukkit.Location bukkitLoc = null;
            if (current == null && profile.getPlayer() != null && profile.getPlayer().isOnline()) {
                bukkitLoc = profile.getPlayer().getLocation();
            }

            double curX = current != null ? current.getX() : (bukkitLoc != null ? bukkitLoc.getX() : 0.0);
            double curY = current != null ? current.getY() : (bukkitLoc != null ? bukkitLoc.getY() : 0.0);
            double curZ = current != null ? current.getZ() : (bukkitLoc != null ? bukkitLoc.getZ() : 0.0);

            if (packet.isRelativeFlag(RelativeFlag.X)) x += curX;
            if (packet.isRelativeFlag(RelativeFlag.Y)) y += curY;
            if (packet.isRelativeFlag(RelativeFlag.Z)) z += curZ;

            return new Vector(x, y, z);
        } catch (Throwable ignored) {
            if (profile.getPlayer() != null && profile.getPlayer().isOnline()) {
                org.bukkit.Location loc = profile.getPlayer().getLocation();
                return new Vector(loc.getX(), loc.getY(), loc.getZ());
            }
        }
        return null;
    }

    private UUID getCurrentWorldId() {
        try {
            if (profile.getPlayer() != null && profile.getPlayer().getWorld() != null) {
                return profile.getPlayer().getWorld().getUID();
            }
        } catch (Throwable ignored) {
        }

        try {
            CustomLocation location = profile.getMovementData() != null
                    ? profile.getMovementData().getLocation() : null;
            if (location != null && location.getWorld() != null) {
                return location.getWorld().getUID();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Creates a synthetic teleport record for cases where the server repositions
     * the player without sending PLAYER_POSITION_AND_LOOK (e.g. bed enter).
     */
    private void addSyntheticTeleport(Vector targetPos) {
        TeleportRecord record = new TeleportRecord(
                -1, targetPos, 0, 0, System.currentTimeMillis(), getCurrentWorldId());
        record.setConfirmed(true);
        pendingTeleports.add(record);
        teleportsPending = pendingTeleports.size();
        teleportAmount++;
        beginTeleportGrace();
        updateExemptState();
    }

    private void updateExemptState() {
        if (profile.getExempt() != null) {
            profile.getExempt().setTeleports(isTeleporting());
        }
    }

    private void beginTeleportGrace() {
        teleportTicks = 0;
        lastTeleportNanos = System.nanoTime();
        exemptTicksRemaining = 2;
    }

    static boolean withinGrace(long elapsedNanos, int packets) {
        return elapsedNanos >= 0 && elapsedNanos <= EXEMPT_NANOS && packets >= 0 && packets < 2;
    }

    private boolean recordExpired(TeleportRecord record, long now) {
        return now - record.sentNanos > RECORD_TIMEOUT_NANOS;
    }

    public int getTeleportTicks() {
        return teleportTicks <= 1 && !hasRecentTeleport() ? 1000 : teleportTicks;
    }

    public boolean hasRecentTeleport() {
        long last = lastTeleportNanos;
        return last != 0 && withinGrace(System.nanoTime() - last, teleportTicks);
    }

    public boolean isTeleporting() {
        // Pending records remain available for matching after grace expires.
        // Slow or stopped movement packets cannot extend the exemption.
        return hasRecentTeleport() && (teleportAppliedThisTick || exemptTicksRemaining > 0
                || !pendingTeleports.isEmpty());
    }

    public boolean hasPendingTeleports() {
        long now = System.nanoTime();
        for (TeleportRecord record : pendingTeleports) if (!recordExpired(record, now)) return true;
        return false;
    }

    public boolean hasPendingExternalTeleports() {
        for (TeleportRecord record : pendingTeleports) {
            if (!recordExpired(record, System.nanoTime()) && !record.isSetback()) {
                return true;
            }
        }
        return false;
    }

    public boolean hasConfirmedTeleport() {
        for (TeleportRecord record : pendingTeleports) {
            if (!recordExpired(record, System.nanoTime()) && record.isConfirmed()) {
                return true;
            }
        }
        return false;
    }

    public void reset() {
        pendingTeleports.clear();
        teleportsPending = 0;
        teleportAmount = 0;
        zeroAmount = 0;
        teleportTicks = 1000;
        trackedTps = 0;
        teleportAppliedThisTick = false;
        exemptTicksRemaining = 0;
        ticksSinceTeleportMatch = 1000;
        lastTeleportTarget = null;
        lastTeleportNanos = 0;
        mountedEntityId = -1;
        updateExemptState();
    }

    @Getter
    public static class TeleportRecord {
        private final int teleportId;
        private final Vector targetPosition;
        private final UUID targetWorldId;
        private final float targetYaw;
        private final float targetPitch;
        private final long sendTimestamp;
        private final long sentNanos = System.nanoTime();

        @lombok.Setter
        private boolean confirmed;
        @lombok.Setter
        private long confirmTimestamp;
        @lombok.Setter
        private boolean setback;

        public TeleportRecord(int teleportId, Vector targetPosition, float targetYaw, float targetPitch,
                              long sendTimestamp, UUID targetWorldId) {
            this.teleportId = teleportId;
            this.targetPosition = targetPosition;
            this.targetWorldId = targetWorldId;
            this.targetYaw = targetYaw;
            this.targetPitch = targetPitch;
            this.sendTimestamp = sendTimestamp;
        }
    }
}
