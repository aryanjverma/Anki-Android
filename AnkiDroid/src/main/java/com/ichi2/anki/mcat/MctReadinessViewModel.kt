// Copyright: Aryan Verma and contributors
// SPDX-License-Identifier: GPL-3.0-or-later
//
// MCAT fork addition. Fetches the per-concept mastery + NTR breakdown from the
// Rust ConceptMastery RPC, blends in the student's ingested practice-test stats
// (stored in collection config), and computes the Memory + Readiness scores.
// Mirrors qt/aqt/mcat/{integration,panel}.py. Deterministic -- no AI.

package com.ichi2.anki.mcat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import anki.concepts.ConceptQuestionStat
import com.ichi2.anki.CollectionManager.withCol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber

/** Collection config key holding `{concept_id: {"attempts": int, "correct": int}}`. */
private const val PRACTICE_TEST_STATS_KEY = "mcatPracticeTestStats"

/** Everything the readiness screen renders. */
data class MctReadinessUiState(
    val loading: Boolean = true,
    val memory: MctMemoryScore? = null,
    val readiness: MctReadinessScore? = null,
    val ntrRows: List<MctConceptRow> = emptyList(),
    val error: String? = null,
)

class MctReadinessViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(MctReadinessUiState())
    val state = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _state.value = MctReadinessUiState(loading = true)
            try {
                val taxonomy = withContext(Dispatchers.IO) { MctTaxonomy.load(getApplication()) }
                if (taxonomy.conceptsTotal == 0) {
                    _state.value =
                        MctReadinessUiState(
                            loading = false,
                            error = "MCAT taxonomy is missing or empty.",
                        )
                    return@launch
                }

                val computed =
                    withCol {
                        val questionStats = readQuestionStats(config.getObject(PRACTICE_TEST_STATS_KEY, JSONObject()))
                        val entries =
                            backend.conceptMastery(
                                taxonomy.toProto(),
                                "",
                                questionStats,
                            )
                        val gradedReviews =
                            db.queryScalar("select count() from revlog where ease > 0")
                        Pair(entries, gradedReviews)
                    }

                val entries = computed.first
                val gradedReviews = computed.second

                // Memory + coverage use every returned concept (rows with no cards
                // contribute zero evidence); the denominator is the whole taxonomy.
                val allRows =
                    entries.map { e ->
                        val meta = taxonomy.meta(e.conceptId)
                        MctConceptRow(
                            conceptId = e.conceptId,
                            name = meta?.name ?: e.conceptId,
                            section = meta?.section ?: "",
                            cardsTotal = e.cardsTotal,
                            cardsMastered = e.cardsMastered,
                            avgRecall = e.avgRecall,
                            ntr = e.ntr,
                            topicWeight = e.topicWeight,
                            questionsTotal = e.questionsTotal,
                            questionsCorrect = e.questionsCorrect,
                            questionAccuracy = e.questionAccuracy,
                        )
                    }

                val coverage = MctScoring.coveragePct(allRows, taxonomy.conceptsTotal)
                val memory =
                    MctScoring.computeMemory(
                        rows = allRows,
                        gradedReviews = gradedReviews,
                        topicCoveragePct = coverage,
                        conceptsTotal = taxonomy.conceptsTotal,
                    )

                // NTR list: only concepts with actionable evidence, highest first.
                val ntrRows =
                    allRows
                        .filter { it.cardsTotal > 0 || it.questionsTotal > 0 }
                        .sortedByDescending { it.ntr }

                val bestNext = ntrRows.firstOrNull()
                val readiness =
                    MctScoring.computeReadiness(
                        questionAttempts = ntrRows.sumOf { it.questionsTotal },
                        questionCorrect = ntrRows.sumOf { it.questionsCorrect },
                        conceptsWithQuestions = ntrRows.count { it.questionsTotal > 0 },
                        topicCoveragePct = coverage,
                        conceptsTotal = taxonomy.conceptsTotal,
                        bestNextId = bestNext?.conceptId,
                        bestNextName = bestNext?.name,
                    )

                _state.value =
                    MctReadinessUiState(
                        loading = false,
                        memory = memory,
                        readiness = readiness,
                        ntrRows = ntrRows,
                    )
            } catch (e: Exception) {
                Timber.w(e, "Failed to compute MCAT readiness")
                _state.value =
                    MctReadinessUiState(
                        loading = false,
                        error = e.message ?: "Failed to compute MCAT readiness.",
                    )
            }
        }
    }

    /** Turn the stored `{concept_id: {attempts, correct}}` config blob into RPC protos. */
    private fun readQuestionStats(stored: JSONObject): List<ConceptQuestionStat> {
        val out = ArrayList<ConceptQuestionStat>(stored.length())
        for (conceptId in stored.keys()) {
            val row = stored.optJSONObject(conceptId) ?: continue
            out.add(
                ConceptQuestionStat
                    .newBuilder()
                    .setConceptId(conceptId)
                    .setAttempts(row.optInt("attempts", 0))
                    .setCorrect(row.optInt("correct", 0))
                    .build(),
            )
        }
        return out
    }
}
