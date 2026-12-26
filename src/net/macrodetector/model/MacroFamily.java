package net.macrodetector.model;

public enum MacroFamily {
    KINEMATIC("Kinematic"),
    HEURISTIC("Heuristic"),
    SHARED("Combined"),
    NONE("Legit");

    private final String displayName;

    MacroFamily(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return this.displayName;
    }
}
