package com.ioniq.auto

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.car.app.versioning.CarAppApiLevels
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.ioniq.ble.ObdTransport
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.ha.HomeAssistantClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Android Auto visual telemetry dashboard built on the Jetpack Android for Cars
 * App Library (`androidx.car.app`, category `IOT`).
 *
 * Replaces the legacy audio-only `MediaBrowserService` so Android Auto renders
 * live dark Cyan Kinetic gauge widget cards (`GridTemplate`) and drill-down
 * telemetry panes (`PaneTemplate`) without interrupting music apps like Qobuz.
 */
class IoniqCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = IoniqCarSession()
}

internal class IoniqCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        val repo = VehicleRepository.getInstance(carContext)
        return IoniqTelemetryCarScreen(carContext, repo)
    }
}

/**
 * Primary multi-tab visual dashboard screen on Android Auto:
 *  - **Telemetry**: 8 dark M3 Expressive Canvas gauge widget tiles (SOC Ring, 800V Pack,
 *    Health & Energy, Cell Balance, Temperatures, 4-Corner Tires, 12V Aux, Lifetime).
 *  - **Pack & Cells**: Split hero graphic + structured HV battery, cell delta & thermal rows.
 *  - **Tires & 12V**: Per-corner FL/FR/RL/RR tire gauges + 12V Aux battery tile.
 */
internal class IoniqTelemetryCarScreen(
    carContext: CarContext,
    private val repo: VehicleRepository
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var activeTabId: String = AutoDashboardModel.TAB_OVERVIEW

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                collectJob?.cancel()
                collectJob = scope.launch {
                    combine(
                        repo.vehicleState,
                        repo.connectionState,
                        repo.telemetrySource,
                        repo.isRemoteSyncing
                    ) { t, conn, src, syncing ->
                        listOf(t?.timestamp ?: -1L, conn, src, syncing)
                    }.collect {
                        invalidate()
                    }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                collectJob?.cancel()
                collectJob = null
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val telemetry = repo.vehicleState.value
        val connState = repo.connectionState.value
        val source = repo.telemetrySource.value
        val apiLevel = carContext.carAppApiLevel

        return if (apiLevel >= CarAppApiLevels.LEVEL_6) {
            buildTabbedDashboard(telemetry, connState, source, apiLevel)
        } else {
            buildStandaloneGrid(telemetry, connState, source, apiLevel)
        }
    }

    private fun buildTabbedDashboard(
        telemetry: com.ioniq.data.model.VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: com.ioniq.bluelink.TelemetrySource,
        apiLevel: Int
    ): Template {
        val contentTemplate: Template = when (activeTabId) {
            AutoDashboardModel.TAB_PACK -> buildPackPaneContent(telemetry, connState, source, apiLevel, insideTab = true)
            AutoDashboardModel.TAB_TIRES_AUX -> buildGridContent(
                tiles = AutoDashboardModel.buildTiresAndAuxTiles(telemetry),
                apiLevel = apiLevel,
                insideTab = true,
                title = null
            )
            else -> buildGridContent(
                tiles = AutoDashboardModel.buildOverviewTiles(telemetry, connState, source),
                apiLevel = apiLevel,
                insideTab = true,
                title = null
            )
        }

        return TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                activeTabId = tabContentId
                invalidate()
            }
        })
            .setHeaderAction(Action.APP_ICON)
            .addTab(
                Tab.Builder()
                    .setContentId(AutoDashboardModel.TAB_OVERVIEW)
                    .setTitle("Telemetry")
                    .setIcon(AutoTileRenderer.renderTabIcon(AutoDashboardModel.TAB_OVERVIEW))
                    .build()
            )
            .addTab(
                Tab.Builder()
                    .setContentId(AutoDashboardModel.TAB_PACK)
                    .setTitle("Pack & Cells")
                    .setIcon(AutoTileRenderer.renderTabIcon(AutoDashboardModel.TAB_PACK))
                    .build()
            )
            .addTab(
                Tab.Builder()
                    .setContentId(AutoDashboardModel.TAB_TIRES_AUX)
                    .setTitle("Tires & 12V")
                    .setIcon(AutoTileRenderer.renderTabIcon(AutoDashboardModel.TAB_TIRES_AUX))
                    .build()
            )
            .setActiveTabContentId(activeTabId)
            .setTabContents(TabContents.Builder(contentTemplate).build())
            .build()
    }

    private fun buildStandaloneGrid(
        telemetry: com.ioniq.data.model.VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: com.ioniq.bluelink.TelemetrySource,
        apiLevel: Int
    ): Template = buildGridContent(
        tiles = AutoDashboardModel.buildOverviewTiles(telemetry, connState, source),
        apiLevel = apiLevel,
        insideTab = false,
        title = AutoDashboardModel.headerTitle(telemetry, connState, source)
    )

    private fun buildGridContent(
        tiles: List<AutoDashboardModel.DashboardTile>,
        apiLevel: Int,
        insideTab: Boolean,
        title: String?
    ): GridTemplate {
        val listBuilder = ItemList.Builder()
        for (tile in tiles) {
            listBuilder.addItem(
                GridItem.Builder()
                    .setTitle(tile.gridTitle)
                    .setText(tile.gridSubtitle.ifBlank { tile.footerText })
                    .setImage(
                        AutoTileRenderer.renderTileIcon(tile),
                        GridItem.IMAGE_TYPE_LARGE
                    )
                    .setOnClickListener {
                        screenManager.push(IoniqDetailCarScreen(carContext, repo, tile.id))
                    }
                    .build()
            )
        }

        val builder = GridTemplate.Builder()
            .setSingleList(listBuilder.build())

        if (apiLevel >= CarAppApiLevels.LEVEL_7) {
            runCatching { builder.setItemSize(GridTemplate.ITEM_SIZE_LARGE) }
        }

        if (!insideTab && title != null) {
            if (apiLevel >= CarAppApiLevels.LEVEL_7) {
                val headerBuilder = Header.Builder()
                    .setStartHeaderAction(Action.APP_ICON)
                    .setTitle(title)
                buildSyncActionIfAvailable()?.let { headerBuilder.addEndHeaderAction(it) }
                builder.setHeader(headerBuilder.build())
            } else {
                @Suppress("DEPRECATION")
                builder.setHeaderAction(Action.APP_ICON).setTitle(title)
                buildSyncActionIfAvailable()?.let { action ->
                    @Suppress("DEPRECATION")
                    builder.setActionStrip(ActionStrip.Builder().addAction(action).build())
                }
            }
        }
        return builder.build()
    }

    private fun buildPackPaneContent(
        telemetry: com.ioniq.data.model.VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: com.ioniq.bluelink.TelemetrySource,
        apiLevel: Int,
        insideTab: Boolean
    ): PaneTemplate {
        val spec = AutoDashboardModel.buildPackPaneSpec(telemetry, connState, source)
        val paneBuilder = Pane.Builder()
        if (apiLevel >= CarAppApiLevels.LEVEL_4) {
            paneBuilder.setImage(AutoTileRenderer.renderTileIcon(spec.heroTile, width = 440, height = 360))
        }
        spec.rows.take(4).forEach { rowSpec ->
            val rowBuilder = Row.Builder()
                .setTitle(rowSpec.title)
                .addText(rowSpec.line1)
                .setImage(AutoTileRenderer.renderRowBadgeIcon(rowSpec.tone), Row.IMAGE_TYPE_SMALL)
            if (!rowSpec.line2.isNullOrBlank()) {
                rowBuilder.addText(rowSpec.line2)
            }
            paneBuilder.addRow(rowBuilder.build())
        }
        buildSyncActionIfAvailable()?.let { paneBuilder.addAction(it) }

        val templateBuilder = PaneTemplate.Builder(paneBuilder.build())
        if (!insideTab) {
            if (apiLevel >= CarAppApiLevels.LEVEL_7) {
                templateBuilder.setHeader(
                    Header.Builder()
                        .setStartHeaderAction(Action.APP_ICON)
                        .setTitle(spec.headerTitle)
                        .build()
                )
            } else {
                @Suppress("DEPRECATION")
                templateBuilder.setHeaderAction(Action.APP_ICON).setTitle(spec.headerTitle)
            }
        }
        return templateBuilder.build()
    }

    private fun buildSyncActionIfAvailable(): Action? {
        val connected = repo.connectionState.value == ObdTransport.ConnectionState.CONNECTED
        val canSyncRemote = repo.haState.value == HomeAssistantClient.HaState.AUTHENTICATED ||
            repo.bluelinkClient.isConfigured.value
        if (connected || !canSyncRemote) return null
        val syncing = repo.isRemoteSyncing.value
        return Action.Builder()
            .setTitle(if (syncing) "Syncing…" else "Sync Cached")
            .setOnClickListener {
                if (!repo.isRemoteSyncing.value) {
                    Timber.i("Android Auto triggered cached remote sync (no 12V wake)")
                    repo.syncRemoteStatus(forceWake = false)
                }
            }
            .build()
    }
}

/**
 * Drill-down detail screen pushed when the driver taps any telemetry widget card.
 * Always provides `Action.BACK` and updates live while open.
 */
internal class IoniqDetailCarScreen(
    carContext: CarContext,
    private val repo: VehicleRepository,
    private val tileId: String
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                collectJob?.cancel()
                collectJob = scope.launch {
                    combine(
                        repo.vehicleState,
                        repo.connectionState,
                        repo.telemetrySource
                    ) { t, conn, src ->
                        Triple(t?.timestamp ?: -1L, conn, src)
                    }.collect {
                        invalidate()
                    }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                collectJob?.cancel()
                collectJob = null
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val telemetry = repo.vehicleState.value
        val connState = repo.connectionState.value
        val source = repo.telemetrySource.value
        val apiLevel = carContext.carAppApiLevel

        val spec = AutoDashboardModel.buildDetailSpec(tileId, telemetry, connState, source)
        val paneBuilder = Pane.Builder()
        if (apiLevel >= CarAppApiLevels.LEVEL_4) {
            paneBuilder.setImage(AutoTileRenderer.renderTileIcon(spec.heroTile, width = 440, height = 360))
        }
        spec.rows.take(4).forEach { rowSpec ->
            val rowBuilder = Row.Builder()
                .setTitle(rowSpec.title)
                .addText(rowSpec.line1)
                .setImage(AutoTileRenderer.renderRowBadgeIcon(rowSpec.tone), Row.IMAGE_TYPE_SMALL)
            if (!rowSpec.line2.isNullOrBlank()) {
                rowBuilder.addText(rowSpec.line2)
            }
            paneBuilder.addRow(rowBuilder.build())
        }

        val templateBuilder = PaneTemplate.Builder(paneBuilder.build())
        if (apiLevel >= CarAppApiLevels.LEVEL_7) {
            templateBuilder.setHeader(
                Header.Builder()
                    .setStartHeaderAction(Action.BACK)
                    .setTitle(spec.headerTitle)
                    .build()
            )
        } else {
            @Suppress("DEPRECATION")
            templateBuilder.setHeaderAction(Action.BACK).setTitle(spec.headerTitle)
        }
        return templateBuilder.build()
    }
}
