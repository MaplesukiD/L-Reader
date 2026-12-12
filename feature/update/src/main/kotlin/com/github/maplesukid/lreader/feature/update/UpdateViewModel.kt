package com.github.maplesukid.lreader.feature.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.update.api.UpdateController
import com.github.maplesukid.lreader.core.update.api.UpdateState
import kotlinx.coroutines.flow.StateFlow

class UpdateViewModel(
    private val controller: UpdateController,
    val currentVersion: AppVersion,
) : ViewModel() {

    val state: StateFlow<UpdateState> = controller.state

    fun check() = controller.check()
    fun download() = controller.download()
    fun cancelDownload() = controller.cancelDownload()
    fun install() = controller.install()
    fun dismiss() = controller.dismiss()

    override fun onCleared() {
        // controller is app-scoped; no release here
    }
}
