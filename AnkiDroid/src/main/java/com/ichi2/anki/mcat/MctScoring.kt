// Copyright: Aryan Verma and contributors
// SPDX-License-Identifier: GPL-3.0-or-later
//
// MCAT fork addition. Deterministic, auditable ports of the desktop fork's
// Memory score (qt/aqt/mcat/memory_score.py) and Readiness projection
// (qt/aqt/mcat/readiness.py). NO AI, no randomness: every value is a pure
// function of the per-concept mastery rows returned by the Rust ConceptMastery
// RPC plus a couple of collection counts.

package com.ichi2.anki.mcat

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One concept's mastery + NTR breakdown, mirroring the Rust `ConceptMasteryEntry`. */
data class MctConceptRow(
    val conceptId: String,
    val name: String,
    val section: String,
    val cardsTotal: Int,
    val cardsMastered: Int,
    val avgRecall: Double,
    val ntr: Double,
    val topicWeight: Double,
    val questionsTotal: Int,
    val questionsCorrect: Int,
    val questionAccuracy: Double,
)

/** Result of [MctScoring.computeMemory]; numeric fields are null when abstained. */
data class MctMemoryScore(
    val abstained: Boolean,
    val pointEstimatePct: Double?,
    val rangeLowPct: Double?,
    val rangeHighPct: Double?,
    val howSure: String?,
    val topicCoveragePct: Double,
    val gradedReviews: Int,
    val cardsContributing: Int,
    val conceptsCovered: Int,
    val conceptsTotal: Int,
    val reasons: List<String>,
) {
    fun headline(): String =
        if (abstained) {
            "Memory score unavailable - not enough data yet."
        } else {
            "Memory ${pointEstimatePct!!.roundToInt()}% " +
                "(likely ${rangeLowPct!!.roundToInt()}-${rangeHighPct!!.roundToInt()}%)"
        }
}

/** Result of [MctScoring.computeReadiness]; numeric fields are null when abstained. */
data class MctReadinessScore(
    val abstained: Boolean,
    val projected: Int?,
    val rangeLow: Int?,
    val rangeHigh: Int?,
    val confidence: String?,
    val performancePct: Double?,
    val questionAttempts: Int,
    val conceptsWithQuestions: Int,
    val topicCoveragePct: Double,
    val conceptsTotal: Int,
    val bestNextId: String?,
    val bestNextName: String?,
    val reasons: List<String>,
    val disclaimer: String,
) {
    fun headline(): String =
        if (abstained) {
            "Projected MCAT unavailable - not enough practice-test data yet."
        } else {
            "Projected MCAT $projected (likely $rangeLow-$rangeHigh)"
        }
}

object MctScoring {
    // ----- Memory score (memory_score.py) ---------------------------------
    const val MIN_GRADED_REVIEWS = 200
    private const val HOW_SURE_MEDIUM_MIN_CARDS = 500
    private const val HOW_SURE_HIGH_MIN_CARDS = 2000
    private const val HOW_SURE_MEDIUM_MIN_COVERAGE = 60.0
    private const val HOW_SURE_HIGH_MIN_COVERAGE = 80.0

    // ----- Readiness (readiness.py) ---------------------------------------
    private const val MCAT_MIN = 472
    private const val MCAT_MAX = 528
    private const val MCAT_SPAN = MCAT_MAX - MCAT_MIN // 56
    const val MIN_QUESTION_ATTEMPTS = 30
    const val MIN_CONCEPTS_WITH_QUESTIONS = 3
    private const val TOPIC_COVERAGE_WIDEN = 0.15
    private const val QUESTION_COVERAGE_WIDEN = 0.15
    private const val CONF_MEDIUM_MIN_ATTEMPTS = 100
    private const val CONF_MEDIUM_MIN_QCOVERAGE = 30.0
    private const val CONF_MEDIUM_MIN_TOPIC_COVERAGE = 60.0
    private const val CONF_HIGH_MIN_ATTEMPTS = 300
    private const val CONF_HIGH_MIN_QCOVERAGE = 60.0
    private const val CONF_HIGH_MIN_TOPIC_COVERAGE = 80.0

    // ----- Shared ----------------------------------------------------------
    const val MIN_TOPIC_COVERAGE_PCT = 50.0
    private const val WALD_Z = 1.96

    private fun clamp01(x: Double): Double = maxOf(0.0, minOf(1.0, x))

    private fun round1(x: Double): Double = (x * 10.0).roundToInt() / 10.0

    /** Topic coverage %: concepts with >=1 mapped card / total taxonomy concepts. */
    fun coveragePct(
        rows: List<MctConceptRow>,
        conceptsTotal: Int,
    ): Double {
        if (conceptsTotal <= 0) return 0.0
        val covered = rows.count { it.cardsTotal > 0 }
        return covered.toDouble() / conceptsTotal * 100.0
    }

    fun howSureIndicator(
        cardsContributing: Int,
        topicCoveragePct: Double,
    ): String {
        if (cardsContributing >= HOW_SURE_HIGH_MIN_CARDS && topicCoveragePct >= HOW_SURE_HIGH_MIN_COVERAGE) {
            return "high"
        }
        if (cardsContributing >= HOW_SURE_MEDIUM_MIN_CARDS && topicCoveragePct >= HOW_SURE_MEDIUM_MIN_COVERAGE) {
            return "medium"
        }
        return "low"
    }

    /** Card-weighted mean FSRS recall + Wald interval; abstains below the give-up rule. */
    fun computeMemory(
        rows: List<MctConceptRow>,
        gradedReviews: Int,
        topicCoveragePct: Double,
        conceptsTotal: Int,
    ): MctMemoryScore {
        val n = rows.sumOf { it.cardsTotal }
        val conceptsCovered = rows.count { it.cardsTotal > 0 }

        val reasons = ArrayList<String>()
        if (gradedReviews < MIN_GRADED_REVIEWS) {
            reasons.add("Need $MIN_GRADED_REVIEWS graded reviews (have $gradedReviews).")
        }
        if (topicCoveragePct < MIN_TOPIC_COVERAGE_PCT) {
            reasons.add(
                "Need ${MIN_TOPIC_COVERAGE_PCT.roundToInt()}% topic coverage " +
                    "(have ${topicCoveragePct.roundToInt()}%).",
            )
        }
        if (n <= 0) {
            reasons.add("Need at least one card with a memory state (have 0).")
        }
        if (reasons.isNotEmpty()) {
            return MctMemoryScore(
                abstained = true,
                pointEstimatePct = null,
                rangeLowPct = null,
                rangeHighPct = null,
                howSure = null,
                topicCoveragePct = topicCoveragePct,
                gradedReviews = gradedReviews,
                cardsContributing = n,
                conceptsCovered = conceptsCovered,
                conceptsTotal = conceptsTotal,
                reasons = reasons,
            )
        }

        val weighted = rows.sumOf { clamp01(it.avgRecall) * it.cardsTotal }
        val p = clamp01(weighted / n)
        val halfwidth = WALD_Z * sqrt(p * (1.0 - p) / n)
        val low = clamp01(p - halfwidth)
        val high = clamp01(p + halfwidth)

        return MctMemoryScore(
            abstained = false,
            pointEstimatePct = round1(p * 100.0),
            rangeLowPct = round1(low * 100.0),
            rangeHighPct = round1(high * 100.0),
            howSure = howSureIndicator(n, topicCoveragePct),
            topicCoveragePct = topicCoveragePct,
            gradedReviews = gradedReviews,
            cardsContributing = n,
            conceptsCovered = conceptsCovered,
            conceptsTotal = conceptsTotal,
            reasons =
                listOf(
                    "Based on $n cards across $conceptsCovered/$conceptsTotal concepts.",
                    "Deck covers ${topicCoveragePct.roundToInt()}% of the exam taxonomy.",
                    "$gradedReviews graded reviews recorded.",
                ),
        )
    }

    fun readinessConfidence(
        questionAttempts: Int,
        questionCoveragePct: Double,
        topicCoveragePct: Double,
    ): String {
        if (questionAttempts >= CONF_HIGH_MIN_ATTEMPTS &&
            questionCoveragePct >= CONF_HIGH_MIN_QCOVERAGE &&
            topicCoveragePct >= CONF_HIGH_MIN_TOPIC_COVERAGE
        ) {
            return "high"
        }
        if (questionAttempts >= CONF_MEDIUM_MIN_ATTEMPTS &&
            questionCoveragePct >= CONF_MEDIUM_MIN_QCOVERAGE &&
            topicCoveragePct >= CONF_MEDIUM_MIN_TOPIC_COVERAGE
        ) {
            return "medium"
        }
        return "low"
    }

    private const val READINESS_DISCLAIMER =
        "Heuristic projection: your ingested practice-test accuracy mapped linearly to the " +
            "472-528 scale, widened for low coverage. NOT blended with the Memory score, and NOT " +
            "yet calibrated against your real practice-test scores over time. Treat as a rough, " +
            "honest estimate."

    /** Projects an MCAT total (472-528) from practice-question accuracy + coverage. */
    fun computeReadiness(
        questionAttempts: Int,
        questionCorrect: Int,
        conceptsWithQuestions: Int,
        topicCoveragePct: Double,
        conceptsTotal: Int,
        bestNextId: String? = null,
        bestNextName: String? = null,
    ): MctReadinessScore {
        val k = if (conceptsTotal > 0) conceptsTotal else maxOf(conceptsWithQuestions, 1)
        val qCoveragePct = if (k != 0) conceptsWithQuestions.toDouble() / k * 100.0 else 0.0

        val reasons = ArrayList<String>()
        if (questionAttempts < MIN_QUESTION_ATTEMPTS) {
            reasons.add(
                "Need $MIN_QUESTION_ATTEMPTS ingested practice-test questions " +
                    "(have $questionAttempts).",
            )
        }
        if (conceptsWithQuestions < MIN_CONCEPTS_WITH_QUESTIONS) {
            reasons.add(
                "Need questions across $MIN_CONCEPTS_WITH_QUESTIONS concepts " +
                    "(have $conceptsWithQuestions).",
            )
        }
        if (topicCoveragePct < MIN_TOPIC_COVERAGE_PCT) {
            reasons.add(
                "Need ${MIN_TOPIC_COVERAGE_PCT.roundToInt()}% topic coverage " +
                    "(have ${topicCoveragePct.roundToInt()}%).",
            )
        }
        if (reasons.isNotEmpty()) {
            return MctReadinessScore(
                abstained = true,
                projected = null,
                rangeLow = null,
                rangeHigh = null,
                confidence = null,
                performancePct = null,
                questionAttempts = questionAttempts,
                conceptsWithQuestions = conceptsWithQuestions,
                topicCoveragePct = topicCoveragePct,
                conceptsTotal = conceptsTotal,
                bestNextId = bestNextId,
                bestNextName = bestNextName,
                reasons = reasons,
                disclaimer = READINESS_DISCLAIMER,
            )
        }

        val p = clamp01(questionCorrect.toDouble() / questionAttempts)
        val projectedF = MCAT_MIN + MCAT_SPAN * p
        val samplingHw = WALD_Z * sqrt(p * (1.0 - p) / questionAttempts) * MCAT_SPAN
        val coverageHw =
            MCAT_SPAN * (
                TOPIC_COVERAGE_WIDEN * (1.0 - clamp01(topicCoveragePct / 100.0)) +
                    QUESTION_COVERAGE_WIDEN * (1.0 - clamp01(qCoveragePct / 100.0))
            )
        val half = samplingHw + coverageHw

        val projected = projectedF.roundToInt()
        val low = maxOf(MCAT_MIN, (projectedF - half).roundToInt())
        val high = minOf(MCAT_MAX, (projectedF + half).roundToInt())

        val reasonList = ArrayList<String>()
        reasonList.add(
            "Based on $questionCorrect/$questionAttempts ingested practice-test questions " +
                "correct across $conceptsWithQuestions/$k concepts.",
        )
        reasonList.add("Deck covers ${topicCoveragePct.roundToInt()}% of the exam taxonomy.")
        reasonList.add("Range widens with missing coverage; confidence is coverage-driven.")
        if (bestNextId != null) {
            reasonList.add("Best next thing to study: $bestNextId - ${bestNextName ?: bestNextId}.")
        }

        return MctReadinessScore(
            abstained = false,
            projected = projected,
            rangeLow = low,
            rangeHigh = high,
            confidence = readinessConfidence(questionAttempts, qCoveragePct, topicCoveragePct),
            performancePct = round1(p * 100.0),
            questionAttempts = questionAttempts,
            conceptsWithQuestions = conceptsWithQuestions,
            topicCoveragePct = topicCoveragePct,
            conceptsTotal = conceptsTotal,
            bestNextId = bestNextId,
            bestNextName = bestNextName,
            reasons = reasonList,
            disclaimer = READINESS_DISCLAIMER,
        )
    }
}
