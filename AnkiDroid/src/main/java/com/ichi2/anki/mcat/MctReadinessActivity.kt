// Copyright: Aryan Verma and contributors
// SPDX-License-Identifier: GPL-3.0-or-later
//
// MCAT fork addition. Native analogue of the desktop fork's "MCAT - Prediction
// & Scores" panel (qt/aqt/mcat/panel.py): three independent, honest, deterministic
// readouts -- Readiness (projected MCAT), Memory (fact recall) and the
// Need-to-Review-by-concept list. No AI, no blending of the two scores.

package com.ichi2.anki.mcat

import android.os.Bundle
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import com.ichi2.anki.databinding.ActivityMctReadinessBinding
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.launch

/** How many NTR rows the list shows before collapsing the rest into a footer. */
private const val NTR_TOP_N = 8

class MctReadinessActivity : AnkiActivity(R.layout.activity_mct_readiness) {
    private val binding by viewBinding(ActivityMctReadinessBinding::bind)
    private val viewModel by viewModels<MctReadinessViewModel>()
    private val ntrAdapter = MctNtrAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        if (showedActivityFailedScreen(savedInstanceState)) {
            return
        }
        super.onCreate(savedInstanceState)
        enableToolbar().apply {
            title = getString(R.string.mcat_readiness_title)
            setDisplayHomeAsUpEnabled(true)
        }
        binding.ntrList.adapter = ntrAdapter

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
        viewModel.refresh()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun render(state: MctReadinessUiState) {
        binding.progress.isVisible = state.loading
        binding.content.isVisible = !state.loading && state.error == null
        binding.errorText.isVisible = state.error != null
        state.error?.let { binding.errorText.text = it }
        if (state.loading || state.error != null) return

        renderReadiness(state.readiness)
        renderMemory(state.memory)
        renderNtr(state.ntrRows)
    }

    private fun renderReadiness(r: MctReadinessScore?) {
        if (r == null) {
            binding.readinessHeadline.text = getString(R.string.mcat_no_projection)
            binding.readinessDetail.text = ""
            binding.readinessReasons.text = ""
            return
        }
        if (r.abstained) {
            binding.readinessHeadline.text = getString(R.string.mcat_no_projection)
            binding.readinessDetail.text = ""
            binding.readinessReasons.text = r.reasons.joinToString("\n") { "• $it" }
        } else {
            binding.readinessHeadline.text = "Projected MCAT: ${r.projected}"
            val detail =
                buildString {
                    append("Likely range: ${r.rangeLow} to ${r.rangeHigh}")
                    append("\nConfidence: ${r.confidence}")
                    r.performancePct?.let {
                        append("\nPerformance (ingested practice tests): $it% correct over ${r.questionAttempts} questions")
                    }
                    if (r.bestNextId != null) {
                        append("\nBest next thing to study: ${r.bestNextId} - ${r.bestNextName}")
                    }
                }
            binding.readinessDetail.text = detail
            binding.readinessReasons.text = r.reasons.joinToString("\n") { "• $it" }
        }
        binding.readinessDisclaimer.text = r.disclaimer
    }

    private fun renderMemory(m: MctMemoryScore?) {
        if (m == null || m.abstained) {
            binding.memoryHeadline.text = getString(R.string.mcat_no_score)
            binding.memoryDetail.text = ""
            binding.memoryReasons.text = m?.reasons?.joinToString("\n") { "• $it" } ?: ""
            return
        }
        binding.memoryHeadline.text = "${m.pointEstimatePct?.let { "%.0f".format(it) }}%"
        binding.memoryDetail.text =
            buildString {
                append("Likely range: ${"%.0f".format(m.rangeLowPct)}% to ${"%.0f".format(m.rangeHighPct)}%")
                append("\nHow sure: ${m.howSure}")
                append("\nTopic coverage: ${"%.0f".format(m.topicCoveragePct)}%")
            }
        binding.memoryReasons.text = m.reasons.joinToString("\n") { "• $it" }
    }

    private fun renderNtr(rows: List<MctConceptRow>) {
        val hasRows = rows.isNotEmpty()
        binding.ntrHeading.isVisible = hasRows
        binding.ntrExplanation.isVisible = hasRows
        binding.ntrList.isVisible = hasRows
        val shown = rows.take(NTR_TOP_N)
        ntrAdapter.submit(shown)
        val remaining = rows.size - shown.size
        binding.ntrMore.isVisible = remaining > 0
        if (remaining > 0) {
            binding.ntrMore.text = "… and $remaining more concepts with lower NTR."
        }
    }
}
