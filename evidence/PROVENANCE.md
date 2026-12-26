# Bytecode Provenance

Every value in `evidence/constants.tsv` is pinned to the bytecode of one of two pinned artifacts,
identified here only as `profile_a` and `profile_b`. No constant is copied from source alone: the
PinnedConstants catalog must match both the manifest and the class bytes resolved from the pinned
artifacts.

## Pinned artifacts

| Client key | Version | File | SHA-256 |
|---|---|---|---|
| `profile_a` | `4.1.17-beta` | `profile-a.jar` | `c4ba008770a806e4619f05524be851918dfc6795f73d8f88359e17253af6aad4` |
| `profile_b` | `2.5.10` | `profile-b.jar` | `fe33081f207d59cbcbafe68b81c660b665b180536b729195cb85193e6745d2ce` |

Lookup order for each pinned artifact:

- `$PROFILE_A_JAR` (for `profile_a`) or `$PROFILE_B_JAR` (for `profile_b`), if that env var points
  to a regular file.
- Otherwise `$PROVENANCE_JAR_DIR/profile-a.jar` or `$PROVENANCE_JAR_DIR/profile-b.jar`.

The jars are only needed for bytecode verification. Structural checks run with or without them;
set `PROVENANCE_REQUIRE_JARS=1` to make missing artifacts an error.

## Manifest schema: `evidence/constants.tsv`

Exactly 13 tab-separated columns, one row per pinned constant (77 rows total):

```
id	client	version	artifact_sha256	class_entry	class_sha256	method	descriptor	bci	insn_hex	constant	value	check_ids
```

- `id`: `<client>.<constant suffix>.<bci>`; unique row identifier.
- `client`: `profile_a` or `profile_b`.
- `version`: artifact version (`4.1.17-beta` or `2.5.10`).
- `artifact_sha256`: hash of the pinned artifact.
- `class_entry`: opaque label (`class_NN`) for the class bytes that contain the instruction.
- `class_sha256`: SHA-256 of the class file bytes.
- `method` / `descriptor`: opaque labels (`method_NN`, `descriptor_NN`) for the containing method.
- `bci`: bytecode index of the pinned instruction, not a line number.
- `insn_hex`: exact lowercase hex of the instruction bytes at `bci`.
- `constant`: library symbol; must match a key of `PinnedConstants.catalog()`.
- `value`: resolved bytecode constant (`ldc*` value, immediate, or method reference). Float `0.1f`
  is recorded as its promoted value `0.10000000149011612`; numeric comparisons use a tolerance of
  `1e-6`.
- `check_ids`: detector check IDs that consume the constant.

The opaque `class_entry`, `method`, and `descriptor` labels are structural only. The verifier
never uses them to look up code; it resolves the class by its `class_sha256` across the artifact's
jar entries and then searches every method for the instruction at `bci` whose decoded bytes equal
`insn_hex` and whose resolved value equals `value`.

## Catalog

`src/net/macrodetector/provenance/PinnedConstants.java` contains:

- named `public static final` fields (doubles and method-reference strings) generated from the
  manifest,
- `catalog()` returning the immutable `symbol -> value` map checked against the manifest.

Editing a constant means regenerating the manifest from the pinned artifacts and updating both
sides together, never hand-editing one side.

## Verification

`src/net/macrodetector/provenance/ProvenanceVerifier.java` runs:

1. The manifest header must equal the 13 columns exactly.
2. Catalog keys and manifest `constant` values must match one-to-one.
3. Each manifest `value` must match the catalog value (numeric tolerance `1e-6`).
4. Row IDs must be well formed, and `client`/`version`/`artifact_sha256` must match one of the
   two pinned artifacts.
5. `class_entry` labels must be consistent: one label per `class_sha256` and one `class_sha256`
   per label.
6. When both artifacts are present (or `PROVENANCE_REQUIRE_JARS=1` forces it):
   - the artifact SHA-256 equals `artifact_sha256`,
   - scanning jar entries finds a class whose SHA-256 equals `class_sha256`,
   - scanning all methods finds the instruction at `bci` whose bytes equal `insn_hex`,
   - the resolved constant equals `value`.

```bash
./gradlew verifyProvenance provenanceTest
PROVENANCE_REQUIRE_JARS=1 ./gradlew provenanceTest
```

`check` depends on `selfTest`, `monteCarloTest`, `verifyProvenance`, and `provenanceTest`.
