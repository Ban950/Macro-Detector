package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class EtherwarpCadenceCheck implements MacroCheck {
    @Override
    public String id() {
        return "etherwarp.cadence";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.TeleportEvent> tps = track.eventTrack().teleportEvents();
        if (tps.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.ETHERWARP);
        }

        int sneakedCollinearWarps = 0;
        int continuousSneakChainWarps = 0;
        int retryDelayMatches = 0;
        List<Integer> postWarpTurnDelays = new ArrayList<>();

        int unsneakedCollinearWarps = 0;
        int pathNormalBandHits = 0;
        int pathAggressiveBandHits = 0;
        List<Long> unsneakedGapsMs = new ArrayList<>();

        for (EventTrack.TeleportEvent tp : tps) {
            if (tp.lookDot() < 0.85 || tp.dist() < 4.5 || tp.dist() > 62.0) {
                continue;
            }
            if (tp.sneakHeldAtTp() && tp.sneakTicksBefore() >= 1) {
                sneakedCollinearWarps++;

                if (tp.sneakHeldAfter()
                    || (tp.sneakTicksBefore() >= 10 && tp.nextTurnDelayTicks() >= 1 && tp.nextTurnDelayTicks() <= 4)) {
                    continuousSneakChainWarps++;
                }
                if (tp.nextTurnDelayTicks() >= 1 && tp.nextTurnDelayTicks() <= 5) {
                    postWarpTurnDelays.add(tp.nextTurnDelayTicks());
                }
                if (tp.gapFromPrevTpMs() >= 950L && tp.gapFromPrevTpMs() <= 1600L) {
                    retryDelayMatches++;
                }
            } else if (!tp.sneakHeldAtTp() && tp.sneakTicksBefore() == 0) {
                unsneakedCollinearWarps++;
                if (tp.gapFromPrevTpMs() > 0L && tp.gapFromPrevTpMs() <= 600L) {
                    unsneakedGapsMs.add(tp.gapFromPrevTpMs());
                    if (tp.gapFromPrevTpMs() >= 220L && tp.gapFromPrevTpMs() <= 410L) {
                        pathNormalBandHits++;
                    } else if (tp.gapFromPrevTpMs() >= 40L && tp.gapFromPrevTpMs() <= 110L) {
                        pathAggressiveBandHits++;
                    }
                }
            }
        }

        double sneakScore = 0.0;
        if (sneakedCollinearWarps >= 2) {
            double avgTurnDelay = postWarpTurnDelays.isEmpty() ? 10.0 : MathUtil.meanList(postWarpTurnDelays);
            boolean immediateTurns = postWarpTurnDelays.size() >= 2 && avgTurnDelay <= 3.5;
            if (continuousSneakChainWarps >= 2 || immediateTurns) {
                sneakScore += Math.min(1.0, sneakedCollinearWarps / 4.0) * 42.0;
                sneakScore += Math.min(1.0, continuousSneakChainWarps / 2.0) * 30.0;
                sneakScore += MathUtil.clamp((4.5 - avgTurnDelay) / 3.5, 0.0, 1.0) * 22.0;
                if (retryDelayMatches > 0) {
                    sneakScore = Math.min(100.0, sneakScore + 8.0);
                }
            }
        }

        double pathScore = 0.0;
        if (unsneakedCollinearWarps >= 3 && unsneakedGapsMs.size() >= 2) {
            int bandHits = Math.max(pathNormalBandHits, pathAggressiveBandHits);
            double bandRatio = (double) bandHits / unsneakedGapsMs.size();
            double gapCv = MathUtil.coefficientOfVariation(unsneakedGapsMs);
            if (bandRatio >= 0.75 && gapCv <= 0.30) {
                pathScore += Math.min(1.0, unsneakedCollinearWarps / 5.0) * 40.0;
                pathScore += bandRatio * 35.0;
                pathScore += MathUtil.clamp((0.35 - gapCv) / 0.35, 0.0, 1.0) * 25.0;
            }
        }

        double score = Math.max(sneakScore, pathScore);
        if (score <= 0.0) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.ETHERWARP);
        }

        int totalMatched = Math.max(sneakedCollinearWarps, unsneakedCollinearWarps);
        double confidence = MathUtil.clamp(0.48 + totalMatched * 0.13, 0.0, 0.95);
        String mode = sneakScore >= pathScore ? "chain-sneak" : (pathAggressiveBandHits >= pathNormalBandHits ? "path-aggro" : "path-normal");
        String evidence = String.format(
            Locale.ROOT,
            "mode=%s, sneakWarps=%d(cont=%d), pathWarps=%d, turnDelay=%.1ft",
            mode, sneakedCollinearWarps, continuousSneakChainWarps, unsneakedCollinearWarps,
            postWarpTurnDelays.isEmpty() ? -1.0 : MathUtil.meanList(postWarpTurnDelays)
        );
        return CheckHit.primary(id(), MacroFamily.PROFILE_A, MacroCategory.ETHERWARP, score, confidence, evidence, "etherwarp.cadence");
    }
}
