package net.macrodetector;

import java.nio.file.Path;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.provenance.ProvenanceVerifier;

public final class ProvenanceTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        Path manifest = args.length > 0 ? Path.of(args[0]) : Path.of("evidence/constants.tsv");
        ProvenanceVerifier.Result result = ProvenanceVerifier.verify(manifest);
        System.out.println("[provenance] " + result.summary());
        if (!result.ok()) {
            for (String e : result.errors()) {
                System.out.println("  FAIL " + e);
            }
            failures++;
        }
        if (PinnedConstants.catalog().size() != 77) {
            System.out.println("  FAIL catalog size " + PinnedConstants.catalog().size() + " != 77");
            failures++;
        }
        if (result.jarsVerified() && result.jarRowsChecked() != 77) {
            System.out.println("  FAIL jars present but only " + result.jarRowsChecked() + "/77 rows verified");
            failures++;
        }
        if (System.getenv("PROVENANCE_REQUIRE_JARS") != null && !result.jarsVerified()) {
            System.out.println("  FAIL PROVENANCE_REQUIRE_JARS set but jars not verified");
            failures++;
        }
        System.out.println("PROVENANCE TEST " + (failures == 0 ? "PASSED" : "FAILED"));
        if (failures > 0) {
            System.exit(1);
        }
    }
}
