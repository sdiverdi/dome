package com.sdiverdi.dome.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sdiverdi.dome.data.Item

/**
 * Push-to-talk speech capture on Android's speech recognizer. [start] when the finger goes
 * down, [release] when it lifts; [onResult] then gets the whole transcript. The recognizer
 * stops by itself after a pause, so while the finger is still down it is restarted and the
 * pieces are joined. Use from the main thread only.
 */
class VoiceCapture(
    private val context: Context,
    private val onResult: (text: String, target: Item?) -> Unit,
    private val onNothingHeard: () -> Unit,
) {
    /** Listening, or finishing after release. */
    var active by mutableStateOf(false)
        private set
    /** What has been heard so far. */
    var transcript by mutableStateOf("")
        private set
    /** The item being spoken to, if the user is holding one. */
    var target by mutableStateOf<Item?>(null)
        private set

    private var recognizer: SpeechRecognizer? = null
    private var held = false
    private val segments = mutableListOf<String>()
    private var partial = ""

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        // Ask for long pauses before it gives up; many recognizers ignore this, hence the restarts.
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            best(results)?.let { segments += it }
            partial = ""
            update()
            if (held) listen() else finish()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            partial = best(partialResults).orEmpty()
            update()
        }

        override fun onError(error: Int) {
            partial = ""
            // A pause or silence while still held: keep listening.
            if (held && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                listen()
            } else {
                finish()
            }
        }

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun start(item: Item?) {
        if (active) return
        segments.clear()
        partial = ""
        transcript = ""
        target = item
        held = true
        active = true
        listen()
    }

    /** The finger lifted: stop and deliver what was heard. */
    fun release() {
        if (!held) return
        held = false
        recognizer?.stopListening()
    }

    fun destroy() {
        held = false
        recognizer?.destroy()
        recognizer = null
        active = false
    }

    private fun listen() {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        r.cancel()
        r.startListening(intent)
    }

    private fun finish() {
        if (!active) return
        val text = (segments + partial).filter { it.isNotBlank() }.joinToString(" ").trim()
        val item = target
        active = false
        held = false
        target = null
        transcript = ""
        segments.clear()
        partial = ""
        recognizer?.cancel()
        if (text.isEmpty()) onNothingHeard() else onResult(text, item)
    }

    private fun update() {
        transcript = (segments + partial).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}
