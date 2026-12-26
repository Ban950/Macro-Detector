package net.macrodetector.model;

public enum MacroFamily {
    PROFILE_A("Profile A"),
    PROFILE_B("Profile B"),
    SHARED("Shared"),
    NONE("None");

    private final String displayName;

    MacroFamily(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return this.displayName;
    }
}
