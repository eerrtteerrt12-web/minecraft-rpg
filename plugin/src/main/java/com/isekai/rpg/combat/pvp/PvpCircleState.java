package com.isekai.rpg.combat.pvp;

import com.isekai.combat.shared.protocol.CombatChannelConstants;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Authoritative state for a single PvP engagement circle (E2, E4).
 * Preserves Circle ID, frozen A0, frozen baseline B, and per-member frozen engagementAgi
 * across joins, leaves, gear changes, stamina exhaustion, and PvE interruptions.
 */
public final class PvpCircleState {

    private final long circleId;
    private final long episodeGenId;
    private final long createdTick;
    private final double frozenA0;
    private final double frozenB;
    private final double adjustmentRatio;
    private final double minEngagementAgi;
    private final double maxEngagementAgi;

    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Map<UUID, Double> frozenEngagementAgiByMember = new LinkedHashMap<>();

    private int state = CombatChannelConstants.CIRCLE_ACTIVE;
    private long lastGeometryUpdateTick;
    private double centerX;
    private double centerY;
    private double centerZ;
    private double radius;
    private UUID pausedByPveSourceId;

    public PvpCircleState(
            long circleId,
            long episodeGenId,
            long createdTick,
            double frozenA0,
            double frozenB,
            double adjustmentRatio,
            double minEngagementAgi,
            double maxEngagementAgi,
            double centerX,
            double centerY,
            double centerZ,
            double initialRadius
    ) {
        this.circleId = circleId;
        this.episodeGenId = episodeGenId;
        this.createdTick = createdTick;
        this.lastGeometryUpdateTick = createdTick;
        this.frozenA0 = frozenA0;
        this.frozenB = frozenB;
        this.adjustmentRatio = adjustmentRatio;
        this.minEngagementAgi = minEngagementAgi;
        this.maxEngagementAgi = maxEngagementAgi;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radius = initialRadius;
    }

    public long circleId() { return circleId; }
    public long episodeGenId() { return episodeGenId; }
    public long createdTick() { return createdTick; }
    public double frozenA0() { return frozenA0; }
    public double frozenB() { return frozenB; }
    public double adjustmentRatio() { return adjustmentRatio; }
    public double minEngagementAgi() { return minEngagementAgi; }
    public double maxEngagementAgi() { return maxEngagementAgi; }

    public int state() { return state; }
    public void setState(int state) { this.state = state; }

    public long lastGeometryUpdateTick() { return lastGeometryUpdateTick; }
    public void setLastGeometryUpdateTick(long tick) { this.lastGeometryUpdateTick = tick; }

    public double centerX() { return centerX; }
    public double centerY() { return centerY; }
    public double centerZ() { return centerZ; }
    public double radius() { return radius; }

    public void updateGeometry(double cx, double cy, double cz, double r, long tick) {
        this.centerX = cx;
        this.centerY = cy;
        this.centerZ = cz;
        this.radius = r;
        this.lastGeometryUpdateTick = tick;
    }

    public UUID pausedByPveSourceId() { return pausedByPveSourceId; }
    public void setPausedByPveSourceId(UUID pveId) { this.pausedByPveSourceId = pveId; }

    public boolean hasParticipant(UUID id) {
        return id != null && participants.contains(id);
    }

    public int participantCount() {
        return participants.size();
    }

    public Set<UUID> participantsView() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(participants));
    }

    public void addParticipant(UUID id, double frozenEngagementAgi) {
        if (id != null) {
            participants.add(id);
            frozenEngagementAgiByMember.putIfAbsent(id, frozenEngagementAgi);
        }
    }

    public boolean removeParticipant(UUID id) {
        if (id == null) {
            return false;
        }
        return participants.remove(id);
    }

    public Double frozenEngagementAgi(UUID id) {
        return id == null ? null : frozenEngagementAgiByMember.get(id);
    }

    public double computeMemberEngagementAgi(double origAgi) {
        double raw = frozenB + adjustmentRatio * (origAgi - frozenA0);
        return Math.max(minEngagementAgi, Math.min(maxEngagementAgi, raw));
    }
}
