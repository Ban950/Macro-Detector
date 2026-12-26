package net.macrodetector.model;

public record CheckHit(
    String checkId,
    MacroFamily family,
    MacroCategory category,
    double score,
    double confidence,
    String evidence,
    boolean auxiliary,
    EvidenceTier tier,
    String mechanismClass
) {
    public CheckHit(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence,
        boolean auxiliary
    ) {
        this(
            checkId, family, category, score, confidence, evidence, auxiliary,
            auxiliary ? EvidenceTier.AUXILIARY_EXACT : EvidenceTier.PRIMARY_EXACT,
            checkId
        );
    }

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
        return new CheckHit(checkId, family, category, 0.0, 0.0, "", false, EvidenceTier.DIAGNOSTIC, checkId);
    }

    public static CheckHit primary(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence,
        String mechanismClass
    ) {
        return new CheckHit(checkId, family, category, score, confidence, evidence, false,
            EvidenceTier.PRIMARY_EXACT, mechanismClass);
    }

    public static CheckHit auxiliary(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence,
        String mechanismClass
    ) {
        return new CheckHit(checkId, family, category, score, confidence, evidence, true,
            EvidenceTier.AUXILIARY_EXACT, mechanismClass);
    }

    public static CheckHit auxiliary(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence
    ) {
        return auxiliary(checkId, family, category, score, confidence, evidence, checkId);
    }

    public static CheckHit diagnostic(
        String checkId,
        MacroFamily family,
        MacroCategory category,
        double score,
        double confidence,
        String evidence
    ) {
        return new CheckHit(checkId, family, category, score, confidence, evidence, false,
            EvidenceTier.DIAGNOSTIC, checkId);
    }

    public boolean triggered() {
        return this.score > 0.0 && this.confidence > 0.0;
    }

    public double weightedScore() {
        return Math.max(0.0, Math.min(100.0, this.score)) * Math.max(0.0, Math.min(1.0, this.confidence));
    }

    public boolean primary() {
        return this.tier == EvidenceTier.PRIMARY_EXACT;
    }
}
