package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TensorChipTest {
    @Test fun pixel10And11ChipsAreRecognised() {
        assertEquals("G5", tensorChipOf("Tensor G5"))
        assertEquals("G6", tensorChipOf("Tensor G6"))
        assertEquals("G6", tensorChipOf("Google Tensor_G6"))
        assertEquals("G6", tensorChipOf("tensor g6"))
    }

    @Test fun otherChipsUseTheCpu() {
        assertNull(tensorChipOf("Tensor G4"))  // no Gemma 4 TPU build
        assertNull(tensorChipOf("SM8650"))
        assertNull(tensorChipOf(""))
    }

    @Test fun tpuModelNamesMatchTheDownloads() {
        assertEquals("gemma-4-E2B-it_Google_Tensor_G6.litertlm", tpuModelName("gemma-4-E2B-it", "G6"))
        assertEquals("embeddinggemma-2-text-270m_Google_Tensor_G6.litertlm", tpuModelName("embeddinggemma-2-text-270m", "G6"))
    }
}
