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

public final class UniformDelayCheck implements MacroCheck {
    private record TimerProfile(String name, long minMs, long maxMs, boolean teleportBased, boolean requirePitchDrop) {}

    private static final TimerProfile[] PROFILES = {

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
        List<Long> pitchDropSwingGapsMs = new ArrayList<>();
        for (EventTrack.SwingEdge e : track.eventTrack().swingEdges()) {

            if (!e.fromContinuousHold() && e.gapMs() >= 40L && e.gapMs() <= 3000L) {
                swingGapsMs.add(e.gapMs());
                if (e.pitch() >= 74.0f) {
                    pitchDropSwingGapsMs.add(e.gapMs());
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
                : (prof.requirePitchDrop() ? pitchDropSwingGapsMs : swingGapsMs);
            if (source.size() < 5) {
                continue;
            }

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
                    continue;
                }
                if (g >= lo && g <= hi) {
                    inBand.add(g);
                    int tb = (int) Math.round(g / 50.0);
                    tickCounts.merge(tb, 1, Integer::sum);
                } else if (g >= spikeLo && g <= spikeHi) {
                    exact2xSpikes++;
                } else {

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

            boolean hasUniformSpread = tickCounts.size() >= 2 && stdMs >= 16.0;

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
            return CheckHit.diagnostic(id(), MacroFamily.SHARED, MacroCategory.DELAY_TIMER, bestPrimaryScore, confidence, evidence);
        }

        if (auxSpikes >= 1 && auxProfileName != null) {
            double auxScore = Math.min(78.0, 52.0 + auxSpikes * 12.0);
            double auxConf = MathUtil.clamp(0.48 + auxSamples * 0.04, 0.0, 0.78);
            String evidence = String.format(
                Locale.ROOT,
                "[aux] 2x-truncation spike on %s (base=%d, spikes=%d)",
                auxProfileName, auxSamples, auxSpikes
            );
            return CheckHit.diagnostic(id(), MacroFamily.SHARED, MacroCategory.DELAY_TIMER, auxScore, auxConf, "[diag] " + evidence);
        }

        return CheckHit.none(id(), MacroFamily.SHARED, MacroCategory.DELAY_TIMER);
    }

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
