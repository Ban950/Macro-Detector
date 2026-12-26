package net.macrodetector.detectors;

import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.telemetry.PlayerTrack;

public interface MacroCheck {
    String id();

    CheckHit evaluate(PlayerTrack track, DetectorConfig config);
}
