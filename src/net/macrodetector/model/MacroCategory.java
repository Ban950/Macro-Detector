package net.macrodetector.model;

public enum MacroCategory {
    ROTATION("Rotation"),
    FARMING("Farming"),
    MINING("Mining"),
    ETHERWARP("Etherwarp"),
    FISHING("Fishing"),
    FORAGING("Foraging/Combat"),
    COMBAT("Combat/Aim"),
    AUTOHEAL("AutoHeal"),
    WIGGLE("MouseWiggle"),
    SNEAK("Sneak/Timer"),
    DELAY_TIMER("DelayTimer"),
    MOVEMENT("AntiAFK/Move");

    private final String label;

    MacroCategory(String label) {
        this.label = label;
    }

    public String label() {
        return this.label;
    }
}
