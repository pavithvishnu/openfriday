package app.openfriday.assistant

import app.openfriday.life.DocumentVault
import app.openfriday.life.JournalStore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "What did I write about the car?": finds journal entries, documents and things Friday was told to remember
 * by meaning, with EmbeddingGemma on the phone. Falls back to plain word matching when it isn't downloaded.
 * Nothing leaves the phone, and the vectors are only kept in memory.
 */
@Singleton
class LocalSearch @Inject constructor(
    private val local: LocalModels,
    private val journal: JournalStore,
    private val vault: DocumentVault,
    private val memory: FridayMemory,
) {
    data class Hit(val source: String, val title: String, val text: String, val route: String, val score: Double)

    private val cache = HashMap<String, FloatArray>()

    private fun items(): List<Hit> =
        journal.entries.value.map { e ->
            Hit("journal", java.time.Instant.ofEpochMilli(e.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(), e.text, "journal", 0.0)
        } + vault.all().map { d -> Hit("document", d.title, d.text, "documents", 0.0) } +
            memory.all().map { f -> Hit("memory", "You told me", f.text, "", 0.0) }

    suspend fun search(query: String, limit: Int = 3): List<Hit> {
        val all = items()
        if (all.isEmpty()) return emptyList()
        val keys = all.map { "${it.source}:${it.title}:${it.text.hashCode()}" }
        val missing = all.indices.filter { keys[it] !in cache }
        val vectors = if (local.has(LocalModels.EMBED)) {
            val fresh = if (missing.isEmpty()) emptyList() else local.embed(missing.map { "${all[it].title}. ${all[it].text}" })
            fresh?.forEachIndexed { n, v -> cache[keys[missing[n]]] = v }
            local.embed(listOf(query))?.firstOrNull()
        } else null
        val scored = if (vectors != null) all.mapIndexedNotNull { i, h ->
            cache[keys[i]]?.let { v -> h.copy(score = dot(vectors, v)) }
        } else {
            val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
            all.map { h -> h.copy(score = words.count { w -> h.text.lowercase().contains(w) || h.title.lowercase().contains(w) }.toDouble() / words.size.coerceAtLeast(1)) }
        }
        val floor = if (vectors != null) 0.25 else 0.34
        return scored.filter { it.score >= floor }.sortedByDescending { it.score }.take(limit)
    }

    val smart: Boolean get() = local.has(LocalModels.EMBED)

    private fun dot(a: FloatArray, b: FloatArray): Double { var s = 0.0; for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]; return s }
}
