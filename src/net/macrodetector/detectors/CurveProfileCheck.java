package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;
import net.macrodetector.telemetry.TurnSegment;

public final class CurveProfileCheck implements MacroCheck {
    private static final double PEAK_MIN = 0.19;
    private static final double PEAK_MAX = 0.46;
    private static final int MIN_TURN_SAMPLES = 5;

    @Override
    public String id() {
        return "rotation.curve_profile";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        boolean quantized = track.isNetworkQuantized();
        List<EventTrack.TurnSummary> allTurns = new ArrayList<>(track.eventTrack().turnSummaries());
        Set<Long> seenStarts = new HashSet<>();
        for (EventTrack.TurnSummary ts : allTurns) {
            seenStarts.add(ts.startTick());
        }
        for (TurnSegment seg : track.extractTurnSegments(0.35, 12.0, MIN_TURN_SAMPLES)) {
            if (seenStarts.contains(seg.startTick())) {
                continue;
            }
            EventTrack.TurnSummary sum = EventTrack.analyzeTurn(
                seg.startTick(), seg.endTick(),
                seg.yawSteps(), seg.pitchSteps(),
                seg.totalDeltaYaw(), seg.totalDeltaPitch(),
                quantized
            );
            allTurns.add(new EventTrack.TurnSummary(
                sum.startTick(), sum.endTick(), sum.lengthTicks(),
                sum.totalDeltaYaw(), sum.totalDeltaPitch(),
                sum.bestProfileIdx(), sum.interiorCorr(), sum.interiorFitErr(),
                sum.dualAxisRatioErr(), sum.kSessionEstimate(),
                seg.monotonicYaw() && seg.monotonicPitch(),
                seg.overshootDeg(), sum.startSpeedRatio(), sum.gcdConformity(),
                sum.curveCorr(), sum.curveFitErr(), sum.curvePeakFrac()
            ));
        }

        int minMatched = Math.max(2, config.profileBLatticeMinMatchedTurns);
        if (allTurns.size() < minMatched) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        double corrMin = quantized
            ? Math.max(0.66, config.profileBCurveCorrelationMin - 0.12)
            : config.profileBCurveCorrelationMin;
        double fitErrMax = quantized
            ? config.profileBCurveMaxFitErr + 0.02
            : config.profileBCurveMaxFitErr;
        double overshootLimit = quantized ? 1.60 : 0.35;

        int considered = 0;
        int matched = 0;
        double corrSum = 0.0;
        double errSum = 0.0;
        double peakSum = 0.0;
        for (EventTrack.TurnSummary t : allTurns) {
            if (t.lengthTicks() < MIN_TURN_SAMPLES) {
                continue;
            }
            considered++;
            if (!t.monotonic() || t.overshootDeg() > overshootLimit) {
                continue;
            }
            if (t.curveCorr() < corrMin || t.curveFitErr() > fitErrMax) {
                continue;
            }
            if (t.curvePeakFrac() < PEAK_MIN || t.curvePeakFrac() > PEAK_MAX) {
                continue;
            }
            matched++;
            corrSum += t.curveCorr();
            errSum += t.curveFitErr();
            peakSum += t.curvePeakFrac();
        }

        if (considered == 0 || matched < minMatched) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        double avgCorr = corrSum / matched;
        double avgErr = errSum / matched;
        double avgPeak = peakSum / matched;
        double corrQ = MathUtil.clamp((avgCorr - corrMin) / Math.max(0.05, 0.98 - corrMin), 0.0, 1.0);
        double fitQ = MathUtil.clamp(1.0 - (avgErr / Math.max(0.02, fitErrMax)), 0.0, 1.0);
        double ratio = (double) matched / considered;
        double countQ = MathUtil.clamp(matched / 4.0, 0.0, 1.0);

        double score = corrQ * 32.0 + fitQ * 32.0 + ratio * 18.0 + countQ * 18.0;
        if (score <= 0.0) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }
        double confidence = MathUtil.clamp(0.52 + matched * 0.08 + corrQ * 0.14, 0.0, 0.97);
        String evidence = String.format(
            Locale.ROOT,
            "curve bell turns=%d/%d, r=%.2f, err=%.2f, peak=%.2f, z=%.2f%s",
            matched, considered, avgCorr, avgErr, avgPeak, PinnedConstants.PROFILE_B_BELL_Z,
            quantized ? ", net-quantized" : ""
        );
        return CheckHit.primary(
            id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION,
            score, confidence, evidence, "rotation.curve_profile"
        );
    }
}
