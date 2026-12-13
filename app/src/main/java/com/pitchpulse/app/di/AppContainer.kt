package com.pitchpulse.app.di

import android.content.Context
import com.pitchpulse.app.data.file.ReferenceFileStore
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.AppDatabase
import com.pitchpulse.app.data.repository.ImportRepository
import com.pitchpulse.app.data.repository.LiveSessionRepository
import com.pitchpulse.app.data.repository.MatchRepository
import com.pitchpulse.app.data.repository.MockWatchSyncRepository
import com.pitchpulse.app.data.repository.PitchRepository
import com.pitchpulse.app.data.repository.ReferenceRepository
import com.pitchpulse.app.data.repository.ThumbnailRepository
import com.pitchpulse.app.data.repository.WatchSyncRepository
import com.pitchpulse.app.data.repository.WearBridge
import com.pitchpulse.app.data.settings.SettingsRepository
import com.pitchpulse.app.service.ActiveMatchController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency container (no DI framework needed at this size). */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase.build(appContext)
    val trackStore = TrackFileStore(appContext.filesDir)
    val settingsRepository = SettingsRepository(appContext)
    val thumbnailRepository = ThumbnailRepository(appContext.filesDir, trackStore, database.matchDao())

    val liveSessionRepository = LiveSessionRepository(database.liveSessionDao())
    val pitchRepository = PitchRepository(database, database.pitchDao(), database.matchDao(), trackStore, thumbnailRepository)
    val matchRepository = MatchRepository(database, database.matchDao(), database.pitchDao(), trackStore, thumbnailRepository)

    val watchSyncRepository: WatchSyncRepository = MockWatchSyncRepository(
        appContext, trackStore, pitchRepository, matchRepository, thumbnailRepository, settingsRepository, liveSessionRepository,
    )
    val wearBridge = WearBridge(
        appContext, trackStore, pitchRepository, matchRepository, liveSessionRepository, watchSyncRepository,
        thumbnailRepository, settingsRepository, database.wearDeletionDao(),
    )

    val referenceFileStore = ReferenceFileStore(appContext.filesDir)
    val referenceRepository = ReferenceRepository(referenceFileStore)

    val importRepository = ImportRepository(
        appContext.cacheDir, trackStore, watchSyncRepository,
        pitchRepository, settingsRepository, referenceRepository,
    )

    init {
        ActiveMatchController.attachRepository(liveSessionRepository, appScope)
        appScope.launch {
            liveSessionRepository.observePendingImport().collect { wearBridge.refresh() }
        }
        appScope.launch {
            database.wearDeletionDao().observePending().collect { if (it.isNotEmpty()) wearBridge.refresh() }
        }
        appScope.launch { pitchRepository.observePitches().collect { wearBridge.publishPitchCatalog(it) } }
        appScope.launch { matchRepository.observeMatches().collect { wearBridge.publishHistory(it) } }
        appScope.launch {
            runCatching { matchRepository.backfillLegacyStats(settingsRepository.current()) }
        }
    }
}
