// Copyright: Aryan Verma and contributors
// SPDX-License-Identifier: GPL-3.0-or-later
//
// MCAT fork addition. Loads the concept taxonomy that drives the concept-aware
// Need-to-Review (NTR) engine (see the Rust `ConceptsService`). The taxonomy is
// bundled as an asset (assets/mcat/taxonomy.json) and mirrors the desktop fork's
// mcat/taxonomy.json. Everything here is deterministic -- no AI.

package com.ichi2.anki.mcat

import android.content.Context
import anki.concepts.ConceptRule
import anki.concepts.ConceptTaxonomy
import org.json.JSONObject
import timber.log.Timber

/** One taxonomy concept, enriched with the human-facing metadata the NTR list shows. */
data class MctConcept(
    val id: String,
    val name: String,
    val section: String,
    val topicWeight: Double,
    val tagPatterns: List<String>,
)

/**
 * The parsed taxonomy: the protobuf [ConceptTaxonomy] the backend expects, plus a
 * concept-id -> metadata map for labelling, and the total concept count (the
 * denominator for topic coverage).
 */
class MctTaxonomyData(
    val concepts: List<MctConcept>,
) {
    val conceptsTotal: Int get() = concepts.size

    private val byId: Map<String, MctConcept> = concepts.associateBy { it.id }

    fun meta(id: String): MctConcept? = byId[id]

    /** Build the protobuf taxonomy passed to `backend.conceptMastery`. */
    fun toProto(): ConceptTaxonomy =
        ConceptTaxonomy
            .newBuilder()
            .addAllRules(
                concepts.map { c ->
                    ConceptRule
                        .newBuilder()
                        .setId(c.id)
                        .setTopicWeight(c.topicWeight)
                        .addAllTagPatterns(c.tagPatterns)
                        .build()
                },
            ).build()
}

object MctTaxonomy {
    const val ASSET_PATH = "mcat/taxonomy.json"

    /**
     * Read and parse the bundled taxonomy. Uses org.json (already a project
     * dependency) rather than kotlinx.serialization to keep the module free of
     * extra plugin wiring. Returns an empty taxonomy if the asset is missing or
     * malformed; callers then abstain rather than scoring against nothing.
     */
    fun load(context: Context): MctTaxonomyData =
        try {
            val text =
                context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
            parse(text)
        } catch (e: Exception) {
            Timber.w(e, "Failed to load MCAT taxonomy asset")
            MctTaxonomyData(emptyList())
        }

    fun parse(text: String): MctTaxonomyData {
        val root = JSONObject(text)
        val arr = root.optJSONArray("concepts") ?: return MctTaxonomyData(emptyList())
        val concepts = ArrayList<MctConcept>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val id = c.optString("id")
            if (id.isEmpty()) continue
            val patternsJson = c.optJSONArray("tag_patterns")
            val patterns =
                if (patternsJson == null) {
                    emptyList()
                } else {
                    (0 until patternsJson.length()).map { patternsJson.getString(it) }
                }
            concepts.add(
                MctConcept(
                    id = id,
                    name = c.optString("name", id),
                    section = c.optString("section", ""),
                    topicWeight = c.optDouble("topic_weight", 1.0),
                    tagPatterns = patterns,
                ),
            )
        }
        return MctTaxonomyData(concepts)
    }
}
