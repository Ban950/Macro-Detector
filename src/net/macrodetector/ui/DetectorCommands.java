package net.macrodetector.ui;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.macrodetector.MacroDetectorMod;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class DetectorCommands {
    private DetectorCommands() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher, DetectionEngine engine) {
        var root = ClientCommands.literal("md")
            .then(ClientCommands.literal("config").executes(ctx -> {
                Minecraft mc = ctx.getSource().getClient();
                mc.execute(() -> mc.gui.setScreen(new DetectorConfigScreen(null, engine)));
                return 1;
            }))
            .then(ClientCommands.literal("status").executes(ctx -> {
                List<PlayerAssessment> flagged = engine.flaggedAssessments(engine.config().hudDisplayThreshold);
                ctx.getSource().sendFeedback(Component.literal(String.format(
                    Locale.ROOT,
                    "[Macro Detector] enabled=%s hud=%s esp=%s tracer=%s self=%s threshold=%.0f%% tracked=%d flagged=%d watch=%s",
                    engine.config().enabled,
                    engine.config().hudEnabled,
                    engine.config().espEnabled,
                    engine.config().tracerEnabled,
                    engine.config().trackSelf,
                    engine.config().alertThreshold,
                    engine.trackedCount(),
                    flagged.size(),
                    engine.config().watchedPlayer.isBlank() ? "off" : engine.config().watchedPlayer
                )));
                for (PlayerAssessment a : flagged) {
                    ctx.getSource().sendFeedback(Component.literal(String.format(
                        Locale.ROOT,
                        " - [%s] %s: %.1f%% (%s) %s",
                        a.tier().tag(), a.playerName(), a.overallScore(),
                        a.primaryFlag(), a.topEvidence()
                    )));
                }
                return 1;
            }))
            .then(ClientCommands.literal("top").executes(ctx -> {
                List<PlayerAssessment> top = engine.topAssessments(10);
                ctx.getSource().sendFeedback(Component.literal(
                    "[Macro Detector] Top tracked players (" + top.size() + "/" + engine.trackedCount() + "):"
                ));
                for (PlayerAssessment a : top) {
                    ctx.getSource().sendFeedback(Component.literal(String.format(
                        Locale.ROOT,
                        " - [%s] %s: %.1f%% (%s) smp=%d %s",
                        a.tier().tag(), a.playerName(), a.overallScore(),
                        a.primaryFlag(), a.sampleCount(), a.topEvidence()
                    )));
                }
                return 1;
            }))
            .then(ClientCommands.literal("watch")
                .then(ClientCommands.literal("off").executes(ctx -> {
                    engine.config().watchedPlayer = "";
                    trySave(engine);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Watch panel cleared."));
                    return 1;
                }))
                .then(ClientCommands.argument("player", StringArgumentType.word()).executes(ctx -> {
                    String name = StringArgumentType.getString(ctx, "player");
                    engine.config().watchedPlayer = name;
                    trySave(engine);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Watching player: " + name));
                    return 1;
                })))
            .then(ClientCommands.literal("inspect")
                .then(ClientCommands.argument("player", StringArgumentType.word()).executes(ctx -> {
                    String name = StringArgumentType.getString(ctx, "player");
                    PlayerAssessment a = engine.findAssessmentByName(name);
                    PlayerTrack track = engine.findTrackByName(name);
                    if (a == null) {
                        ctx.getSource().sendError(Component.literal("[Macro Detector] No telemetry for player: " + name));
                        return 0;
                    }
                    ctx.getSource().sendFeedback(Component.literal(String.format(
                        Locale.ROOT,
                        "[Macro Detector] %s [%s] | Score=%.1f%% | Flag=%s | Samples=%d | Events=%d | Quantized=%s",
                        a.playerName(), a.tier().tag(), a.overallScore(), a.primaryFlag(), a.sampleCount(),
                        track != null ? track.eventTrack().totalEventsRecorded() : 0,
                        track != null ? track.isNetworkQuantized() : true
                    )));
                    if (a.hits().isEmpty()) {
                        ctx.getSource().sendFeedback(Component.literal("  No checks triggered."));
                    } else {
                        for (CheckHit hit : a.hits()) {
                            ctx.getSource().sendFeedback(Component.literal(String.format(
                                Locale.ROOT,
                                "  [%s%s] %s score=%.1f conf=%.2f -> %s",
                                hit.category().label(),
                                hit.auxiliary() ? ":AUX" : "",
                                hit.checkId(), hit.score(), hit.confidence(), hit.evidence()
                            )));
                        }
                    }
                    return 1;
                })))
            .then(ClientCommands.literal("alert")
                .then(ClientCommands.argument("threshold", DoubleArgumentType.doubleArg(20.0, 99.0)).executes(ctx -> {
                    double t = DoubleArgumentType.getDouble(ctx, "threshold");
                    engine.config().alertThreshold = t;
                    trySave(engine);
                    ctx.getSource().sendFeedback(Component.literal(
                        String.format(Locale.ROOT, "[Macro Detector] Alert threshold set to %.1f%% (saved)", t)
                    ));
                    return 1;
                })))
            .then(ClientCommands.literal("self")
                .then(ClientCommands.literal("on").executes(ctx -> {
                    engine.config().trackSelf = true;
                    trySave(engine);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Self-tracking ON"));
                    return 1;
                }))
                .then(ClientCommands.literal("off").executes(ctx -> {
                    engine.config().trackSelf = false;
                    trySave(engine);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Self-tracking OFF"));
                    return 1;
                })))
            .then(ClientCommands.literal("hud").executes(ctx -> {
                engine.config().hudEnabled = !engine.config().hudEnabled;
                trySave(engine);
                ctx.getSource().sendFeedback(Component.literal(
                    "[Macro Detector] HUD " + (engine.config().hudEnabled ? "ON" : "OFF")
                ));
                return 1;
            }))
            .then(ClientCommands.literal("esp").executes(ctx -> {
                engine.config().espEnabled = !engine.config().espEnabled;
                trySave(engine);
                ctx.getSource().sendFeedback(Component.literal(
                    "[Macro Detector] ESP " + (engine.config().espEnabled ? "ON" : "OFF")
                ));
                return 1;
            }))
            .then(ClientCommands.literal("tracer").executes(ctx -> {
                engine.config().tracerEnabled = !engine.config().tracerEnabled;
                trySave(engine);
                ctx.getSource().sendFeedback(Component.literal(
                    "[Macro Detector] Tracers " + (engine.config().tracerEnabled ? "ON" : "OFF")
                ));
                return 1;
            }))
            .then(ClientCommands.literal("toggle").executes(ctx -> {
                engine.config().enabled = !engine.config().enabled;
                trySave(engine);
                ctx.getSource().sendFeedback(Component.literal(
                    "[Macro Detector] Engine " + (engine.config().enabled ? "ENABLED" : "DISABLED")
                ));
                return 1;
            }))
            .then(ClientCommands.literal("save").executes(ctx -> {
                try {
                    Path cfg = MacroDetectorMod.configPath();
                    engine.config().save(cfg);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Saved config: " + cfg));
                    return 1;
                } catch (IOException e) {
                    ctx.getSource().sendError(Component.literal("[Macro Detector] Save failed: " + e.getMessage()));
                    return 0;
                }
            }))
            .then(ClientCommands.literal("reload").executes(ctx -> {
                try {
                    Path cfg = MacroDetectorMod.configPath();
                    if (engine.config().load(cfg)) {
                        ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Reloaded config: " + cfg));
                        return 1;
                    }
                    ctx.getSource().sendError(Component.literal("[Macro Detector] Config file not found: " + cfg));
                    return 0;
                } catch (IOException e) {
                    ctx.getSource().sendError(Component.literal("[Macro Detector] Reload failed: " + e.getMessage()));
                    return 0;
                }
            }))
            .then(ClientCommands.literal("reset")
                .executes(ctx -> {
                    engine.resetAll();
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Cleared all player telemetry."));
                    return 1;
                })
                .then(ClientCommands.argument("player", StringArgumentType.word()).executes(ctx -> {
                    String name = StringArgumentType.getString(ctx, "player");
                    if (engine.resetPlayer(name)) {
                        ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Reset telemetry for " + name));
                        return 1;
                    }
                    ctx.getSource().sendError(Component.literal("[Macro Detector] Player not tracked: " + name));
                    return 0;
                })))
            .then(ClientCommands.literal("export").executes(ctx -> {
                try {
                    Path out = exportReport(engine);
                    ctx.getSource().sendFeedback(Component.literal("[Macro Detector] Exported report: " + out));
                    return 1;
                } catch (IOException e) {
                    ctx.getSource().sendError(Component.literal("[Macro Detector] Export failed: " + e.getMessage()));
                    return 0;
                }
            }));

        dispatcher.register(root);
    }

    private static void trySave(DetectionEngine engine) {
        try {
            engine.config().save(MacroDetectorMod.configPath());
        } catch (IOException ignored) {
        }
    }

    public static Path exportReport(DetectionEngine engine) throws IOException {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("macro-detector").resolve("reports");
        Files.createDirectories(dir);
        Path file = dir.resolve("report-" + Instant.now().toEpochMilli() + ".json");

        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"generatedAt\": \"").append(Instant.now()).append("\",\n");
        sb.append("  \"trackedCount\": ").append(engine.trackedCount()).append(",\n");
        sb.append("  \"players\": [\n");
        List<PlayerAssessment> list = engine.topAssessments(50);
        for (int i = 0; i < list.size(); i++) {
            PlayerAssessment a = list.get(i);
            PlayerTrack track = engine.getTrack(a.uuid());
            EventTrack et = track != null ? track.eventTrack() : null;
            sb.append("    {\n");
            sb.append("      \"player\": \"").append(escape(a.playerName())).append("\",\n");
            sb.append("      \"uuid\": \"").append(a.uuid()).append("\",\n");
            sb.append("      \"tier\": \"").append(a.tier().name()).append("\",\n");
            sb.append("      \"score\": ").append(String.format(Locale.ROOT, "%.2f", a.overallScore())).append(",\n");
            sb.append("      \"flag\": \"").append(escape(a.primaryFlag())).append("\",\n");
            sb.append("      \"category\": \"").append(a.primaryCategory().name()).append("\",\n");
            sb.append("      \"quantized\": ").append(track != null && track.isNetworkQuantized()).append(",\n");
            if (et != null) {
                sb.append("      \"eventCounts\": {")
                  .append("\"turns\": ").append(et.turnSummaries().size())
                  .append(", \"wiggles\": ").append(et.wiggleEvents().size())
                  .append(", \"swings\": ").append(et.swingEdges().size())
                  .append(", \"sneaks\": ").append(et.sneakPulses().size())
                  .append(", \"fishing\": ").append(et.fishingCycles().size())
                  .append(", \"teleports\": ").append(et.teleportEvents().size())
                  .append("},\n");
            }
            sb.append("      \"hits\": [");
            for (int h = 0; h < a.hits().size(); h++) {
                CheckHit hit = a.hits().get(h);
                if (h > 0) sb.append(", ");
                sb.append("{\"id\": \"").append(escape(hit.checkId()))
                  .append("\", \"auxiliary\": ").append(hit.auxiliary())
                  .append(", \"score\": ").append(String.format(Locale.ROOT, "%.2f", hit.score()))
                  .append(", \"evidence\": \"").append(escape(hit.evidence())).append("\"}");
            }
            sb.append("]\n    }").append(i + 1 < list.size() ? "," : "").append("\n");
        }
        sb.append("  ]\n}\n");

        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        return file;
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
