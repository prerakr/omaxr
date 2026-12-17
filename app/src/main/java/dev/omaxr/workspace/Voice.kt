package dev.omaxr.workspace

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Speech to text with the standard Android recognizer, which Horizon OS v210+ provides. On Quest 3
 * and 3S it uses the on-device recognizer, so audio stays on the headset (English only); elsewhere it
 * falls back to the default, which may use Meta's cloud recognition. Main thread only.
 */
class Voice(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onState: (listening: Boolean, message: String?) -> Unit,
) {
  private var recognizer: SpeechRecognizer? = null

  var listening = false
    private set

  val onDevice: Boolean by lazy { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }

  fun toggle() = if (listening) stop() else start()

  fun start() {
    if (listening) return
    val r = recognizer ?: create().also { recognizer = it }
    listening = true
    onState(true, null)
    r.startListening(
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          // Punctuated prose rather than lowercase search-style text.
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
          putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        })
  }

  /** Ends the session early; the final result still arrives. */
  fun stop() {
    recognizer?.stopListening()
  }

  fun destroy() {
    recognizer?.destroy()
    recognizer = null
    listening = false
  }

  private fun create(): SpeechRecognizer {
    val r =
        if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)
    r.setRecognitionListener(
        object : RecognitionListener {
          override fun onPartialResults(partialResults: Bundle?) {
            first(partialResults)?.takeIf { it.isNotBlank() }?.let(onPartial)
          }

          override fun onResults(results: Bundle?) {
            listening = false
            val text = first(results).orEmpty().trim()
            onState(false, if (text.isEmpty()) "Didn't catch that" else null)
            if (text.isNotEmpty()) onFinal(text)
          }

          override fun onError(error: Int) {
            listening = false
            Log.w("omaxr-voice", "recognizer error $error")
            if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error == SpeechRecognizer.ERROR_CLIENT) {
              destroy()
            }
            onState(false, message(error))
          }

          override fun onReadyForSpeech(params: Bundle?) = onState(true, "Listening…")

          override fun onBeginningOfSpeech() = Unit

          override fun onRmsChanged(rmsdB: Float) = Unit

          override fun onBufferReceived(buffer: ByteArray?) = Unit

          override fun onEndOfSpeech() = Unit

          override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    return r
  }

  private fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

  private fun message(error: Int) =
      when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone blocked: check mic access"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy: try again"
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error: try again"
        SpeechRecognizer.ERROR_AUDIO -> "Couldn't start the microphone"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Language not supported"
        else -> "Speech error $error"
      }
}
