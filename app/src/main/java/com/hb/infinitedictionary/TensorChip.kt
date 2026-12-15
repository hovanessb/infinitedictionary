package com.hb.infinitedictionary

import android.os.Build

/**
 * The Google Tensor chips that Gemma has TPU builds for. Each build only runs on its own chip: a Pixel 10 has a
 * Tensor G5, a Pixel 11 a Tensor G6. Other phones use the CPU builds.
 */
val TPU_CHIPS = setOf("G5", "G6")

/** "G6" from a chip name such as "Tensor G6" or "Tensor_G6", if it is one with TPU builds; otherwise null. */
fun tensorChipOf(socModel: String): String? =
    Regex("Tensor[ _]?(G\\d+)", RegexOption.IGNORE_CASE).find(socModel)?.groupValues?.get(1)?.uppercase()
        ?.takeIf { it in TPU_CHIPS }

/** This phone's Tensor chip with TPU builds, or null. Build.SOC_MODEL exists from Android 12. */
fun tensorChip(): String? = if (Build.VERSION.SDK_INT >= 31) tensorChipOf(Build.SOC_MODEL) else null

/** The TPU build of a model for [chip]: "gemma-4-E2B-it" → "gemma-4-E2B-it_Google_Tensor_G6.litertlm". */
fun tpuModelName(base: String, chip: String) = "${base}_Google_Tensor_$chip.litertlm"

/**
 * Whether the TPU works for this app. On Android 17, an app targeting API 37 is refused the NPU unless its manifest
 * declares android.hardware.npu (ours does); a refused app gets errors or empty results. Set by [SemanticSearch]'s
 * first load, which tries a test embedding; if it fails, both models use their CPU builds instead. (The TPU
 * service's allowlist only covers compiling models on the phone; our models come precompiled.)
 */
object Tpu {
    @Volatile var refused = false
}
