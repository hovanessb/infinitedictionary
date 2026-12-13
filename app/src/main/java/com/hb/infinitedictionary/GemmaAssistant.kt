package com.hb.infinitedictionary

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Gemma on the phone. The model files are copied to the app's private folder during development and
 * built into the OS image later. Conversations live only in memory: nothing is written to storage.
 */
class GemmaAssistant private constructor(private val engine: Engine, val usesTpu: Boolean) : AutoCloseable {

    /** One conversation: the grounding goes in first, follow-up questions keep its context until it is closed. */
    inner class Chat internal constructor(private val conversation: Conversation) : AutoCloseable {
        fun ask(text: String): String =
            conversation.sendMessage(Message.user(text)).contents.contents
                .filterIsInstance<Content.Text>().joinToString("") { it.text }.trim()

        override fun close() = conversation.close()
    }

    fun chat(): Chat = Chat(
        engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(Grounding.SYSTEM),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3, seed = 0),
            ),
        ),
    )

    override fun close() = engine.close()

    companion object {
        private const val MODEL = "gemma-4-E2B-it"
        const val CPU_MODEL = "$MODEL.litertlm"
        /** The TPU build for this phone's chip (e.g. ..._Google_Tensor_G6.litertlm on a Pixel 11), or null. */
        val TPU_MODEL: String? get() = tensorChip()?.let { tpuModelName(MODEL, it) }

        /**
         * Models sit directly in the app's own folder, next to the dictionary. A subfolder made by adb would be
         * owned by the shell user, and Android's storage rules then hide its contents from the app.
         */
        fun modelFolder(context: Context): File = requireNotNull(context.getExternalFilesDir(null))

        /**
         * A model file by name: the app's internal storage first, then [modelFolder]. The TPU loader reads weights
         * with preadv2, which shared storage (served through FUSE) does not support, so TPU builds of large models
         * must sit in internal storage; tools/install-on-device.sh puts them there.
         */
        /**
         * The TPU build of Gemma must be read from internal storage (see [findModel]). A release build cannot be
         * given files there over USB, so the first start moves it in from the shared folder: about half a minute,
         * once. Left where it is if there is not enough room; it then fails over to the CPU build.
         */
        private fun movedInside(context: Context, model: File): File {
            val inside = File(context.noBackupFilesDir, model.name)
            if (model == inside) return model
            if (context.noBackupFilesDir.usableSpace < model.length() + 512L * 1024 * 1024) return model
            val part = File(inside.path + ".part")
            return runCatching {
                FileInputStream(model).channel.use { from ->
                    FileOutputStream(part).use { out ->
                        var done = 0L
                        while (done < from.size()) done += from.transferTo(done, from.size() - done, out.channel)
                        out.fd.sync()
                    }
                }
                check(part.length() == model.length() && part.renameTo(inside))
                model.delete()
                inside
            }.getOrElse { part.delete(); model }
        }

        fun findModel(context: Context, name: String): File? =
            listOf(context.noBackupFilesDir, modelFolder(context)).map { File(it, name) }.firstOrNull { it.exists() }

        /** The model this device would use, or null when none has been copied over. */
        fun modelFor(context: Context): File? {
            // Search by meaning tries the TPU first with a quick test; if this app may not use it, neither may Gemma.
            SemanticSearch.get(context)
            val tpu = TPU_MODEL?.takeIf { !Tpu.refused }?.let { findModel(context, it) }
            return tpu ?: findModel(context, CPU_MODEL)
        }

        @Volatile private var instance: GemmaAssistant? = null

        /** Loads the model the first time (several seconds). Call from a background thread. */
        fun get(context: Context): GemmaAssistant? = if (!GEMMA_FEATURES) null else instance ?: synchronized(this) {
            instance ?: load(context.applicationContext)?.also { instance = it }
        }

        private fun load(context: Context): GemmaAssistant? {
            val model = modelFor(context) ?: return null
            val tpu = model.name == TPU_MODEL
            fun open(file: File, backend: Backend) =
                Engine(EngineConfig(modelPath = file.path, backend = backend, cacheDir = context.cacheDir.path)).also { it.initialize() }
            if (tpu) {
                val model = movedInside(context, model)
                runCatching { open(model, Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)) }
                    .onSuccess { return GemmaAssistant(it, true) }
                Tpu.refused = true
            }
            val cpu = findModel(context, CPU_MODEL) ?: return null
            return GemmaAssistant(open(cpu, Backend.CPU()), false)
        }
    }
}
