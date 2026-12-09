package com.hb.infinitedictionary

import android.content.Context
import android.os.Build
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
        const val TPU_MODEL = "gemma-4-E2B-it_Google_Tensor_G5.litertlm"
        const val CPU_MODEL = "gemma-4-E2B-it.litertlm"

        /**
         * Models sit directly in the app's own folder, next to the dictionary. A subfolder made by adb would be
         * owned by the shell user, and Android's storage rules then hide its contents from the app.
         */
        fun modelFolder(context: Context): File = requireNotNull(context.getExternalFilesDir(null))

        /** The model this device would use, or null when none has been copied over. */
        fun modelFor(context: Context): File? {
            val folder = modelFolder(context)
            val tpu = File(folder, TPU_MODEL).takeIf { it.exists() && isTensorG5() }
            return tpu ?: File(folder, CPU_MODEL).takeIf { it.exists() }
        }

        fun isTensorG5() = Build.VERSION.SDK_INT >= 31 &&
            (Build.SOC_MODEL.contains("Tensor G5", ignoreCase = true) || Build.SOC_MODEL.contains("Tensor_G5", ignoreCase = true))

        @Volatile private var instance: GemmaAssistant? = null

        /** Loads the model the first time (several seconds). Call from a background thread. */
        fun get(context: Context): GemmaAssistant? = if (!GEMMA_FEATURES) null else instance ?: synchronized(this) {
            instance ?: load(context.applicationContext)?.also { instance = it }
        }

        private fun load(context: Context): GemmaAssistant? {
            val model = modelFor(context) ?: return null
            val tpu = model.name == TPU_MODEL
            val backend = if (tpu) Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir) else Backend.CPU()
            val engine = Engine(EngineConfig(modelPath = model.path, backend = backend, cacheDir = context.cacheDir.path))
            engine.initialize()
            return GemmaAssistant(engine, tpu)
        }
    }
}
