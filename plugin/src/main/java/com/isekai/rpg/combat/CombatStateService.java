package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.entity.StarterZoneEntityTagger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java Combat Mode (SHEATHED / DRAWING / DRAWN / SHEATHING) scaled by AGI,
 * plus server-authoritative momentary skill lock-on validation (A5).
 */
public final class CombatStateService {

    public enum CombatMode {
        SHEATHED,
        DRAWING,
        DRAWN,
        SHEATHING
    }

    public record LockonCandidate(
            UUID uuid,
            double x,
            double y,
            double z,
            boolean alive,
            boolean hasLos
    ) {
    }

    public static final class EntityCombatStance {
        private CombatMode mode;
        private int transitionTicksRemaining;
        private UUID activeLockonTarget;
        private long lockonExpiryTick = -1L;
        private boolean explicitSheathed;

        public EntityCombatStance(CombatMode initialMode) {
            this.mode = initialMode;
        }

        public CombatMode mode() { return mode; }
        public int transitionTicksRemaining() { return transitionTicksRemaining; }
        public UUID activeLockonTarget() { return activeLockonTarget; }
        public long lockonExpiryTick() { return lockonExpiryTick; }
        public boolean isExplicitSheathed() { return explicitSheathed; }
    }

    private final Map<UUID, EntityCombatStance> stances = new ConcurrentHashMap<>();
    private volatile CombatMode defaultInitialMode = CombatMode.DRAWN;

    public void setDefaultInitialMode(CombatMode mode) {
        if (mode != null) {
            this.defaultInitialMode = mode;
        }
    }

    public static int computeDrawTicks(double effectiveAgi) {
        double safeAgi = Double.isFinite(effectiveAgi) ? Math.max(1.0, effectiveAgi) : 10.0;
        int raw = (int) Math.round(120.0 / Math.max(8.0, safeAgi + 2.0));
        return Math.max(2, Math.min(16, raw));
    }

    public EntityCombatStance getOrCreate(UUID entityId) {
        return stances.computeIfAbsent(entityId, id -> new EntityCombatStance(defaultInitialMode));
    }

    public void setMode(UUID entityId, CombatMode mode) {
        EntityCombatStance st = getOrCreate(entityId);
        st.mode = mode;
        st.transitionTicksRemaining = 0;
        st.explicitSheathed = (mode == CombatMode.SHEATHED);
        if (mode != CombatMode.DRAWN) {
            st.activeLockonTarget = null;
            st.lockonExpiryTick = -1L;
        }
    }

    public boolean requestDraw(UUID entityId, double effectiveAgi) {
        EntityCombatStance st = getOrCreate(entityId);
        if (st.mode == CombatMode.DRAWN || st.mode == CombatMode.DRAWING) {
            return false;
        }
        st.mode = CombatMode.DRAWING;
        st.transitionTicksRemaining = computeDrawTicks(effectiveAgi);
        st.explicitSheathed = false;
        return true;
    }

    public boolean requestSheathe(UUID entityId, double effectiveAgi) {
        EntityCombatStance st = getOrCreate(entityId);
        if (st.mode == CombatMode.SHEATHED || st.mode == CombatMode.SHEATHING) {
            return false;
        }
        st.mode = CombatMode.SHEATHING;
        st.transitionTicksRemaining = computeDrawTicks(effectiveAgi);
        st.activeLockonTarget = null;
        st.lockonExpiryTick = -1L;
        st.explicitSheathed = true;
        return true;
    }

    public boolean toggleDrawSheathe(UUID entityId, double effectiveAgi) {
        EntityCombatStance st = getOrCreate(entityId);
        if (st.mode == CombatMode.DRAWN || st.mode == CombatMode.DRAWING) {
            return requestSheathe(entityId, effectiveAgi);
        }
        return requestDraw(entityId, effectiveAgi);
    }

    public void tickEntity(UUID entityId, long serverTick) {
        EntityCombatStance st = stances.get(entityId);
        if (st == null) {
            return;
        }
        if ((st.mode == CombatMode.DRAWING || st.mode == CombatMode.SHEATHING) && st.transitionTicksRemaining > 0) {
            st.transitionTicksRemaining--;
            if (st.transitionTicksRemaining <= 0) {
                st.mode = (st.mode == CombatMode.DRAWING) ? CombatMode.DRAWN : CombatMode.SHEATHED;
            }
        }
        if (st.activeLockonTarget != null && st.lockonExpiryTick >= 0L && serverTick >= st.lockonExpiryTick) {
            st.activeLockonTarget = null;
            st.lockonExpiryTick = -1L;
        }
    }

    public boolean canInitiateAttack(UUID entityId, boolean strictDrawGate) {
        EntityCombatStance st = getOrCreate(entityId);
        if (st.mode == CombatMode.DRAWING || st.mode == CombatMode.SHEATHING) {
            return false;
        }
        if (strictDrawGate || st.explicitSheathed) {
            return st.mode == CombatMode.DRAWN;
        }
        return st.mode == CombatMode.DRAWN;
    }

    public boolean isTransitioning(UUID entityId) {
        EntityCombatStance st = stances.get(entityId);
        return st != null && (st.mode == CombatMode.DRAWING || st.mode == CombatMode.SHEATHING);
    }

    public boolean isDedicatedCombatActive(UUID entityId) {
        EntityCombatStance st = stances.get(entityId);
        return st != null && (st.mode == CombatMode.DRAWN || st.mode == CombatMode.DRAWING);
    }

    public boolean isLockedOn(UUID entityId, long currentServerTick) {
        EntityCombatStance st = stances.get(entityId);
        return st != null && st.activeLockonTarget != null && currentServerTick < st.lockonExpiryTick;
    }

    public S2cLockonResult validateLockon(
            UUID requesterId,
            C2sLockonQuery query,
            long currentServerTick,
            long currentEpisodeGenId,
            boolean sessionEligible,
            boolean staggered,
            double reqX,
            double reqEyeY,
            double reqZ,
            List<LockonCandidate> candidates
    ) {
        if (query == null) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, 0, currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_NO_TARGET);
        }
        if (!sessionEligible) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_NOT_ACCEPTED);
        }
        if (query.schemaVersion() != JointMotionSchema.SCHEMA_VERSION) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_SCHEMA_MISMATCH);
        }
        if (query.episodeGenId() != currentEpisodeGenId) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_STALE_EPISODE);
        }
        if (staggered) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_STAGGERED);
        }
        EntityCombatStance st = getOrCreate(requesterId);
        if (st.mode != CombatMode.DRAWN) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_NOT_COMBAT_MODE);
        }
        if (candidates == null || candidates.isEmpty()) {
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, CombatChannelConstants.REJECT_NO_TARGET);
        }

        double maxRange = Float.isFinite(query.maxRange()) && query.maxRange() > 0f
                ? Math.min(CombatBalanceConfig.LOCKON_MAX_RANGE_BLOCKS, query.maxRange())
                : CombatBalanceConfig.LOCKON_MAX_RANGE_BLOCKS;

        double yawRad = Math.toRadians(query.lookYaw());
        double pitchRad = Math.toRadians(query.lookPitch());
        double cosPitch = Math.cos(pitchRad);
        double lookX = -Math.sin(yawRad) * cosPitch;
        double lookY = -Math.sin(pitchRad);
        double lookZ = Math.cos(yawRad) * cosPitch;

        LockonCandidate best = null;
        double bestAngle = Double.POSITIVE_INFINITY;
        boolean sawOutOfRange = false;
        boolean sawNoLos = false;

        for (LockonCandidate c : candidates) {
            if (c == null || c.uuid() == null || c.uuid().equals(requesterId) || !c.alive()) {
                continue;
            }
            if (query.targetUuid() != null && !query.targetUuid().equals(c.uuid())) {
                continue;
            }
            double dx = c.x() - reqX;
            double dy = c.y() - reqEyeY;
            double dz = c.z() - reqZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > maxRange) {
                sawOutOfRange = true;
                continue;
            }
            if (!c.hasLos()) {
                sawNoLos = true;
                continue;
            }
            double invDist = dist > 1e-6 ? (1.0 / dist) : 1.0;
            double dot = (dx * invDist) * lookX + (dy * invDist) * lookY + (dz * invDist) * lookZ;
            double angleDeg = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
            double coneLimit = query.targetUuid() != null
                    ? CombatBalanceConfig.LOCKON_EXPLICIT_CONE_DEG
                    : CombatBalanceConfig.LOCKON_CONE_DEG;
            if (angleDeg <= coneLimit && angleDeg < bestAngle) {
                best = c;
                bestAngle = angleDeg;
            }
        }

        if (best == null) {
            int reason = sawNoLos ? CombatChannelConstants.REJECT_NO_LOS
                    : (sawOutOfRange ? CombatChannelConstants.REJECT_OUT_OF_RANGE : CombatChannelConstants.REJECT_NO_TARGET);
            return new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, query.querySeq(), currentEpisodeGenId,
                    null, false, 0, 0f, 0f, 0f, reason);
        }

        st.activeLockonTarget = best.uuid();
        st.lockonExpiryTick = currentServerTick + CombatBalanceConfig.LOCKON_CAMERA_RETURN_TICKS;
        return new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION,
                query.querySeq(),
                currentEpisodeGenId,
                best.uuid(),
                true,
                CombatBalanceConfig.LOCKON_CAMERA_RETURN_TICKS,
                (float) best.x(),
                (float) best.y(),
                (float) best.z(),
                CombatChannelConstants.REJECT_NONE
        );
    }

    public static List<LockonCandidate> collectPaperLockonCandidates(Player requester, double maxRange) {
        if (requester == null || requester.isDead()) {
            return List.of();
        }
        World world = requester.getWorld();
        Location eye = requester.getEyeLocation();
        double limit = Math.min(CombatBalanceConfig.LOCKON_MAX_RANGE_BLOCKS, Math.max(1.0, maxRange)) + 2.0;
        double limitSq = limit * limit;
        List<LockonCandidate> list = new ArrayList<>();
        for (LivingEntity le : world.getLivingEntities()) {
            if (le.getUniqueId().equals(requester.getUniqueId()) || le.isDead() || !isValidPaperLockonTarget(le)) {
                continue;
            }
            Location center = le.getLocation().add(0.0, le.getHeight() * 0.5, 0.0);
            if (center.distanceSquared(eye) > limitSq) {
                continue;
            }
            boolean los = world.lineOfSightExists(eye, center);
            list.add(new LockonCandidate(le.getUniqueId(), center.getX(), center.getY(), center.getZ(), true, los));
        }
        return list;
    }

    public static boolean isValidPaperLockonTarget(LivingEntity le) {
        if (le == null || le.isDead()) {
            return false;
        }
        if (le instanceof Villager || le instanceof WanderingTrader || le instanceof ArmorStand) {
            return false;
        }
        for (String tag : le.getScoreboardTags()) {
            if (tag != null && tag.startsWith("atlas_hamlet_npc_")) {
                return false;
            }
        }
        if (le instanceof Player || le instanceof Monster || le instanceof IronGolem || le instanceof Slime) {
            return true;
        }
        PersistentDataContainer pdc = le.getPersistentDataContainer();
        if (pdc.has(StarterZoneEntityTagger.KEY_ENTITY_KEY, PersistentDataType.STRING)
                || pdc.has(ArmorGradeResolver.KEY_ARMOR_GRADE, PersistentDataType.STRING)) {
            return true;
        }
        return !(le instanceof Animals);
    }

    public void resetForEpisode(UUID entityId) {
        EntityCombatStance st = stances.get(entityId);
        if (st != null) {
            st.activeLockonTarget = null;
            st.lockonExpiryTick = -1L;
            st.transitionTicksRemaining = 0;
            st.mode = defaultInitialMode;
            st.explicitSheathed = (defaultInitialMode == CombatMode.SHEATHED);
        }
    }

    public void resetAllForEpisode() {
        for (UUID id : stances.keySet()) {
            resetForEpisode(id);
        }
    }

    public void remove(UUID entityId) {
        if (entityId != null) {
            stances.remove(entityId);
        }
    }
}
