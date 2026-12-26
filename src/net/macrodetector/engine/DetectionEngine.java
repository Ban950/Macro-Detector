package net.macrodetector.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.macrodetector.detectors.MacroCheck;
import net.macrodetector.detectors.BezierRotationCheck;
import net.macrodetector.detectors.FarmingCadenceCheck;
import net.macrodetector.detectors.TargetLockCheck;
import net.macrodetector.detectors.MiningVeinHopCheck;
import net.macrodetector.detectors.AntiAfkMovementCheck;
import net.macrodetector.detectors.LookDownHealSnapCheck;
import net.macrodetector.detectors.CombatSwingCadenceCheck;
import net.macrodetector.detectors.UniformDelayCheck;
import net.macrodetector.detectors.EtherwarpCadenceCheck;
import net.macrodetector.detectors.FarmingLaneLockCheck;
import net.macrodetector.detectors.FishingBiteCadenceCheck;
import net.macrodetector.detectors.MouseWiggleCheck;
import net.macrodetector.detectors.PostTeleportRealignmentCheck;
import net.macrodetector.detectors.RotationKinematicsCheck;
import net.macrodetector.detectors.SneakQuantizationCheck;
import net.macrodetector.model.CheckHit;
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
            // Kinematic 4.1.17-beta 1:1 source-verified PRNG & invariant detectors (11)
            new RotationKinematicsCheck(),
            new MouseWiggleCheck(),
            new FarmingLaneLockCheck(),
            new LookDownHealSnapCheck(),
            new EtherwarpCadenceCheck(),
            new FishingBiteCadenceCheck(),
            new CombatSwingCadenceCheck(),
            new SneakQuantizationCheck(),
            new PostTeleportRealignmentCheck(),
            new UniformDelayCheck(),
            new AntiAfkMovementCheck(),
            // Heuristic heuristic behavioral detectors (4, pending Heuristic source/JAR)
            new BezierRotationCheck(),
            new MiningVeinHopCheck(),
            new FarmingCadenceCheck(),
            new TargetLockCheck()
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

    /**
     * Evaluates all tracked players and returns newly alerted assessments.
     */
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
        double kinematicInv = 1.0;
        double heuristicInv = 1.0;
        int kinematicPrimaryHits = 0;
        int heuristicPrimaryHits = 0;

        for (MacroCheck check : this.checks) {
            CheckHit hit = check.evaluate(track, this.config);
            if (!hit.triggered()) {
                continue;
            }
            allHits.add(hit);
            if (hit.auxiliary()) {
                auxHits.add(hit);
                continue;
            }
            double p = Math.max(0.0, Math.min(0.95, hit.weightedScore() / 100.0));
            if (hit.family() == MacroFamily.KINEMATIC) {
                kinematicInv *= (1.0 - p);
                kinematicPrimaryHits++;
            } else if (hit.family() == MacroFamily.HEURISTIC) {
                heuristicInv *= (1.0 - p);
                heuristicPrimaryHits++;
            } else {
                kinematicInv *= (1.0 - p * 0.7);
                heuristicInv *= (1.0 - p * 0.7);
            }
        }

        // Auxiliary/opportunistic signals (e.g. ForagingSneakTimer k*20t, standalone DelayTimer 2x spike)
        // are always preserved in PlayerAssessment.hits() for /md inspect, and act ONLY as corroboration
        // boosters on alert score when at least 1 primary check for the same family already fired.
        double kinematicAuxBoost = 0.0;
        double heuristicAuxBoost = 0.0;
        for (CheckHit aux : auxHits) {
            double boost = Math.min(12.0, aux.weightedScore() * 0.22);
            if (aux.family() == MacroFamily.KINEMATIC && kinematicPrimaryHits >= 1) {
                kinematicAuxBoost = Math.min(18.0, kinematicAuxBoost + boost);
            } else if (aux.family() == MacroFamily.HEURISTIC && heuristicPrimaryHits >= 1) {
                heuristicAuxBoost = Math.min(18.0, heuristicAuxBoost + boost);
            }
        }

        // Sort primary hits first (by weightedScore desc), then auxiliary hits
        allHits.sort((a, b) -> {
            if (a.auxiliary() != b.auxiliary()) {
                return a.auxiliary() ? 1 : -1;
            }
            return Double.compare(b.weightedScore(), a.weightedScore());
        });

        double kinematicScore = (1.0 - kinematicInv) * 100.0;
        double heuristicScore = (1.0 - heuristicInv) * 100.0;

        // Multi-check corroboration boost when 2+ primary checks for the same family fire together
        if (kinematicPrimaryHits >= 2) {
            kinematicScore = Math.min(99.5, kinematicScore + 6.0);
        }
        if (heuristicPrimaryHits >= 2) {
            heuristicScore = Math.min(99.5, heuristicScore + 6.0);
        }

        // Apply auxiliary corroboration boosters (only non-zero when >= 1 primary hit fired)
        if (kinematicAuxBoost > 0.0) {
            kinematicScore = Math.min(99.5, kinematicScore + kinematicAuxBoost);
        }
        if (heuristicAuxBoost > 0.0) {
            heuristicScore = Math.min(99.5, heuristicScore + heuristicAuxBoost);
        }

        // Smooth temporal score decay when a player's most recent behavioral event ages past 4 minutes
        double decay = computeDecayMultiplier(track, currentTick);
        kinematicScore *= decay;
        heuristicScore *= decay;

        double overall = Math.max(kinematicScore, heuristicScore);
        MacroFamily primaryFamily;
        if (overall < 20.0) {
            primaryFamily = MacroFamily.NONE;
        } else if (Math.abs(kinematicScore - heuristicScore) <= 8.0 && kinematicScore >= 40.0 && heuristicScore >= 40.0) {
            primaryFamily = MacroFamily.SHARED;
        } else {
            primaryFamily = kinematicScore >= heuristicScore ? MacroFamily.KINEMATIC : MacroFamily.HEURISTIC;
        }

        MacroCategory primaryCategory = MacroCategory.ROTATION;
        for (CheckHit h : allHits) {
            if (!h.auxiliary()) {
                primaryCategory = h.category();
                break;
            }
        }

        return new PlayerAssessment(
            track.uuid(),
            track.playerName(),
            kinematicScore,
            heuristicScore,
            overall,
            primaryFamily,
            primaryCategory,
            List.copyOf(allHits),
            track.size(),
            currentTick
        );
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
