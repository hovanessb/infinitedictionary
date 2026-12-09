package com.hb.infinitedictionary

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.PriorityQueue
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Every meaning's EmbeddingGemma vector, from dictionary.vec (written by tools/build_full_dictionary.py).
 * The file is mapped into memory rather than read, so the ~250 MB never sits on the Java heap.
 *
 * Format: "IDVEC001", int32 dims, int32 count (little-endian), then per meaning an int32 id and `dims` bytes,
 * each round(x * 127) + 128.
 */
class VectorIndex private constructor(private val buffer: MappedByteBuffer, val dims: Int, val size: Int) {
    private val record = 4 + dims

    /** The meanings closest to [query] (a normalized vector), best first, with approximate cosine similarity. */
    fun search(query: FloatArray, limit: Int): List<Pair<Long, Float>> {
        require(query.size == dims) { "query has ${query.size} dimensions, the index $dims" }
        val chunks = THREADS.coerceAtMost(size.coerceAtLeast(1))
        val per = (size + chunks - 1) / chunks
        val tasks = (0 until chunks).map { c -> Callable { best(query, c * per, minOf(size, (c + 1) * per), limit) } }
        val merged = PriorityQueue<Pair<Long, Float>>(compareBy { it.second })
        for (part in pool.invokeAll(tasks).map { it.get() }) {
            for (hit in part) {
                merged.add(hit)
                if (merged.size > limit) merged.poll()
            }
        }
        return merged.sortedByDescending { it.second }
    }

    private fun best(query: FloatArray, from: Int, to: Int, limit: Int): List<Pair<Long, Float>> {
        val view = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val top = PriorityQueue<Pair<Long, Float>>(compareBy { it.second })
        for (i in from until to) {
            val at = HEADER + i * record
            var dot = 0f
            for (d in 0 until dims) dot += query[d] * ((view.get(at + 4 + d).toInt() and 0xFF) - 128)
            val score = dot / 127f
            if (top.size < limit) top.add(view.getInt(at).toLong() to score)
            else if (score > top.peek()!!.second) { top.poll(); top.add(view.getInt(at).toLong() to score) }
        }
        return top.toList()
    }

    companion object {
        private const val HEADER = 16
        private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        private val pool = Executors.newFixedThreadPool(THREADS) { Thread(it, "vector-search").apply { isDaemon = true } }

        fun open(file: File): VectorIndex {
            val buffer = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(8) { buffer.get(it) }  // absolute reads: ByteBuffer.get(index, array) needs Android 15
            check(String(magic) == "IDVEC001") { "${file.name} is not a dictionary vector file" }
            val dims = buffer.getInt(8)
            val count = buffer.getInt(12)
            check(buffer.capacity().toLong() >= HEADER + count.toLong() * (4 + dims)) { "${file.name} is incomplete" }
            return VectorIndex(buffer, dims, count)
        }
    }
}
