package com.hb.infinitedictionary

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VectorIndexTest {
    /** Writes a file the way tools/build_full_dictionary.py does. */
    private fun file(vararg rows: Pair<Int, FloatArray>, magic: String = "IDVEC001"): File {
        val dims = rows.first().second.size
        val buffer = ByteBuffer.allocate(16 + rows.size * (4 + dims)).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(magic.toByteArray()).putInt(dims).putInt(rows.size)
        for ((id, v) in rows) {
            buffer.putInt(id)
            v.forEach { buffer.put((Math.round(it * 127).coerceIn(-128, 127) + 128).toByte()) }
        }
        return File.createTempFile("test", ".vec").apply { writeBytes(buffer.array()); deleteOnExit() }
    }

    @Test fun nearestMeaningsComeFirst() {
        val index = VectorIndex.open(file(
            7 to floatArrayOf(1f, 0f, 0f, 0f),
            8 to floatArrayOf(0.7f, 0.7f, 0f, 0f),
            9 to floatArrayOf(0f, 0f, 1f, 0f),
        ))
        val found = index.search(floatArrayOf(1f, 0.1f, 0f, 0f), limit = 2)
        assertEquals(listOf(7L, 8L), found.map { it.first })
        assertEquals(3, index.size)
    }

    @Test fun scoresApproximateCosineSimilarity() {
        val index = VectorIndex.open(file(1 to floatArrayOf(0.6f, 0.8f)))
        assertEquals(1.0, index.search(floatArrayOf(0.6f, 0.8f), 1).single().second.toDouble(), 0.02)
    }

    @Test fun aWrongFileIsRefused() {
        assertThrows(IllegalStateException::class.java) { VectorIndex.open(file(1 to floatArrayOf(1f), magic = "NOTAVEC1")) }
    }

    @Test fun aQueryOfTheWrongSizeIsRefused() {
        val index = VectorIndex.open(file(1 to floatArrayOf(1f, 0f)))
        assertThrows(IllegalArgumentException::class.java) { index.search(floatArrayOf(1f, 0f, 0f), 1) }
    }
}
