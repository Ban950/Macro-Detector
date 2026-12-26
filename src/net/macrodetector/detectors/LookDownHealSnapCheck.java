package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.PlayerTrack;

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta:
 * 1. GhostHealingTask ("AutoHeal Look Down"):
 *    - Pre-pitch hotbar weapon swap, fast AOF=0.5 + a-h rolling-average ramp down to pitch in [75, 85) deg
 *      with optional +/-10 deg yaw offset, right-click/Hyperion teleport, optional 2-stack heal (nextInt(2, 3)),
 *      and slot restore WITHOUT requiring exact return to pre-heal angles.
 * 2. GhostAutokillingHyperionTask:
 *    - Exact 90.0 deg look-down lock + weapon swap + DelayTimer-bounded right-click/swing bursts
 *      (FAST 140-210ms, NORMAL 240-330ms, SLOW 310-410ms).
 */
public final class LookDownHealSnapCheck implements MacroCheck {
    @Override
    public String id() {
        return "heal.lookdown_snap";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int n = track.size();
        if (n < 16) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.AUTOHEAL);
        }

        boolean quantized = track.isNetworkQuantized();
        double pitchMin = quantized ? 73.0 : 74.5;
        double pitchMax = quantized ? 86.5 : 85.5;
        double lock90Min = quantized ? 88.0 : 89.3;

        int ghostHealMatches = 0;
        int returnMatches = 0;
        int hyperion90Bursts = 0;
        double bestReturnErr = 999.0;

        // 1. Scan for GhostHealingTask [75, 85) look-down heals (and legacy return snaps)
        for (int i = 2; i < n - 3; i++) {
            TickSample bottom = track.get(i);
            boolean inGhostBand = bottom.pitch() >= pitchMin && bottom.pitch() <= pitchMax;
            boolean inLegacy90Band = bottom.pitch() >= lock90Min;
            if (!inGhostBand && !inLegacy90Band) {
                continue;
            }

            // Look back up to 12 ticks to find the TRUE pre-descent baseline angle (pitch < 55 deg and
            // no longer descending into the snap) with monotonic descent throughout the look-down.
            int preIdx = -1;
            boolean monotonicDown = true;
            for (int b = 1; b <= 12 && (i - b) >= 0; b++) {
                TickSample s = track.get(i - b);
                TickSample next = track.get(i - b + 1);
                if (next.pitch() - s.pitch() < -0.6f) {
                    monotonicDown = false;
                    break;
                }
                if (s.pitch() < 55.0f) {
                    preIdx = i - b;
                    // Keep stepping back if the tick before s is also part of the same rapid descent
                    if ((i - b - 1) >= 0) {
                        TickSample prevOfS = track.get(i - b - 1);
                        if (s.pitch() - prevOfS.pitch() > 3.0f && prevOfS.pitch() < s.pitch()) {
                            continue;
                        }
                    }
                    break;
                }
            }
            if (preIdx < 0 || !monotonicDown) {
                continue;
            }

            TickSample pre = track.get(preIdx);
            double yawShift = Math.abs(TickSample.deltaYaw(pre.yaw(), bottom.yaw()));
            if (yawShift > 14.0) {
                continue;
            }

            // Identify the true original combat item held BEFORE swapping to the healing weapon at bottom.
            // A legit player who swaps pickaxe->sword and keeps holding sword must NEVER satisfy slotRestored.
            String bottomItem = bottom.heldItemId();
            String origItem = bottomItem;
            boolean preWeaponSwap = false;
            int swapCheckStart = Math.max(0, preIdx - 3);
            for (int k = i - 1; k >= swapCheckStart; k--) {
                String item = track.get(k).heldItemId();
                if (!item.equals(bottomItem)) {
                    origItem = item;
                    preWeaponSwap = true;
                    break;
                }
            }

            // Look ahead 0..14 ticks for heal action (swing, short Hyperion teleport, or 2-stack heal)
            // + TRUE slot restore back to origItem (!= bottomItem) OR smooth return to pre-heal angle
            boolean actionAtBottom = false;
            boolean slotRestored = false;
            boolean exactReturn = false;
            double returnErr = 999.0;
            int advanceTo = i + 2;

            for (int f = 0; f <= 14 && (i + f) < n; f++) {
                TickSample cur = track.get(i + f);
                if (f <= 5) {
                    if (cur.swinging() || cur.swingStart()) {
                        actionAtBottom = true;
                    }
                    if (i + f > 0 && cur.stepDistanceFrom(track.get(i + f - 1)) >= 1.8) {
                        actionAtBottom = true; // Hyperion teleport
                    }
                }
                if (f >= 1 && preWeaponSwap && cur.heldItemId().equals(origItem)) {
                    slotRestored = true;
                    advanceTo = Math.max(advanceTo, i + f);
                }
                if (f >= 1 && f <= 10) {
                    double dy = Math.abs(TickSample.deltaYaw(pre.yaw(), cur.yaw()));
                    double dp = Math.abs(cur.pitch() - pre.pitch());
                    double err = Math.hypot(dy, dp);
                    if (err <= (quantized ? 4.5 : 3.5)) {
                        exactReturn = true;
                        returnErr = Math.min(returnErr, err);
                        advanceTo = Math.max(advanceTo, i + f);
                        break;
                    }
                }
            }

            if (inGhostBand && preWeaponSwap && actionAtBottom && (slotRestored || exactReturn)) {
                ghostHealMatches++;
                if (exactReturn) {
                    returnMatches++;
                    bestReturnErr = Math.min(bestReturnErr, returnErr);
                }
                i = advanceTo + 1;
            } else if (inLegacy90Band && actionAtBottom && exactReturn) {
                ghostHealMatches++;
                returnMatches++;
                bestReturnErr = Math.min(bestReturnErr, returnErr);
                i = advanceTo + 1;
            }
        }

        // 2. Scan for GhostAutokillingHyperionTask: exact 90.0 deg look-down + DelayTimer right-click bursts
        List<Long> lock90ClickGapsMs = new ArrayList<>();
        long last90ClickMs = -1L;
        int lock90Ticks = 0;
        for (int i = 1; i < n; i++) {
            TickSample prev = track.get(i - 1);
            TickSample cur = track.get(i);
            if (cur.pitch() >= lock90Min) {
                lock90Ticks++;
                boolean edge = cur.swingStart()
                    || (!prev.swinging() && cur.swinging())
                    || (cur.swinging() && cur.swingTime() < prev.swingTime());
                if (edge) {
                    if (last90ClickMs >= 0) {
                        long gap = cur.timestampMs() - last90ClickMs;
                        if (gap >= 100 && gap <= 600) {
                            lock90ClickGapsMs.add(gap);
                        }
                    }
                    last90ClickMs = cur.timestampMs();
                }
            } else {
                last90ClickMs = -1L;
            }
        }

        if (lock90Ticks >= 8 && lock90ClickGapsMs.size() >= 3) {
            // Check against FishingHyperionSpeed bounds: FAST [140,210], NORMAL [240,330], SLOW [310,410] (+50ms tick quantization)
            int inHyperionBand = 0;
            for (long g : lock90ClickGapsMs) {
                if (g >= 130 && g <= 460) {
                    inHyperionBand++;
                }
            }
            if ((double) inHyperionBand / lock90ClickGapsMs.size() >= 0.85) {
                double cv = MathUtil.coefficientOfVariation(lock90ClickGapsMs);
                if (cv <= 0.30) {
                    hyperion90Bursts = lock90ClickGapsMs.size();
                }
            }
        }

        if (ghostHealMatches == 0 && hyperion90Bursts == 0) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.AUTOHEAL);
        }

        double score = 0.0;
        if (ghostHealMatches > 0) {
            score = Math.min(100.0, 62.0 + ghostHealMatches * 16.0
                + (returnMatches > 0 ? MathUtil.clamp((4.0 - bestReturnErr) / 4.0, 0.0, 1.0) * 14.0 : 8.0));
        }
        if (hyperion90Bursts > 0) {
            double hypScore = Math.min(95.0, 65.0 + hyperion90Bursts * 6.0);
            score = Math.max(score, hypScore);
            if (ghostHealMatches > 0) {
                score = Math.min(100.0, score + 10.0);
            }
        }

        int totalEvidenceCount = ghostHealMatches + (hyperion90Bursts > 0 ? 2 : 0);
        double confidence = MathUtil.clamp(0.56 + totalEvidenceCount * 0.14, 0.0, 0.95);
        String evidence = String.format(
            Locale.ROOT,
            "ghostHeals=%d, hyp90Bursts=%d%s",
            ghostHealMatches, hyperion90Bursts,
            returnMatches > 0 ? String.format(Locale.ROOT, ", retErr=%.2fdeg", bestReturnErr) : ""
        );
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.AUTOHEAL, score, confidence, evidence);
    }
}
