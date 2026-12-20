package com.example.danmuapiapp.data.service

import android.content.Context
import com.example.danmuapiapp.data.parser.EnvVarConfigLoader
import com.example.danmuapiapp.domain.repository.CoreRepository
import com.example.danmuapiapp.domain.repository.RuntimeRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class CoreExportFormats @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: RuntimeRepository,
    private val cores: CoreRepository
) {
    // Root uses a synchronized copy of the installed core. Read the source without starting su.
    // Re-read after a same-version PR install or rollback, even when the variant did not change.
    fun observe(scope: CoroutineScope) = combine(
        runtime.runtimeState.map { it.variant }.distinctUntilChanged(),
        cores.coreInfoList,
        cores.operationState.map { it.isActive }.distinctUntilChanged()
    ) { variant, _, _ ->
        EnvVarConfigLoader.exportFormats(NodeProjectManager.coreDir(context, variant.key))
    }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Eagerly, EnvVarConfigLoader.basicFormats)
}
