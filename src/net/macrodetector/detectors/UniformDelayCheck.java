package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta DelayTimer + DelayTimerJitterParams:
 * - Evaluates inter-action intervals against the EXACT 50ms MC tick-quantized probability
 *   distribution of Uniform[minMs, maxMs) across verified Kinematic DelayTimers:
 *   Hyperion FAST (140-210), NORMAL (240-330), SLOW (310-410),
 *   PathEtherwarp NORMAL (240-360), AGGRESSIVE (40-80),
 *   Pest FAST (450-650), SLOW (1000-1250), AxeThrow (1050-1300).
 * - Counts sub-minimum gaps (< lo) and forbidden-gap hits as out-of-bounds so random/geometric
 *   human clicking cannot match.
 * - Opportunistic high-confidence booster for DelayTimer's Kotlin (long) truncation bug:
 *   targetDelayMs * (long) Random.nextDouble(1.0, 2.0..2.5) produces rare (0.5%-2%) EXACT 2x spikes
 *   with zero values in the intermediate (maxMs, 2*minMs) gap.
 *   Standalone 2x spike without a full uniform burst emits CheckHit.auxiliary(...) (corroborator only).
 */
public final class UniformDelayCheck implements MacroCheck {
    private record TimerProfile(String name, long minMs, long maxMs, boolean teleportBased, boolean requireLookDown) {}

    private static final TimerProfile[] PROFILES = {
        // Hyperion DelayTimers only fire while looking down (GhostAutokillingHyperionTask 90 deg / GhostHealingTask 75-85 deg)
        new TimerProfile("hyperion-fast",   140L,  210L, false, true),
        new TimerProfile("hyperion-normal", 240L,  330L, false, true),
        new TimerProfile("hyperion-slow",   310L,  410L, false, true),
        new TimerProfile("pest-fast",       450L,  650L, false, false),
        new TimerProfile("pest-slow",      1000L, 1250L, false, false),
        new TimerProfile("axethrow",       1050L, 1300L, false, false),
        new TimerProfile("pathew-normal",   240L,  360L, true,  false),
        new TimerProfile("pathew-aggro",     40L,   80L, true,  false)
    };

    @Override
    public String id() {
        return "timing.uniform_delay";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<Long> swingGapsMs = new ArrayList<>();
        List<Long> lookDownSwingGapsMs = new ArrayList<>();
        for (EventTrack.SwingEdge e : track.eventTrack().swingEdges()) {
            // Exclude continuous left-click hold wraps (mining/farming held swing every 5-6t)
            if (!e.fromContinuousHold() && e.gapMs() >= 40L && e.gapMs() <= 3000L) {
                swingGapsMs.add(e.gapMs());
                if (e.pitch() >= 74.0f) {
                    lookDownSwingGapsMs.add(e.gapMs());
                }
            }
        }

        List<Long> tpGapsMs = new ArrayList<>();
        for (EventTrack.TeleportEvent tp : track.eventTrack().teleportEvents()) {
            if (!tp.sneakHeldAtTp() && tp.gapFromPrevTpMs() >= 35L && tp.gapFromPrevTpMs() <= 1000L) {
                tpGapsMs.add(tp.gapFromPrevTpMs());
            }
        }

        String bestProfileName = null;
        double bestPrimaryScore = 0.0;
        double bestTv = 1.0;
        int bestInBand = 0;
        int bestTotal = 0;
        int bestSpikes = 0;

        String auxProfileName = null;
        int auxSpikes = 0;
        int auxSamples = 0;

        for (TimerProfile prof : PROFILES) {
            List<Long> source = prof.teleportBased()
                ? tpGapsMs
                : (prof.requireLookDown() ? lookDownSwingGapsMs : swingGapsMs);
            if (source.size() < 5) {
                continue;
            }

            // Exact 50ms MC tick support for Uniform[minMs, maxMs):
            // A delay r in [minMs, maxMs) triggers on tick k = ceil(r / 50) (or +1 tick if strictly >)
            int minTick = Math.max(1, (int) Math.ceil(prof.minMs() / 50.0));
            int maxTick = Math.max(minTick, (int) Math.ceil(prof.maxMs() / 50.0));
            long lo = Math.max(35L, minTick * 50L - 25L);
            long hi = maxTick * 50L + 35L;
            long spikeLo = Math.max(hi + 15L, prof.minMs() * 2L - 30L);
            long spikeHi = (long) Math.ceil((prof.maxMs() * 2.0) / 50.0) * 50L + 40L;

            List<Long> inBand = new ArrayList<>();
            Map<Integer, Integer> tickCounts = new HashMap<>();
            int exact2xSpikes = 0;
            int outOfBounds = 0;

            for (long g : source) {
                if (g > spikeHi + 250L) {
                    continue; // inter-engagement pause
                }
                if (g >= lo && g <= hi) {
                    inBand.add(g);
                    int tb = (int) Math.round(g / 50.0);
                    tickCounts.merge(tb, 1, Integer::sum);
                } else if (g >= spikeLo && g <= spikeHi) {
                    exact2xSpikes++;
                } else {
                    // Both sub-minimum (< lo) and intermediate forbidden-gap (hi..spikeLo) count as out-of-bounds
                    outOfBounds++;
                }
            }

            int relevant = inBand.size() + exact2xSpikes + outOfBounds;
            if (relevant < 5) {
                continue;
            }

            double inBandFrac = (double) inBand.size() / relevant;
            double outOfBoundsFrac = (double) outOfBounds / relevant;
            double spikeFrac = (double) exact2xSpikes / relevant;
            double stdMs = MathUtil.stdDevList(inBand);
            // Guard against continuous left-click hold (constant 250ms/300ms -> 1 bucket, std ~= 0)
            boolean hasUniformSpread = tickCounts.size() >= 2 && stdMs >= 16.0;

            // Rare 2x truncation spike (Kinematic p in [0.005, 0.02], allow up to 12% in small finite bursts)
            boolean cleanRare2xSpike = exact2xSpikes >= 1
                && spikeFrac <= 0.12
                && outOfBoundsFrac <= 0.05
                && inBand.size() >= 4
                && hasUniformSpread;

            if (cleanRare2xSpike) {
                if (exact2xSpikes > auxSpikes || (exact2xSpikes == auxSpikes && inBand.size() > auxSamples)) {
                    auxProfileName = prof.name();
                    auxSpikes = exact2xSpikes;
                    auxSamples = inBand.size();
                }
            }

            if (relevant >= 8 && (inBandFrac + (cleanRare2xSpike ? spikeFrac : 0.0)) >= 0.88
                && outOfBoundsFrac <= 0.10 && hasUniformSpread) {
                // Compare empirical discrete 50ms-tick distribution against exact analytical tick PMF of Uniform[minMs, maxMs)
                double tvDist = discreteUniformTotalVariation(tickCounts, inBand.size(), prof.minMs(), prof.maxMs(), minTick, maxTick);
                if (tvDist <= 0.26) {
                    double score = 0.0;
                    score += MathUtil.clamp((inBandFrac - 0.78) / 0.22, 0.0, 1.0) * 40.0;
                    score += MathUtil.clamp((0.32 - tvDist) / 0.26, 0.0, 1.0) * 38.0;
                    score += Math.min(1.0, (tickCounts.size() - 1) / 2.0) * 12.0;
                    if (cleanRare2xSpike) {
                        score = Math.min(100.0, score + 18.0);
                    }
                    if (score > bestPrimaryScore) {
                        bestPrimaryScore = score;
                        bestProfileName = prof.name();
                        bestTv = tvDist;
                        bestInBand = inBand.size();
                        bestTotal = relevant;
                        bestSpikes = cleanRare2xSpike ? exact2xSpikes : 0;
                    }
                }
            }
        }

        if (bestPrimaryScore > 0.0) {
            double confidence = MathUtil.clamp(
                0.52 + Math.min(0.30, bestTotal * 0.020) + (bestSpikes > 0 ? 0.14 : 0.0),
                0.0, 0.96
            );
            String evidence = String.format(
                Locale.ROOT,
                "profile=%s, inBand=%d/%d, TV=%.2f, 2xSpikes=%d",
                bestProfileName, bestInBand, bestTotal, bestTv, bestSpikes
            );
            return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.DELAY_TIMER, bestPrimaryScore, confidence, evidence, false);
        }

        // Opportunistic standalone 2x truncation spike -> AUXILIARY corroborator only
        if (auxSpikes >= 1 && auxProfileName != null) {
            double auxScore = Math.min(78.0, 52.0 + auxSpikes * 12.0);
            double auxConf = MathUtil.clamp(0.48 + auxSamples * 0.04, 0.0, 0.78);
            String evidence = String.format(
                Locale.ROOT,
                "[aux] 2x-truncation spike on %s (base=%d, spikes=%d)",
                auxProfileName, auxSamples, auxSpikes
            );
            return CheckHit.auxiliary(id(), MacroFamily.KINEMATIC, MacroCategory.DELAY_TIMER, auxScore, auxConf, evidence);
        }

        return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.DELAY_TIMER);
    }

    /**
     * Computes Total Variation distance 0.5 * sum_k |P_emp(k) - P_exp(k)| between observed 50ms-tick counts
     * and the exact analytical tick-quantized PMF of Uniform[minMs, maxMs).
     */
    private static double discreteUniformTotalVariation(
        Map<Integer, Integer> counts,
        int total,
        long minMs,
        long maxMs,
        int minTick,
        int maxTick
    ) {
        if (total <= 0 || maxMs <= minMs) {
            return 1.0;
        }
        double width = (double) (maxMs - minMs);
        double tv = 0.0;
        for (int k = minTick - 1; k <= maxTick + 1; k++) {
            double bucketLo = Math.max((double) minMs, (k - 1) * 50.0);
            double bucketHi = Math.min((double) maxMs, k * 50.0);
            double expectedP = bucketHi > bucketLo ? (bucketHi - bucketLo) / width : 0.0;
            double empP = counts.getOrDefault(k, 0) / (double) total;
            tv += Math.abs(empP - expectedP);
        }
        return 0.5 * tv;
    }
}
