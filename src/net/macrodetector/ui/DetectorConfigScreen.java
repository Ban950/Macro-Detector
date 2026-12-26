package net.macrodetector.ui;

import java.io.IOException;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.macrodetector.MacroDetectorMod;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.engine.DetectorConfig;

/**
 * Native MC 26.2 settings screen accessible via Mod Menu ("Configure") and /md config.
 */
public final class DetectorConfigScreen extends Screen {
    private static final String[] CORNER_LABELS = {"Top-Left", "Top-Right", "Bottom-Left", "Bottom-Right"};

    private final Screen parent;
    private final DetectorConfig config;

    public DetectorConfigScreen(Screen parent, DetectionEngine engine) {
        super(Component.literal("Macro Detector Settings"));
        this.parent = parent;
        this.config = engine != null ? engine.config() : new DetectorConfig();
    }

    @Override
    protected void init() {
        int colW = 150;
        int rowH = 20;
        int gapX = 12;
        int gapY = 24;
        int leftX = (this.width - (colW * 2 + gapX)) / 2;
        int rightX = leftX + colW + gapX;
        int topY = 36;

        // Left column: boolean feature toggles
        addToggle(leftX, topY, colW, rowH, "Detection", () -> config.enabled, v -> config.enabled = v);
        addToggle(leftX, topY + gapY, colW, rowH, "HUD Overlay", () -> config.hudEnabled, v -> config.hudEnabled = v);
        addToggle(leftX, topY + gapY * 2, colW, rowH, "ESP Boxes", () -> config.espEnabled, v -> config.espEnabled = v);
        addToggle(leftX, topY + gapY * 3, colW, rowH, "Tracers", () -> config.tracerEnabled, v -> config.tracerEnabled = v);
        addToggle(leftX, topY + gapY * 4, colW, rowH, "Chat Alerts", () -> config.chatAlertsEnabled, v -> config.chatAlertsEnabled = v);
        addToggle(leftX, topY + gapY * 5, colW, rowH, "Track Self", () -> config.trackSelf, v -> config.trackSelf = v);
        addToggle(leftX, topY + gapY * 6, colW, rowH, "Ignore NPCs", () -> config.ignoreNpcs, v -> config.ignoreNpcs = v);

        // Right column: numeric sliders & HUD corner
        addRenderableWidget(new IntSlider(
            rightX, topY, colW, rowH, "Alert Threshold", "%", 20, 99, (int) Math.round(config.alertThreshold),
            val -> config.alertThreshold = val
        ));
        addRenderableWidget(new IntSlider(
            rightX, topY + gapY, colW, rowH, "HUD Threshold", "%", 5, 95, (int) Math.round(config.hudDisplayThreshold),
            val -> config.hudDisplayThreshold = val
        ));
        addRenderableWidget(new IntSlider(
            rightX, topY + gapY * 2, colW, rowH, "Alert Cooldown", "s", 2, 60, Math.max(2, config.alertCooldownTicks / 20),
            val -> config.alertCooldownTicks = val * 20
        ));
        addRenderableWidget(new IntSlider(
            rightX, topY + gapY * 3, colW, rowH, "Track Range", "m", 16, 192, (int) Math.round(config.maxTrackRangeBlocks),
            val -> config.maxTrackRangeBlocks = val
        ));

        addRenderableWidget(Button.builder(cornerLabel(), btn -> {
            config.hudCorner = (config.hudCorner + 1) % CORNER_LABELS.length;
            btn.setMessage(cornerLabel());
            saveQuietly();
        }).bounds(rightX, topY + gapY * 4, colW, rowH).build());

        addRenderableWidget(Button.builder(Component.literal("Reset Defaults"), btn -> {
            config.resetDefaults();
            saveQuietly();
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(new DetectorConfigScreen(this.parent, MacroDetectorMod.getEngine()));
            }
        }).bounds(rightX, topY + gapY * 6, colW, rowH).build());

        // Bottom Done button
        int doneY = Math.min(this.height - 28, topY + gapY * 7 + 8);
        addRenderableWidget(Button.builder(Component.literal("Done"), btn -> onClose())
            .bounds((this.width - 160) / 2, doneY, 160, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        String titleStr = this.title.getString();
        int titleX = (this.width - this.font.width(titleStr)) / 2;
        graphics.text(this.font, titleStr, titleX, 14, 0xFFFFFFFF, true);
    }

    @Override
    public void onClose() {
        saveQuietly();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    private Component cornerLabel() {
        int idx = Math.max(0, Math.min(CORNER_LABELS.length - 1, config.hudCorner));
        return Component.literal("HUD: " + CORNER_LABELS[idx]);
    }

    private void addToggle(int x, int y, int w, int h, String label, BoolGetter getter, BoolSetter setter) {
        addRenderableWidget(Button.builder(toggleText(label, getter.get()), btn -> {
            boolean next = !getter.get();
            setter.set(next);
            btn.setMessage(toggleText(label, next));
            saveQuietly();
        }).bounds(x, y, w, h).build());
    }

    private static Component toggleText(String label, boolean enabled) {
        return Component.literal(label + ": " + (enabled ? "ON" : "OFF"));
    }

    private void saveQuietly() {
        try {
            config.save(MacroDetectorMod.configPath());
        } catch (IOException ignored) {
        }
    }

    @FunctionalInterface
    private interface BoolGetter {
        boolean get();
    }

    @FunctionalInterface
    private interface BoolSetter {
        void set(boolean v);
    }

    @FunctionalInterface
    private interface IntSetter {
        void set(int v);
    }

    private final class IntSlider extends AbstractSliderButton {
        private final String label;
        private final String suffix;
        private final int min;
        private final int max;
        private final IntSetter setter;

        IntSlider(int x, int y, int w, int h, String label, String suffix, int min, int max, int current, IntSetter setter) {
            super(x, y, w, h, Component.empty(), (double) (Math.max(min, Math.min(max, current)) - min) / Math.max(1, max - min));
            this.label = label;
            this.suffix = suffix;
            this.min = min;
            this.max = max;
            this.setter = setter;
            updateMessage();
        }

        private int currentInt() {
            return min + (int) Math.round(this.value * (max - min));
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(String.format(Locale.ROOT, "%s: %d%s", label, currentInt(), suffix)));
        }

        @Override
        protected void applyValue() {
            setter.set(currentInt());
            saveQuietly();
        }
    }
}
