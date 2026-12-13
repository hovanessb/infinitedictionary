package com.hb.infinitedictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a Gemma model on the device; skipped otherwise. Reports whether it ran on the TPU, and how fast. */
@RunWith(AndroidJUnit4::class)
class GemmaAssistantTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun answersAQuestionAboutAWordFromItsEntry() {
        assumeTrue("no Gemma model installed", GemmaAssistant.modelFor(context) != null)
        val entry = Dictionary.get(context)!!.lookup("lucid")!!
        var start = System.nanoTime()
        val assistant = GemmaAssistant.get(context)!!
        val loadMs = (System.nanoTime() - start) / 1_000_000
        assistant.chat().use { chat ->
            start = System.nanoTime()
            val reply = chat.ask(Grounding.aboutWord(entry, "What does this word mean, in one or two simple sentences?", emptyList()))
            val askMs = (System.nanoTime() - start) / 1_000_000
            println("gemma on ${if (assistant.usesTpu) "TPU" else "CPU"}: loaded in $loadMs ms, answered in $askMs ms: $reply")
            assertTrue("empty reply", reply.isNotBlank())
        }
    }
}
