package net.macrodetector.model;

public record CheckHit(
    String checkId,
    MacroFamily family,
    MacroCategory category,
    double score,
    double confidence,
    String evidence,
    boolean auxiliary
) {
    public CheckHit(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence
    ) {
        this(checkId, family, category, score, confidence, evidence, false);
    }

    public static CheckHit none(String checkId, MacroFamily family, MacroCategory category) {
        return new CheckHit(checkId, family, category, 0.0, 0.0, "", false);
    }

    public static CheckHit auxiliary(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence
    ) {
        return new CheckHit(checkId, family, category, score, confidence, evidence, true);
    }

    public boolean triggered() {
        return this.score > 0.0 && this.confidence > 0.0;
    }

    public double weightedScore() {
        return Math.max(0.0, Math.min(100.0, this.score)) * Math.max(0.0, Math.min(1.0, this.confidence));
    }
}
