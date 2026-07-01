# MCAT fork — concept-aware readiness screen

This package is the AnkiDroid (Android) analogue of the desktop MCAT fork's Qt
panel (`qt/aqt/mcat/panel.py` in the `aryanjverma/anki` fork). It surfaces three
independent, deterministic, **no-AI** readouts:

- **Readiness** — a projected MCAT total (472–528) with a likely range and a
  coverage-driven confidence level, or an honest abstention.
  Port of `readiness.py`.
- **Memory** — card-weighted mean FSRS recall with a Wald interval and a
  "how sure" indicator, or an abstention. Port of `memory_score.py`.
- **Need-to-Review (NTR) by concept** — the top concepts ranked by
  `topic_weight × weakness`, colour-coded by urgency. Mirrors the panel's NTR
  breakdown.

The two scores are never blended, matching the desktop fork's honesty rule.

## Data flow

`MctReadinessViewModel` runs inside `withCol { }`:

1. Loads the bundled taxonomy (`assets/mcat/taxonomy.json`, copied from the
   desktop fork's `mcat/taxonomy.json`) via `MctTaxonomy`.
2. Reads the student's ingested practice-test tallies from collection config
   key `mcatPracticeTestStats` (`{concept_id: {attempts, correct}}`).
3. Calls the Rust engine: `backend.conceptMastery(taxonomy, "", questionStats)`
   → `List<ConceptMasteryEntry>`.
4. Reads graded-review count: `select count() from revlog where ease > 0`.
5. Computes coverage, Memory and Readiness in `MctScoring` (pure Kotlin, unit
   testable) and exposes a `StateFlow<MctReadinessUiState>`.

## Cross-repo dependency (IMPORTANT)

`backend.conceptMastery(...)` and the generated `anki.concepts.*` proto classes
only exist in a backend AAR built from the **`aryanjverma/Anki-Android-Backend`**
fork (branch `claude/anki-android-fork-sync-hpu58h`), whose `anki` submodule now
points at the MCAT fork containing `proto/anki/concepts.proto` +
`rslib/src/concepts`. `rslib-bridge/build.rs` regenerates `GeneratedBackend.kt`
with the new methods automatically.

To make this screen compile and run:

1. Build & publish the backend AAR from the updated Anki-Android-Backend fork.
2. Bump `ankiBackend` in `gradle/libs.versions.toml` to that published version.

Until step 2, the `mcat` package references symbols that are not in the
currently-pinned `0.1.64-anki25.09.2` AAR.
