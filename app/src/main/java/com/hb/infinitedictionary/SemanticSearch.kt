package com.hb.infinitedictionary

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import java.io.File

/**
 * Search by meaning: EmbeddingGemma turns what you type into a vector, and [VectorIndex] finds the meanings whose
 * vectors are closest, so "someone who won't change their mind" finds "obstinate" with no words in common.
 * Needs dictionary.vec next to the dictionary, and the EmbeddingGemma model in models/.
 */
class SemanticSearch private constructor(private val engine: EmbeddingEngine, private val index: VectorIndex) {
    private val options = EmbeddingOptions(normalize = true, insertSpecialTokens = null, outputSize = index.dims)

    /** (meaning id, similarity) pairs, best first. */
    fun search(text: String, limit: Int = 30): List<Pair<Long, Float>> {
        val query = synchronized(engine) {
            engine.computeEmbedding(listOf(InputData.Text(QUERY_PREFIX + text.trim())), options).embedding
        }
        return index.search(query, limit)
    }

    companion object {
        private const val MODEL = "embeddinggemma-2-text-270m"
        const val CPU_MODEL = "$MODEL.litertlm"
        val TPU_MODEL: String? get() = tensorChip()?.let { tpuModelName(MODEL, it) }
        const val VECTORS = "dictionary.vec"

        /**
         * EmbeddingGemma's task label for queries. Tested on the Pixel 11 Pro against the dictionary's vectors (made
         * from the bare definitions): with this label 9 of 9 sample descriptions found an expected word in the top 30
         * (e.g. "refusing to change your mind" -> obstinate), against 5 of 9 with no label; "search result",
         * "sentence similarity" and "classification" labels did worse.
         */
        const val QUERY_PREFIX = "task: question answering | query: "
        private const val TAG = "SemanticSearch"

        @Volatile private var instance: SemanticSearch? = null
        @Volatile private var unavailable = false

        /** Null when the model or the vector file is not on this device. Loads once; call from a background thread. */
        fun get(context: Context): SemanticSearch? {
            if (unavailable || !GEMMA_FEATURES) return null
            return instance ?: synchronized(this) {
                instance ?: load(context.applicationContext).also { instance = it; unavailable = it == null }
            }
        }

        private fun load(context: Context): SemanticSearch? {
            val vectors = File(Dictionary.file(context).parentFile, VECTORS)
            if (!vectors.exists()) return null.also { Log.w(TAG, "no ${vectors.path}") }
            val folder = GemmaAssistant.modelFolder(context)
            val index = VectorIndex.open(vectors)
            fun open(model: File, backend: Backend) =
                EmbeddingEngine(EmbeddingEngineConfig(modelPath = model.path, backend = backend, cacheDir = context.cacheDir.path))
                    .also { it.initialize() }
            val tpu = TPU_MODEL?.takeIf { !Tpu.refused }?.let { GemmaAssistant.findModel(context, it) }
            if (tpu != null) {
                val engine = runCatching { open(tpu, Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)) }.getOrNull()
                if (engine != null && worksOn(engine, index.dims)) {
                    Log.i(TAG, "loaded ${tpu.name} on the TPU")
                    return SemanticSearch(engine, index)
                }
                engine?.close()
                Tpu.refused = true
                Log.w(TAG, "the TPU is not available to this app; using the CPU build")
            }
            val cpu = GemmaAssistant.findModel(context, CPU_MODEL)
                ?: return null.also { Log.w(TAG, "no CPU model in ${folder.path}: ${folder.list()?.toList()}") }
            Log.i(TAG, "loading ${cpu.name} on the CPU")
            return SemanticSearch(open(cpu, Backend.CPU()), index)
        }

        /** A refused TPU fails here, or returns an empty (all-zero) vector instead of a unit-length one. */
        private fun worksOn(engine: EmbeddingEngine, dims: Int): Boolean = runCatching {
            val v = engine.computeEmbedding(listOf(InputData.Text("dictionary")),
                                            EmbeddingOptions(normalize = true, insertSpecialTokens = null, outputSize = dims)).embedding
            v.size == dims && v.all { it.isFinite() } && v.sumOf { (it * it).toDouble() } > 0.5
        }.getOrDefault(false)
    }
}
