package com.github.maplesukid.lreader.core.tts

import android.content.Context
import com.github.maplesukid.lreader.core.tts.api.PackProgress
import com.github.maplesukid.lreader.core.tts.api.TtsPackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Adapter exposing TtsModelStorage through the pure tts-api port. */
class AndroidTtsPackManager(
    context: Context,
) : TtsPackManager {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val progress: StateFlow<Map<String, PackProgress>> =
        TtsModelStorage.progress.map { map ->
            map.mapValues { (_, p) ->
                PackProgress(
                    modelId = p.modelId,
                    downloading = p.downloading,
                    downloadedBytes = p.downloadedBytes,
                    totalBytes = p.totalBytes,
                    currentFile = p.currentFile,
                    error = p.error,
                )
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override fun startDownload(modelId: String) {
        TtsModelStorage.startDownload(appContext, modelId)
    }

    override fun cancelDownload(modelId: String) {
        TtsModelStorage.cancelDownload(modelId)
    }

    override fun isReady(modelId: String): Boolean =
        TtsModelStorage.isModelReady(appContext, modelId)

    override fun bytes(modelId: String): Long =
        TtsModelStorage.modelBytes(appContext, modelId)

    override fun totalBytes(): Long = TtsModelStorage.totalModelsBytes(appContext)

    override fun delete(modelId: String) {
        TtsModelStorage.deleteModel(appContext, modelId)
    }

    override fun deleteAll() {
        TtsModelStorage.deleteAllModels(appContext)
    }
}
