package net.macrodetector.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.macrodetector.detectors.MacroCheck;
import net.macrodetector.detectors.AntiAfkMovementCheck;
import net.macrodetector.detectors.CombatSwingCadenceCheck;
import net.macrodetector.detectors.EtherwarpCadenceCheck;
import net.macrodetector.detectors.FarmingLaneLockCheck;
import net.macrodetector.detectors.FishingBiteCadenceCheck;
import net.macrodetector.detectors.HealAngleSnapCheck;
import net.macrodetector.detectors.MouseWiggleCheck;
import net.macrodetector.detectors.RowDelayCheck;
import net.macrodetector.detectors.CastDelayCheck;
import net.macrodetector.detectors.EndpointSnapCheck;
import net.macrodetector.detectors.CurveProfileCheck;
import net.macrodetector.detectors.WarpDelayCheck;
import net.macrodetector.detectors.PostTeleportRealignmentCheck;
import net.macrodetector.detectors.RotationCurveCheck;
import net.macrodetector.detectors.SneakQuantizationCheck;
import net.macrodetector.detectors.UniformDelayCheck;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.EvidenceTier;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.PlayerTrack;

public final class DetectionEngine {
    private final DetectorConfig config;
    private final List<MacroCheck> checks;
    private final Map<UUID, PlayerTrack> tracks = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerAssessment> assessments = new ConcurrentHashMap<>();

    public DetectionEngine(DetectorConfig config) {
        this.config = config;
        this.checks = List.of(

            new RotationCurveCheck(),
            new MouseWiggleCheck(),
            new HealAngleSnapCheck(),
            new EtherwarpCadenceCheck(),
            new CombatSwingCadenceCheck(),
            new PostTeleportRealignmentCheck(),
            new FishingBiteCadenceCheck(),
            new SneakQuantizationCheck(),

            new CurveProfileCheck(),
            new EndpointSnapCheck(),
            new WarpDelayCheck(),
            new CastDelayCheck(),
            new RowDelayCheck(),

            new UniformDelayCheck(),
            new AntiAfkMovementCheck(),
            new FarmingLaneLockCheck()
        );
    }

    public DetectorConfig config() {
        return this.config;
    }

    public List<MacroCheck> checks() {
        return this.checks;
    }

    public void recordSample(UUID uuid, String playerName, TickSample sample) {
        PlayerTrack track = this.tracks.computeIfAbsent(uuid, id -> new PlayerTrack(id, playerName));
        track.setPlayerName(playerName);
        track.add(sample);
    }

    public PlayerTrack getTrack(UUID uuid) {
        return this.tracks.get(uuid);
    }

    public PlayerAssessment getAssessment(UUID uuid) {
        return this.assessments.get(uuid);
    }

    public PlayerTrack findTrackByName(String name) {
        for (PlayerTrack t : this.tracks.values()) {
            if (t.playerName().equalsIgnoreCase(name)) {
                return t;
            }
        }
        return null;
    }

    public PlayerAssessment findAssessmentByName(String name) {
        for (PlayerAssessment a : this.assessments.values()) {
            if (a.playerName().equalsIgnoreCase(name)) {
                return a;
            }
        }
        return null;
    }

    public Collection<PlayerAssessment> allAssessments() {
        return this.assessments.values();
    }

    public List<PlayerAssessment> flaggedAssessments(double minScore) {
        List<PlayerAssessment> out = new ArrayList<>();
        for (PlayerAssessment a : this.assessments.values()) {
            if (a.overallScore() >= minScore) {
                out.add(a);
            }
        }
        out.sort(Comparator.comparingDouble(PlayerAssessment::overallScore).reversed());
        return out;
    }

    public List<PlayerAssessment> topAssessments(int limit) {
        List<PlayerAssessment> out = new ArrayList<>(this.assessments.values());
        out.sort(Comparator.comparingDouble(PlayerAssessment::overallScore).reversed());
        if (out.size() > limit) {
            return new ArrayList<>(out.subList(0, limit));
        }
        return out;
    }

    public int trackedCount() {
        return this.tracks.size();
    }

    public void resetAll() {
        this.tracks.clear();
        this.assessments.clear();
    }

    public boolean resetPlayer(String name) {
        PlayerTrack t = findTrackByName(name);
        if (t == null) {
            return false;
        }
        this.tracks.remove(t.uuid());
        this.assessments.remove(t.uuid());
        return true;
    }

    public void pruneStale(long currentTick) {
        List<UUID> stale = new ArrayList<>();
        for (PlayerTrack t : this.tracks.values()) {
            if (currentTick - t.lastSeenTick() > this.config.staleTrackExpiryTicks) {
                stale.add(t.uuid());
            }
        }
        for (UUID id : stale) {
            this.tracks.remove(id);
            this.assessments.remove(id);
        }
    }

    public List<PlayerAssessment> evaluateAll(long currentTick) {
        List<PlayerAssessment> newlyAlerted = new ArrayList<>();
        for (PlayerTrack track : this.tracks.values()) {
            PlayerAssessment assessment = evaluateTrack(track, currentTick);
            this.assessments.put(track.uuid(), assessment);
            if (assessment.isFlagged(this.config.alertThreshold)
                && (currentTick - track.lastAlertTick()) >= this.config.alertCooldownTicks) {
                track.markAlerted(currentTick);
                newlyAlerted.add(assessment);
            }
        }
        return newlyAlerted;
    }

    public PlayerAssessment evaluateTrack(PlayerTrack track, long currentTick) {
        List<CheckHit> allHits = new ArrayList<>();
        List<CheckHit> auxHits = new ArrayList<>();
        double profileAInv = 1.0;
        double profileBInv = 1.0;
        Set<String> profileAMechs = new LinkedHashSet<>();
        Set<String> profileBMechs = new LinkedHashSet<>();

        for (MacroCheck check : this.checks) {
            CheckHit hit = check.evaluate(track, this.config);
            if (!hit.triggered()) {
                continue;
            }
            allHits.add(hit);
            if (hit.tier() == EvidenceTier.DIAGNOSTIC) {
                continue;
            }
            if (hit.tier() == EvidenceTier.AUXILIARY_EXACT) {
                auxHits.add(hit);
                continue;
            }

            String mech = mechanism(hit);
            if (hit.family() == MacroFamily.PROFILE_A) {
                profileAInv *= (1.0 - Math.max(0.0, Math.min(0.95, hit.weightedScore() / 100.0)));
                profileAMechs.add(mech);
            } else if (hit.family() == MacroFamily.PROFILE_B) {
                profileBInv *= (1.0 - Math.max(0.0, Math.min(0.95, hit.weightedScore() / 100.0)));
                profileBMechs.add(mech);
            }
        }

        double profileAAuxBoost = 0.0;
        double profileBAuxBoost = 0.0;
        for (CheckHit aux : auxHits) {
            double boost = Math.min(12.0, aux.weightedScore() * 0.22);
            if (aux.family() == MacroFamily.PROFILE_A && !profileAMechs.isEmpty()) {
                profileAAuxBoost = Math.min(18.0, profileAAuxBoost + boost);
            } else if (aux.family() == MacroFamily.PROFILE_B && !profileBMechs.isEmpty()) {
                profileBAuxBoost = Math.min(18.0, profileBAuxBoost + boost);
            }
        }

        allHits.sort((a, b) -> {
            int ta = tierRank(a.tier());
            int tb = tierRank(b.tier());
            if (ta != tb) {
                return Integer.compare(ta, tb);
            }
            return Double.compare(b.weightedScore(), a.weightedScore());
        });

        double profileAScore = (1.0 - profileAInv) * 100.0;
        double profileBScore = (1.0 - profileBInv) * 100.0;
        if (profileAMechs.size() >= 2) {
            profileAScore = Math.min(99.5, profileAScore + 6.0);
        }
        if (profileBMechs.size() >= 2) {
            profileBScore = Math.min(99.5, profileBScore + 6.0);
        }
        if (profileAAuxBoost > 0.0) {
            profileAScore = Math.min(99.5, profileAScore + profileAAuxBoost);
        }
        if (profileBAuxBoost > 0.0) {
            profileBScore = Math.min(99.5, profileBScore + profileBAuxBoost);
        }

        double decay = computeDecayMultiplier(track, currentTick);
        profileAScore *= decay;
        profileBScore *= decay;
        double overall = Math.max(profileAScore, profileBScore);

        MacroFamily primaryFamily;
        if (overall < 20.0) {
            primaryFamily = MacroFamily.NONE;
        } else if (profileAMechs.size() >= 2 && profileBMechs.size() >= 2
            && Math.abs(profileAScore - profileBScore) <= 8.0
            && profileAScore >= 40.0 && profileBScore >= 40.0) {
            primaryFamily = MacroFamily.SHARED;
        } else {
            primaryFamily = profileAScore >= profileBScore ? MacroFamily.PROFILE_A : MacroFamily.PROFILE_B;
        }

        MacroCategory primaryCategory = MacroCategory.ROTATION;
        for (CheckHit h : allHits) {
            if (h.tier() == EvidenceTier.PRIMARY_EXACT) {
                primaryCategory = h.category();
                break;
            }
        }

        boolean profileAFlag = profileAMechs.size() >= 2 && profileAScore >= this.config.alertThreshold;
        boolean profileBFlag = profileBMechs.size() >= 2 && profileBScore >= this.config.alertThreshold;
        boolean flagged = profileAFlag || profileBFlag;
        String flagReason = "";
        if (profileAFlag && profileBFlag) {
            flagReason = "ProfileA[" + String.join(", ", profileAMechs) + "] | ProfileB["
                + String.join(", ", profileBMechs) + "]";
        } else if (profileAFlag) {
            flagReason = "ProfileA[" + String.join(", ", profileAMechs) + "]";
        } else if (profileBFlag) {
            flagReason = "ProfileB[" + String.join(", ", profileBMechs) + "]";
        }

        return new PlayerAssessment(
            track.uuid(),
            track.playerName(),
            profileAScore,
            profileBScore,
            overall,
            primaryFamily,
            primaryCategory,
            List.copyOf(allHits),
            track.size(),
            currentTick,
            flagged,
            flagReason,
            profileAMechs.size(),
            profileBMechs.size()
        );
    }

    private static String mechanism(CheckHit hit) {
        String m = hit.mechanismClass();
        return (m == null || m.isBlank()) ? hit.checkId() : m;
    }

    private static int tierRank(EvidenceTier tier) {
        return switch (tier) {
            case PRIMARY_EXACT -> 0;
            case AUXILIARY_EXACT -> 1;
            case DIAGNOSTIC -> 2;
        };
    }

    private double computeDecayMultiplier(PlayerTrack track, long currentTick) {
        long latestEv = track.eventTrack().latestEventTick();
        if (latestEv < 0) {
            return 1.0;
        }
        long age = currentTick - latestEv;
        if (age <= this.config.decayFullWeightTicks) {
            return 1.0;
        }
        if (age >= this.config.decayMaxHorizonTicks) {
            return 0.25;
        }
        double span = Math.max(1.0, (double) (this.config.decayMaxHorizonTicks - this.config.decayFullWeightTicks));
        double frac = (double) (age - this.config.decayFullWeightTicks) / span;
        return 1.0 - 0.75 * frac;
    }
}
