// Copyright: Aryan Verma and contributors
// SPDX-License-Identifier: GPL-3.0-or-later
//
// MCAT fork addition. Renders the "Need-to-Review (NTR) by concept" list, the
// Android analogue of the desktop panel's NTR breakdown diagram. Each row shows
// the concept, a colour-coded urgency bar (relative to the highest NTR shown),
// and the numbers behind the score so it "shows its work". No AI.

package com.ichi2.anki.mcat

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ichi2.anki.databinding.ItemMctNtrBinding
import kotlin.math.roundToInt

class MctNtrAdapter :
    ListAdapter<MctConceptRow, MctNtrAdapter.ViewHolder>(DIFF) {
    /** Highest NTR in the currently-shown set; the bars are scaled to it. */
    private var maxNtr: Double = 1.0

    fun submit(rows: List<MctConceptRow>) {
        maxNtr = rows.maxOfOrNull { it.ntr }?.takeIf { it > 0.0 } ?: 1.0
        submitList(rows)
    }

    inner class ViewHolder(
        private val binding: ItemMctNtrBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: MctConceptRow) {
            binding.conceptLabel.text = "${row.conceptId} - ${row.name}"

            val frac = (row.ntr / maxNtr).coerceIn(0.0, 1.0)
            val color =
                when {
                    frac >= 0.66 -> URGENT
                    frac >= 0.33 -> MODERATE
                    else -> LOW
                }
            binding.ntrBar.progress = (frac * 1000).roundToInt()
            binding.ntrBar.progressTintList = ColorStateList.valueOf(color)
            binding.ntrValue.text = "NTR ${"%.2f".format(row.ntr)}"
            binding.ntrValue.setTextColor(color)

            binding.conceptDetail.text = detailText(row)
        }
    }

    private fun detailText(r: MctConceptRow): String {
        val parts = ArrayList<String>()
        parts.add("weight x${trimWeight(r.topicWeight)}")
        if (r.cardsTotal > 0) {
            parts.add("card recall ${(r.avgRecall * 100).roundToInt()}% (${r.cardsTotal} cards)")
        } else {
            parts.add("no card data")
        }
        if (r.questionsTotal > 0) {
            parts.add(
                "questions ${r.questionsCorrect}/${r.questionsTotal} " +
                    "(${(r.questionAccuracy * 100).roundToInt()}%)",
            )
        } else {
            parts.add("no questions yet")
        }
        return parts.joinToString("   ")
    }

    /** Mimic Python's `%.2g` for the weight multiplier (drop trailing zeros). */
    private fun trimWeight(w: Double): String {
        val s = "%.2f".format(w)
        return s.trimEnd('0').trimEnd('.')
    }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding = ItemMctNtrBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
    ) {
        holder.bind(getItem(position))
    }

    companion object {
        private val URGENT = Color.parseColor("#c0392b")
        private val MODERATE = Color.parseColor("#e67e22")
        private val LOW = Color.parseColor("#27ae60")

        private val DIFF =
            object : DiffUtil.ItemCallback<MctConceptRow>() {
                override fun areItemsTheSame(
                    oldItem: MctConceptRow,
                    newItem: MctConceptRow,
                ): Boolean = oldItem.conceptId == newItem.conceptId

                override fun areContentsTheSame(
                    oldItem: MctConceptRow,
                    newItem: MctConceptRow,
                ): Boolean = oldItem == newItem
            }
    }
}
