package com.greggdjs.keyboard.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide singleton holder for the in-memory 35,828-entry Diamond Jubilee Dictionary
 * and Dual Recognition Engine, shared between the system IME service and the Setup/Sandbox app.
 */
object GreggEngineProvider {

    private const val ASSET_DICTIONARY_FILE = "djs_dictionary.tsv"
    private const val ASSET_LEXICON_FILE = "english_lexicon.txt"

    val dictionary = DjsDictionaryRepository()
    val engine = GreggRecognitionEngine(dictionary)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun ensureLoadedAsync(context: Context, onReady: (() -> Unit)? = null) {
        if (dictionary.isLoaded) {
            onReady?.invoke()
            return
        }
        val appCtx = context.applicationContext
        scope.launch {
            if (!dictionary.isLoaded) {
                appCtx.assets.open(ASSET_DICTIONARY_FILE).use { stream ->
                    dictionary.loadFromStream(stream)
                }
                runCatching {
                    appCtx.assets.open(ASSET_LEXICON_FILE).use { lexStream ->
                        dictionary.loadSupplementaryLexicon(lexStream)
                    }
                }
            }
            if (onReady != null) {
                withContext(Dispatchers.Main) {
                    onReady()
                }
            }
        }
    }
}
