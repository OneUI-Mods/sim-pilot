package dev.simpilot

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private lateinit var repository: SimRepository
    private val binderListener = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        ShellUserServiceManager.reset()
        refresh()
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        DiagnosticLog.info(
            this,
            "activity_opened",
            getString(R.string.log_activity_opened),
            mapOf("userUnlocked" to getSystemService(UserManager::class.java).isUserUnlocked),
        )
        splash.setOnExitAnimationListener { provider ->
            if (!ValueAnimator.areAnimatorsEnabled()) {
                provider.remove()
                return@setOnExitAnimationListener
            }
            provider.view
                .animate()
                .alpha(0f)
                .scaleX(1.06f)
                .scaleY(1.06f)
                .setDuration(260L)
                .setListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            provider.remove()
                        }
                    },
                )
                .start()
        }
        enableEdgeToEdge()
        repository = SimRepository(this, mainExecutor)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        setContent {
            var dynamicColor by remember { mutableStateOf(isMaterialYouEnabled(this)) }
            SimPilotTheme(dynamicColor) {
                SimPilotApp(repository, dynamicColor) { enabled ->
                    setMaterialYouEnabled(this, enabled)
                    dynamicColor = enabled
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        repository.close()
        super.onDestroy()
    }

    private fun refresh() {
        val ready = ShizukuBridge.isReady()
        val granted = ready && ShizukuBridge.isGranted()
        AppState.update {
            it.copy(
                shizukuReady = ready,
                shizukuGranted = granted,
                switchBackend =
                    when {
                        !ready -> getString(R.string.shizuku_waiting)
                        !granted -> getString(R.string.shizuku_check_after_grant)
                        else -> it.switchBackend
                    },
                backendChecked = if (granted) it.backendChecked else false,
                supportedRoles = if (granted) it.supportedRoles else emptySet(),
            )
        }
        repository.refresh()
    }
}

private val LightFallbackColors =
    lightColorScheme(
        primary = Color(0xFF2463EB),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDCE6FF),
        onPrimaryContainer = Color(0xFF001A4D),
        secondary = Color(0xFF535E78),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD7E2FF),
        onSecondaryContainer = Color(0xFF101B32),
        tertiary = Color(0xFF3E6378),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFC2E8FF),
        onTertiaryContainer = Color(0xFF001E2C),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFF8F9FC),
        onBackground = Color(0xFF191C22),
        surface = Color(0xFFF8F9FC),
        onSurface = Color(0xFF191C22),
        surfaceVariant = Color(0xFFE1E4EE),
        onSurfaceVariant = Color(0xFF444752),
        outline = Color(0xFF747782),
        outlineVariant = Color(0xFFC4C6D2),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF2F4F9),
        surfaceContainer = Color(0xFFECEEF5),
        surfaceContainerHigh = Color(0xFFE6E9F1),
        surfaceContainerHighest = Color(0xFFE0E3EC),
    )

private val DarkFallbackColors =
    darkColorScheme(
        primary = Color(0xFFADC6FF),
        onPrimary = Color(0xFF002D6F),
        primaryContainer = Color(0xFF0B44A3),
        onPrimaryContainer = Color(0xFFDCE6FF),
        secondary = Color(0xFFBBC6E4),
        onSecondary = Color(0xFF253048),
        secondaryContainer = Color(0xFF3B4760),
        onSecondaryContainer = Color(0xFFD7E2FF),
        tertiary = Color(0xFFA6CCE3),
        onTertiary = Color(0xFF093448),
        tertiaryContainer = Color(0xFF254B60),
        onTertiaryContainer = Color(0xFFC2E8FF),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF111318),
        onBackground = Color(0xFFE2E2E9),
        surface = Color(0xFF111318),
        onSurface = Color(0xFFE2E2E9),
        surfaceVariant = Color(0xFF444752),
        onSurfaceVariant = Color(0xFFC4C6D2),
        outline = Color(0xFF8E909C),
        outlineVariant = Color(0xFF444752),
        surfaceContainerLowest = Color(0xFF0C0E13),
        surfaceContainerLow = Color(0xFF191C22),
        surfaceContainer = Color(0xFF1D2026),
        surfaceContainerHigh = Color(0xFF282A31),
        surfaceContainerHighest = Color(0xFF33353D),
    )

@Composable
private fun MainActivity.SimPilotTheme(
    dynamicColor: Boolean = isMaterialYouEnabled(this),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val colors =
        when {
            dynamicColor && isMaterialYouSupported() && dark -> dynamicDarkColorScheme(context)
            dynamicColor && isMaterialYouSupported() -> dynamicLightColorScheme(context)
            dark -> DarkFallbackColors
            else -> LightFallbackColors
        }
    val view = LocalView.current
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            val light = colors.surface.luminance() > 0.5f
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimPilotApp(
    repository: SimRepository,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val preferences = remember(context) { AppPreferences(context) }
    val snapshot by AppState.snapshot.collectAsStateWithLifecycle()
    val config by preferences.config.collectAsStateWithLifecycle()
    var plans by remember { mutableStateOf(preferences.loadPlans()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var locationGranted by remember { mutableStateOf(repository.hasLocationPermission()) }
    var phoneGranted by remember { mutableStateOf(repository.hasPhonePermission()) }
    fun refreshPermissions() {
        locationGranted = repository.hasLocationPermission()
        phoneGranted = repository.hasPhonePermission()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshPermissions() }
    var appPage by rememberSaveable { mutableStateOf(AppPage.HOME) }
    var initialSettingsPage by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
    var appBackProgress by remember { mutableStateOf(0f) }
    var appBackDirection by remember { mutableStateOf(1f) }
    var radioRefreshing by remember { mutableStateOf(false) }
    var radioRefreshToken by remember { mutableStateOf(0) }
    var busyRole by remember { mutableStateOf<SimRole?>(null) }
    val switchAudit = remember { SwitchAudit(context) }
    val scope = rememberCoroutineScope()

    var initialPermissionsRequested by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            refreshPermissions()
            repository.refresh()
        }

    LaunchedEffect(phoneGranted, snapshot.shizukuGranted) {
        val current = preferences.load()
        if (current.needsService()) MonitorService.start(context, reason = "ui_opened")
        else if (preferences.hasPowerSavingSavedMasks())
            MonitorService.restorePowerSavingAndStop(context)
    }

    LaunchedEffect(Unit) {
        val missing = buildList {
            if (
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.READ_PHONE_STATE)
            }
            if (!repository.hasLocationPermission()) {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            // 通知の許可は監視の開始条件に含めない。
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (!initialPermissionsRequested && missing.isNotEmpty()) {
            initialPermissionsRequested = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(snapshot.shizukuReady, snapshot.shizukuGranted) {
        if (!snapshot.shizukuReady || !snapshot.shizukuGranted) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { ShizukuBridge.backendInfo() }
        result
            .onSuccess { info ->
                AppState.update {
                    it.copy(
                        switchBackend = info.formatLabel(context),
                        backendChecked = true,
                        supportedRoles = info.supportedRoles,
                    )
                }
                DiagnosticLog.info(
                    context,
                    "switch_backend_detected",
                    resources.getString(R.string.log_ui_backend),
                    mapOf(
                        "backend" to info.id,
                        "roles" to info.supportedRoles.joinToString(",") { it.name.lowercase() },
                        "descriptor" to info.raw,
                    ),
                )
            }
            .onFailure {
                AppState.update {
                    it.copy(
                        switchBackend = resources.getString(R.string.backend_unknown),
                        backendChecked = true,
                        supportedRoles = emptySet(),
                    )
                }
                DiagnosticLog.warn(
                    context,
                    "switch_backend_failed",
                    resources.getString(R.string.log_ui_backend_failed),
                    error = it,
                )
            }
    }

    LaunchedEffect(
        lifecycle,
        appPage,
        radioRefreshToken,
        locationGranted,
        phoneGranted,
        snapshot.lines.map { it.subId },
    ) {
        if (appPage != AppPage.RADIO || !locationGranted || !phoneGranted) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (true) {
                    val activeSubIds = AppState.current().lines.mapTo(linkedSetOf()) { it.subId }
                    if (activeSubIds.isNotEmpty() && repository.canReadRadioDetails()) {
                        radioRefreshing = true
                        val result =
                            withContext(Dispatchers.IO) {
                                repository.refreshRadioDetails(activeSubIds)
                            }
                        result.onSuccess { refresh ->
                            val linesBySubId = AppState.current().lines.associateBy { it.subId }
                            refresh.metrics.forEach { (subId, radio) ->
                                DiagnosticLog.info(
                                    context,
                                    "radio_page_snapshot",
                                    resources.getString(R.string.log_radio_page),
                                    mapOf(
                                        "source" to "radio_page_5s",
                                        "subId" to subId,
                                        "name" to linesBySubId[subId]?.title,
                                        "radioDetails" to radio.logValue(),
                                    ),
                                )
                            }
                        }
                        repository.refresh()
                        radioRefreshing = false
                    }
                    delay(5_000)
                }
            } finally {
                radioRefreshing = false
            }
        }
    }

    fun persist(change: MonitorConfig.() -> MonitorConfig) {
        val wasSaving = preferences.load().powerSavingEnabled
        val next = preferences.updateConfig(change)
        val disabledSaving = wasSaving && !next.powerSavingEnabled
        DiagnosticLog.info(
            context,
            "config_changed",
            resources.getString(R.string.log_config_changed),
            mapOf(
                "monitorEnabled" to next.enabled,
                "powerSavingEnabled" to next.powerSavingEnabled,
                "powerSavingTarget" to next.powerSavingTarget.name,
                "powerSavingReduceProbes" to next.powerSavingReduceProbes,
                "powerSavingMobilityThreshold" to next.powerSavingMobilityThreshold,
                "wifiRestoreEnabled" to next.wifiRestoreEnabled,
                "wifiDataEnabled" to next.wifiDataEnabled,
                "wifiDataSubId" to next.wifiDataSubId,
                "wifiVoiceEnabled" to next.wifiVoiceEnabled,
                "wifiVoiceSubId" to next.wifiVoiceSubId,
                "wifiSmsEnabled" to next.wifiSmsEnabled,
                "wifiSmsSubId" to next.wifiSmsSubId,
                "followVoice" to next.followVoice,
                "followSms" to next.followSms,
                "intervalSeconds" to next.intervalSeconds,
                "latencyThresholdMs" to next.latencyThresholdMs,
                "speedThresholdKbps" to next.speedThresholdKbps,
                "weakSignalDbm" to next.weakSignalDbm,
                "consecutiveFailures" to next.consecutiveFailures,
                "cooldownMinutes" to next.cooldownMinutes,
            ),
        )
        when {
            next.needsService() ->
                MonitorService.start(
                    context,
                    reason = if (disabledSaving) "power_saving_disabled" else "config_changed",
                )
            preferences.hasPowerSavingSavedMasks() || disabledSaving ->
                MonitorService.restorePowerSavingAndStop(context)
            else -> MonitorService.stop(context)
        }
    }

    fun persistPlans(next: List<SimPlanConfig>) {
        plans = next
        preferences.savePlans(next)
        DiagnosticLog.info(
            context,
            "data_plans_changed",
            resources.getString(R.string.log_plans_changed),
            mapOf(
                "configuredSubIds" to
                    next.filter { it.enabled }.joinToString(",") { it.subId.toString() },
            ),
        )
        if (preferences.load().needsService())
            MonitorService.start(context, reason = "data_plans_changed")
    }

    fun requestShizukuPermission() {
        ShizukuBridge.requestPermission(REQUEST_SHIZUKU).onFailure { error ->
            val ready = ShizukuBridge.isReady()
            AppState.update {
                it.copy(
                    shizukuReady = ready,
                    shizukuGranted = false,
                    backendChecked = false,
                    supportedRoles = emptySet(),
                    status =
                        error.formatMessage(context)
                            ?: resources.getString(R.string.error_permission_request),
                )
            }
            DiagnosticLog.warn(
                context,
                "permission_request_failed",
                resources.getString(R.string.log_permission_failed),
                error = error,
            )
        }
    }

    fun switch(role: SimRole, subId: Int) {
        if (snapshot.backendChecked && role !in snapshot.supportedRoles) {
            AppState.update {
                it.copy(
                    status =
                        resources.getString(
                            R.string.error_switch_unsupported,
                            resources.getString(role.labelRes),
                        ),
                )
            }
            return
        }
        if (!snapshot.shizukuGranted) {
            if (snapshot.shizukuReady) requestShizukuPermission()
            return
        }
        scope.launch {
            busyRole = role
            val lines = snapshot.lines
            val result =
                withContext(Dispatchers.IO) {
                    synchronized(SwitchAudit.commandLock) {
                        switchAudit.begin(role, subId, "ui_manual", lines)
                        ShizukuBridge.setDefault(role, subId).also {
                            switchAudit.result(role, subId, "ui_manual", it)
                        }
                    }
                }
            if (result.isSuccess) {
                val switchedAt = preferences.lastSwitchAt
                AppState.update {
                    it.copy(
                        status =
                            resources.getString(
                                R.string.switch_success,
                                resources.getString(role.labelRes),
                            ),
                        lastSwitchAt = if (role == SimRole.DATA) switchedAt else it.lastSwitchAt,
                    )
                }
                delay(700)
                val refreshed = repository.refresh()
                switchAudit.observe("ui_manual_result", refreshed)
            } else {
                AppState.update {
                    it.copy(
                        status =
                            result.exceptionOrNull()?.formatMessage(context)
                                ?: resources.getString(R.string.error_switch),
                    )
                }
            }
            busyRole = null
        }
    }

    PredictiveBackHandler(enabled = appPage != AppPage.HOME) { events ->
        try {
            events.collect { event ->
                appBackProgress = event.progress
                appBackDirection = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            }
            appPage = AppPage.HOME
        } finally {
            appBackProgress = 0f
            appBackDirection = 1f
        }
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.surfaceContainerLowest,
                            MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    ),
                ),
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = size.width * 0.12f * appBackProgress * appBackDirection
                    scaleX = 1f - 0.03f * appBackProgress
                    scaleY = 1f - 0.03f * appBackProgress
                    alpha = 1f - 0.12f * appBackProgress
                },
            ) {
                when (appPage) {
                    AppPage.HOME ->
                        LazyColumn(
                            modifier =
                                Modifier.fillMaxSize()
                                    .wrapContentWidth(Alignment.CenterHorizontally)
                                    .widthIn(max = 640.dp)
                                    .fillMaxWidth(),
                            contentPadding =
                                PaddingValues(
                                    start = 18.dp,
                                    end = 18.dp,
                                    top =
                                        WindowInsets.safeDrawing
                                            .asPaddingValues()
                                            .calculateTopPadding() + 10.dp,
                                    bottom =
                                        WindowInsets.safeDrawing
                                            .asPaddingValues()
                                            .calculateBottomPadding() + 112.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            item {
                                Hero(
                                    snapshot,
                                    config,
                                    hasPhonePermission = phoneGranted,
                                    onOpenPermissions = {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null),
                                            ),
                                        )
                                    },
                                )
                            }
                            if (!snapshot.shizukuGranted) {
                                item {
                                    ShizukuCard(
                                        ready = snapshot.shizukuReady,
                                        onRequest = {
                                            if (snapshot.shizukuReady) requestShizukuPermission()
                                            else
                                                runCatching {
                                                    val launch =
                                                        context.packageManager
                                                            .getLaunchIntentForPackage(
                                                                "af.shizuku.plus.api",
                                                            )
                                                            ?: context.packageManager
                                                                .getLaunchIntentForPackage(
                                                                    "moe.shizuku.privileged.api",
                                                                )
                                                    if (launch != null)
                                                        context.startActivity(launch)
                                                }
                                        },
                                    )
                                }
                            }
                            item {
                                AutoCard(
                                    config = config,
                                    running = snapshot.monitorRunning,
                                    backend =
                                        snapshot.switchBackend.ifBlank {
                                            stringResource(R.string.switch_backend_checking)
                                        },
                                    onChange = ::persist,
                                    onTest = {
                                        MonitorService.start(
                                            context,
                                            testNow = true,
                                            reason = "ui_quality_test",
                                        )
                                    },
                                )
                            }
                            item {
                                PowerSavingCard(config, snapshot, ::persist) {
                                    initialSettingsPage = SettingsPage.POWER_SAVING
                                    appPage = AppPage.SETTINGS
                                }
                            }
                            item {
                                Text(
                                    stringResource(R.string.default_sim),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    stringResource(R.string.default_sim_detail),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            item {
                                BoxWithConstraints {
                                    val wide = maxWidth >= 720.dp
                                    if (wide) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            RoleCard(
                                                SimRole.DATA,
                                                snapshot.dataSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.DATA in snapshot.supportedRoles,
                                                Modifier.weight(1f),
                                                ::switch,
                                            )
                                            RoleCard(
                                                SimRole.VOICE,
                                                snapshot.voiceSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.VOICE in snapshot.supportedRoles,
                                                Modifier.weight(1f),
                                                ::switch,
                                            )
                                            RoleCard(
                                                SimRole.SMS,
                                                snapshot.smsSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.SMS in snapshot.supportedRoles,
                                                Modifier.weight(1f),
                                                ::switch,
                                            )
                                        }
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            RoleCard(
                                                SimRole.DATA,
                                                snapshot.dataSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.DATA in snapshot.supportedRoles,
                                                Modifier.fillMaxWidth(),
                                                ::switch,
                                            )
                                            RoleCard(
                                                SimRole.VOICE,
                                                snapshot.voiceSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.VOICE in snapshot.supportedRoles,
                                                Modifier.fillMaxWidth(),
                                                ::switch,
                                            )
                                            RoleCard(
                                                SimRole.SMS,
                                                snapshot.smsSubId,
                                                snapshot.lines,
                                                busyRole,
                                                !snapshot.backendChecked ||
                                                    SimRole.SMS in snapshot.supportedRoles,
                                                Modifier.fillMaxWidth(),
                                                ::switch,
                                            )
                                        }
                                    }
                                }
                            }
                            item { QualityCard(snapshot) }
                            item {
                                SimDetails(snapshot.lines, snapshot.dataSubId, snapshot.dataUsage)
                            }
                        }
                    AppPage.RADIO ->
                        RadioDetailsPage(
                            lines = snapshot.lines,
                            refreshing = radioRefreshing,
                            locationGranted = locationGranted,
                            onLocationPermission = {
                                if (initialPermissionsRequested) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null),
                                        ),
                                    )
                                } else {
                                    permissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                        ),
                                    )
                                }
                            },
                            onRefresh = { radioRefreshToken++ },
                        )
                    AppPage.SETTINGS ->
                        SettingsPageScreen(
                            initialPage = initialSettingsPage,
                            snapshot = snapshot,
                            dynamicColor = dynamicColor,
                            onDynamicColorChange = onDynamicColorChange,
                            config = config,
                            lines = snapshot.lines,
                            dataSubId = snapshot.dataSubId,
                            voiceSubId = snapshot.voiceSubId,
                            smsSubId = snapshot.smsSubId,
                            plans = plans,
                            onChange = ::persist,
                            onPlansChange = ::persistPlans,
                        )
                }
            }
            AppNavigationBar(
                selected = appPage,
                onSelected = {
                    initialSettingsPage = SettingsPage.HOME
                    appPage = it
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

private enum class AppPage {
    HOME,
    RADIO,
    SETTINGS,
}

@Composable
private fun AppNavigationBar(
    selected: AppPage,
    onSelected: (AppPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationBar(modifier = modifier.fillMaxWidth(), tonalElevation = 6.dp) {
        NavigationBarItem(
            selected = selected == AppPage.HOME,
            onClick = { onSelected(AppPage.HOME) },
            icon = { Icon(Icons.Rounded.Home, null) },
            label = { Text(stringResource(R.string.tab_home)) },
        )
        NavigationBarItem(
            selected = selected == AppPage.RADIO,
            onClick = { onSelected(AppPage.RADIO) },
            icon = { Icon(painterResource(R.drawable.ic_cell_tower), null) },
            label = { Text(stringResource(R.string.tab_radio)) },
        )
        NavigationBarItem(
            selected = selected == AppPage.SETTINGS,
            onClick = { onSelected(AppPage.SETTINGS) },
            icon = { Icon(Icons.Rounded.Settings, null) },
            label = { Text(stringResource(R.string.tab_settings)) },
        )
    }
}

@Composable
private fun Hero(
    snapshot: AppSnapshot,
    config: MonitorConfig,
    hasPhonePermission: Boolean,
    onOpenPermissions: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary)))
                .padding(22.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = colors.onPrimary.copy(alpha = 0.17f), shape = CircleShape) {
                        Icon(
                            painterResource(R.drawable.ic_swap_horiz),
                            null,
                            tint = colors.onPrimary,
                            modifier = Modifier.padding(10.dp).size(26.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.app_name),
                            color = colors.onPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                        )
                        Text(
                            stringResource(R.string.app_tagline),
                            color = colors.onPrimary.copy(alpha = .76f),
                            fontSize = 11.sp,
                            letterSpacing = 1.7.sp,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (config.needsService() && snapshot.monitorRunning)
                                    Color(0xFF80FFDA)
                                else colors.onPrimary.copy(.5f),
                            ),
                    )
                    Spacer(Modifier.width(9.dp))
                    AnimatedContent(
                        snapshot.status.ifBlank { stringResource(R.string.status_initializing) },
                        label = "status",
                    ) { status ->
                        Text(
                            status,
                            color = colors.onPrimary,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
                if (!hasPhonePermission) {
                    TextButton(onClick = onOpenPermissions) {
                        Text(
                            stringResource(R.string.open_phone_permissions),
                            color = colors.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShizukuCard(ready: Boolean, onRequest: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        shape = RoundedCornerShape(22.dp),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_shield),
                null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (ready) stringResource(R.string.shizuku_permission_required)
                    else stringResource(R.string.shizuku_start),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (ready) stringResource(R.string.shizuku_permission_detail)
                    else stringResource(R.string.shizuku_start_detail),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onRequest) {
                Text(
                    if (ready) stringResource(R.string.action_allow)
                    else stringResource(R.string.action_open),
                )
            }
        }
    }
}

@Composable
private fun AutoCard(
    config: MonitorConfig,
    running: Boolean,
    backend: String,
    onChange: (MonitorConfig.() -> MonitorConfig) -> Unit,
    onTest: () -> Unit,
) {
    val container by
        animateColorAsState(
            if (config.enabled) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
            label = "autoColor",
        )
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bolt), null)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.auto_switch),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (config.enabled && running) stringResource(R.string.monitor_background)
                        else stringResource(R.string.auto_switch_detail),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { onChange { copy(enabled = it) } },
                )
            }
            AnimatedVisibility(config.enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f),
                    )
                    FollowSwitch(stringResource(R.string.follow_voice), config.followVoice) {
                        onChange { copy(followVoice = it) }
                    }
                    FollowSwitch(stringResource(R.string.follow_sms), config.followSms) {
                        onChange { copy(followSms = it) }
                    }
                    Text(
                        stringResource(R.string.follow_detail),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalButton(
                onClick = onTest,
                enabled = config.enabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.test_now))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_shield),
                    null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    stringResource(R.string.switch_method, backend),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PowerSavingCard(
    config: MonitorConfig,
    snapshot: AppSnapshot,
    onChange: (MonitorConfig.() -> MonitorConfig) -> Unit,
    onDetails: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val container by
        animateColorAsState(
            if (config.powerSavingEnabled) colors.tertiaryContainer
            else colors.surfaceContainerHigh,
            label = "powerSavingColor",
        )
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bolt), null)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        stringResource(R.string.power_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        snapshot.powerSavingStatus.ifBlank {
                            stringResource(
                                if (config.powerSavingEnabled) R.string.monitor_preparing
                                else R.string.power_off,
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(config.powerSavingEnabled, { onChange { copy(powerSavingEnabled = it) } })
            }
            if (onDetails != null) {
                FilledTonalButton(onClick = onDetails, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.power_details))
                    Spacer(Modifier.width(8.dp))
                    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun PowerSavingSettings(
    config: MonitorConfig,
    onChange: (MonitorConfig.() -> MonitorConfig) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FollowSwitch(stringResource(R.string.power_wifi), config.powerSavingOnWifi) {
                onChange { copy(powerSavingOnWifi = it) }
            }
            FollowSwitch(stringResource(R.string.power_screen), config.powerSavingOnScreenOff) {
                onChange { copy(powerSavingOnScreenOff = it) }
            }
            FollowSwitch(
                stringResource(R.string.power_mobility),
                config.powerSavingOnHighMobility,
            ) {
                onChange { copy(powerSavingOnHighMobility = it) }
            }
            FollowSwitch(
                stringResource(R.string.power_battery, 20),
                config.powerSavingOnLowBattery,
            ) {
                onChange { copy(powerSavingOnLowBattery = it) }
            }
            HorizontalDivider()
            FollowSwitch(stringResource(R.string.power_reduce), config.powerSavingReduceProbes) {
                onChange { copy(powerSavingReduceProbes = it) }
            }
            Text(
                stringResource(R.string.power_reduce_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingSlider(
                stringResource(R.string.power_threshold),
                { stringResource(R.string.unit_count, it) },
                config.powerSavingMobilityThreshold.toFloat(),
                2f..6f,
                3,
            ) {
                onChange { copy(powerSavingMobilityThreshold = it) }
            }
            HorizontalDivider()
            Text(
                stringResource(R.string.power_target),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PowerSavingTarget.entries.forEach { target ->
                    FilterChip(
                        selected = config.powerSavingTarget == target,
                        onClick = { onChange { copy(powerSavingTarget = target) } },
                        label = { Text(stringResource(target.labelRes)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FollowSwitch(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onChecked)
    }
}

@Composable
private fun RoleCard(
    role: SimRole,
    selectedSubId: Int,
    lines: List<SimLine>,
    busyRole: SimRole?,
    roleSupported: Boolean,
    modifier: Modifier,
    onSelect: (SimRole, Int) -> Unit,
) {
    val icon =
        when (role) {
            SimRole.DATA -> painterResource(R.drawable.ic_data_usage)
            SimRole.VOICE -> rememberVectorPainter(Icons.Rounded.Phone)
            SimRole.SMS -> painterResource(R.drawable.ic_message)
        }
    Card(
        modifier,
        shape = RoundedCornerShape(22.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Icon(icon, null, modifier = Modifier.padding(9.dp).size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(role.labelRes),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (busyRole == role) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        stringResource(R.string.switch_in_progress),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lines.forEach { line ->
                    FilterChip(
                        selected = selectedSubId == line.subId,
                        onClick = { onSelect(role, line.subId) },
                        enabled = busyRole == null && roleSupported,
                        label = {
                            Text(line.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                    )
                }
            }
            if (lines.isEmpty()) {
                Text(
                    stringResource(R.string.no_active_sim),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!roleSupported) {
                Text(
                    stringResource(
                        R.string.switch_method_unavailable,
                        stringResource(role.labelRes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun QualityCard(snapshot: AppSnapshot) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_cell_tower), null)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.latest_quality),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(
                    stringResource(R.string.metric_latency),
                    snapshot.lastLatencyMs?.let { stringResource(R.string.unit_ms, it) }
                        ?: stringResource(R.string.value_unavailable),
                    Modifier.weight(1f),
                )
                Metric(
                    stringResource(R.string.metric_speed),
                    snapshot.lastSpeedKbps?.let {
                        if (it >= 1000) stringResource(R.string.unit_mbps, it / 1000.0)
                        else stringResource(R.string.unit_kbps, it)
                    } ?: stringResource(R.string.value_unavailable),
                    Modifier.weight(1f),
                )
                Metric(
                    stringResource(R.string.metric_poor),
                    stringResource(R.string.unit_count, snapshot.badSamples),
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier) {
    Surface(
        modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SimDetails(lines: List<SimLine>, dataSubId: Int, dataUsage: Map<Int, DataUsageState>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.line_status),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        if (lines.isEmpty()) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    ),
            ) {
                Text(
                    stringResource(R.string.no_sim_detected),
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        lines.forEach { line ->
            Card(
                shape = RoundedCornerShape(18.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    ),
            ) {
                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color =
                            if (line.subId == dataSubId) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            stringResource(R.string.sim_slot, line.slotIndex + 1),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            color =
                                if (line.subId == dataSubId) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(line.title, fontWeight = FontWeight.Bold)
                        val usage = dataUsage[line.subId]
                        Text(
                            listOfNotNull(
                                    stringResource(
                                        R.string.sim_line,
                                        line.slotIndex + 1,
                                        line.carrierName.ifBlank {
                                            stringResource(R.string.sim_line_fallback)
                                        },
                                    ),
                                    usage?.let {
                                        if (it.available)
                                            stringResource(
                                                R.string.data_remaining,
                                                it.remainingBytes.toDouble() / GB,
                                                it.capacityBytes.toDouble() / GB,
                                            )
                                        else stringResource(R.string.usage_pending)
                                    },
                                )
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(line.networkType, fontWeight = FontWeight.Bold)
                        Text(
                            line.dbm?.let { stringResource(R.string.unit_dbm, it) }
                                ?: signalText(line.signalLevel),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun signalText(level: Int) =
    if (level < 0) stringResource(R.string.signal_loading)
    else stringResource(R.string.signal_level, level)

@Composable
private fun RadioDetailsPage(
    lines: List<SimLine>,
    refreshing: Boolean,
    locationGranted: Boolean,
    onLocationPermission: () -> Unit,
    onRefresh: () -> Unit,
) {
    var selectedSubId by remember { mutableStateOf(lines.firstOrNull()?.subId ?: -1) }
    LaunchedEffect(lines.map { it.subId }) {
        if (selectedSubId !in lines.map { it.subId })
            selectedSubId = lines.firstOrNull()?.subId ?: -1
    }
    val selectedLine = lines.firstOrNull { it.subId == selectedSubId } ?: lines.firstOrNull()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        LazyColumn(
            contentPadding =
                PaddingValues(
                    start = 18.dp,
                    end = 18.dp,
                    top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 8.dp,
                    bottom =
                        WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() +
                            112.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.radio_status),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            stringResource(R.string.radio_interval),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onRefresh, enabled = !refreshing && locationGranted) {
                        Icon(
                            Icons.Rounded.Refresh,
                            if (refreshing) stringResource(R.string.radio_refreshing)
                            else stringResource(R.string.radio_refresh),
                        )
                    }
                }
            }
            if (!locationGranted) {
                item {
                    FilledTonalButton(onClick = onLocationPermission) {
                        Text(stringResource(R.string.radio_location_permission))
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        stringResource(R.string.radio_explanation),
                        Modifier.padding(15.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            if (lines.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.no_active_sim),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (lines.isNotEmpty()) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        lines.forEach { line ->
                            FilterChip(
                                selected = line.subId == selectedSubId,
                                onClick = { selectedSubId = line.subId },
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.sim_line,
                                            line.slotIndex + 1,
                                            line.title,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }
            selectedLine?.let { line ->
                item(key = line.subId) { RadioLineDetails(line) }
            }
        }
    }
}

@Composable
private fun radioDecimal(value: Double?): String =
    value?.let { stringResource(R.string.radio_decimal, it) }
        ?: stringResource(R.string.value_unavailable)

@Composable
private fun RadioLineDetails(line: SimLine) {
    val context = LocalContext.current
    val radio = line.radio
    Card(
        shape = RoundedCornerShape(24.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        stringResource(R.string.sim_slot, line.slotIndex + 1),
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        line.title,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        stringResource(
                            R.string.radio_subscription,
                            line.subId,
                            radio?.technology ?: line.networkType,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    radio?.referenceDbm?.let { stringResource(R.string.unit_dbm, it) }
                        ?: stringResource(R.string.radio_pending),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (radio == null) {
                Text(
                    stringResource(R.string.radio_check_permissions),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .10f))
            RadioDetailRow(
                stringResource(R.string.radio_cell_layout),
                stringResource(
                    R.string.radio_cell_counts,
                    if (radio.primaryConnected) 1 else 0,
                    radio.secondaryCellCount,
                    radio.neighboringCellCount,
                ),
            )
            RadioDetailRow(
                stringResource(R.string.radio_main_band),
                listOfNotNull(
                        radio.bandLabel,
                        radio.channelNumber?.let {
                            stringResource(R.string.radio_channel_value, it)
                        },
                    )
                    .joinToString(" · ")
                    .ifBlank { stringResource(R.string.value_unavailable) },
            )
            RadioDetailRow(
                stringResource(R.string.radio_quality),
                stringResource(
                    R.string.radio_quality_values,
                    radioDecimal(radio.rsrpDbm),
                    radioDecimal(radio.rsrqDb),
                    radioDecimal(radio.sinrDb),
                ),
            )
            val intelligence = RadioIntelligence.assess(radio)
            RadioDetailRow(
                stringResource(R.string.radio_assessment),
                stringResource(
                    R.string.radio_scores,
                    intelligence.penalty,
                    intelligence.capacityScore,
                    intelligence.confidence,
                ),
            )
            if (intelligence.reasons.isNotEmpty()) {
                RadioDetailRow(
                    stringResource(R.string.radio_reasons),
                    intelligence.reasons.joinToString(" · ") { it.format(context) },
                )
            }
            if (radio.aggregatedBands.isNotEmpty()) {
                RadioDetailRow(
                    stringResource(R.string.radio_ca),
                    radio.aggregatedBands.joinToString(" + "),
                )
            }
            Text(
                stringResource(R.string.radio_observed_cells, radio.cells.size),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
            radio.cells.forEachIndexed { index, cell ->
                RadioCellCard(index + 1, cell)
            }
        }
    }
}

@Composable
private fun RadioCellCard(index: Int, cell: RadioCellObservation) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.radio_cell_title, index, cell.title),
                        fontWeight = FontWeight.Bold,
                    )
                    val connection =
                        when (cell.connection) {
                            "Primary" -> stringResource(R.string.radio_primary)
                            "Secondary" -> stringResource(R.string.radio_secondary)
                            "Neighbor" -> stringResource(R.string.radio_neighbor)
                            else -> cell.connection
                        }
                    Text(
                        if (cell.connectionInferred)
                            stringResource(R.string.radio_connection_inferred, connection)
                        else connection,
                        style = MaterialTheme.typography.labelMedium,
                        color =
                            when (cell.connection) {
                                "Primary" -> MaterialTheme.colorScheme.primary
                                "Secondary" -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
                cell.sourceTimestamp?.let {
                    Text(
                        stringResource(R.string.radio_timestamp, it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            RadioFieldGroup(stringResource(R.string.radio_network), cell.network)
            RadioFieldGroup(stringResource(R.string.radio_frequency), cell.band)
            RadioFieldGroup(stringResource(R.string.radio_identity), cell.identity)
            RadioFieldGroup(stringResource(R.string.radio_signal), cell.signal)
        }
    }
}

@Composable
private fun RadioFieldGroup(title: String, fields: List<RadioField>) {
    if (fields.isEmpty()) return
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    fields.forEach { field ->
        RadioDetailRow(field.labelRes?.let { stringResource(it) } ?: field.label, field.value)
    }
}

@Composable
private fun RadioDetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            Modifier.weight(.42f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            Modifier.weight(.58f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScreen(
    initialPage: SettingsPage,
    snapshot: AppSnapshot,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    config: MonitorConfig,
    lines: List<SimLine>,
    dataSubId: Int,
    voiceSubId: Int,
    smsSubId: Int,
    plans: List<SimPlanConfig>,
    onChange: (MonitorConfig.() -> MonitorConfig) -> Unit,
    onPlansChange: (List<SimPlanConfig>) -> Unit,
) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(initialPage) }
    var selectedLicense by rememberSaveable { mutableStateOf<String?>(null) }
    fun back() {
        if (page == SettingsPage.LICENSES && selectedLicense != null) {
            selectedLicense = null
        } else {
            page = SettingsPage.HOME
        }
    }
    var startOnBoot by remember { mutableStateOf(AppPreferences(context).startOnBoot) }
    var backProgress by remember { mutableStateOf(0f) }
    var backDirection by remember { mutableStateOf(1f) }
    PredictiveBackHandler(enabled = page != SettingsPage.HOME) { events ->
        try {
            events.collect { event ->
                backProgress = event.progress
                backDirection = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            }
            back()
        } finally {
            backProgress = 0f
            backDirection = 1f
        }
    }
    val pageTransitionModifier = Modifier.graphicsLayer {
        translationX = size.width * 0.16f * backProgress * backDirection
        scaleX = 1f - 0.025f * backProgress
        scaleY = 1f - 0.025f * backProgress
        alpha = 1f - 0.14f * backProgress
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        if (page == SettingsPage.LICENSES) {
            LicenseScreen(
                modifier = pageTransitionModifier,
                selectedId = selectedLicense,
                onSelect = { selectedLicense = it },
                onBack = ::back,
            )
        } else if (page == SettingsPage.LOGS) {
            DiagnosticLogsScreen(
                onBack = { page = SettingsPage.HOME },
                modifier = pageTransitionModifier,
            )
        } else
            LazyColumn(
                modifier = pageTransitionModifier,
                contentPadding =
                    PaddingValues(
                        start = 18.dp,
                        end = 18.dp,
                        top =
                            WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() +
                                12.dp,
                        bottom =
                            WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() +
                                112.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (page) {
                    SettingsPage.HOME -> {
                        item {
                            Text(
                                stringResource(R.string.tab_settings),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Column(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    FollowSwitch(
                                        stringResource(R.string.start_on_boot),
                                        startOnBoot,
                                    ) {
                                        startOnBoot = it
                                        AppPreferences(context).startOnBoot = it
                                    }
                                    Text(
                                        stringResource(R.string.start_on_boot_detail),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_cell_tower,
                                stringResource(R.string.settings_quality),
                                stringResource(R.string.settings_quality_summary),
                            ) {
                                page = SettingsPage.QUALITY
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_bolt,
                                stringResource(R.string.power_saving),
                                stringResource(R.string.power_summary),
                            ) {
                                page = SettingsPage.POWER_SAVING
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_wifi,
                                stringResource(R.string.settings_wifi),
                                stringResource(R.string.settings_wifi_summary),
                            ) {
                                page = SettingsPage.WIFI
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_data_usage,
                                stringResource(R.string.settings_plans),
                                stringResource(R.string.settings_plans_summary),
                            ) {
                                page = SettingsPage.DATA_PLANS
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_data_usage,
                                stringResource(R.string.settings_logs),
                                stringResource(R.string.settings_logs_summary),
                            ) {
                                page = SettingsPage.LOGS
                            }
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_bolt,
                                stringResource(R.string.settings_battery),
                                stringResource(R.string.settings_battery_summary),
                            ) {
                                context.startActivity(
                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                )
                            }
                        }
                        item {
                            MaterialYouSetting(dynamicColor, onDynamicColorChange)
                        }
                        item {
                            SettingsCategory(
                                R.drawable.ic_shield,
                                stringResource(R.string.catalog_title),
                                stringResource(R.string.catalog_summary, licenseEntries.size),
                            ) {
                                page = SettingsPage.LICENSES
                            }
                        }
                    }
                    SettingsPage.POWER_SAVING -> {
                        item {
                            SettingsPageHeader(stringResource(R.string.power_saving)) {
                                page = SettingsPage.HOME
                            }
                        }
                        item { PowerSavingCard(config, snapshot, onChange) }
                        item { PowerSavingSettings(config, onChange) }
                        item {
                            Card(shape = RoundedCornerShape(22.dp)) {
                                Text(
                                    stringResource(R.string.power_explanation),
                                    Modifier.padding(18.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    SettingsPage.WIFI -> {
                        item {
                            SettingsPageHeader(stringResource(R.string.settings_wifi)) {
                                page = SettingsPage.HOME
                            }
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Column(
                                    Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(painterResource(R.drawable.ic_wifi), null)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                stringResource(R.string.wifi_restore),
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                stringResource(R.string.wifi_pause_detail),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        Switch(
                                            config.wifiRestoreEnabled,
                                            { onChange { copy(wifiRestoreEnabled = it) } },
                                        )
                                    }
                                    AnimatedVisibility(config.wifiRestoreEnabled) {
                                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                            FilledTonalButton(
                                                onClick = {
                                                    onChange {
                                                        copy(
                                                            wifiDataSubId = dataSubId,
                                                            wifiVoiceSubId = voiceSubId,
                                                            wifiSmsSubId = smsSubId,
                                                        )
                                                    }
                                                },
                                                enabled = lines.isNotEmpty(),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(stringResource(R.string.wifi_use_current))
                                            }
                                            WifiRoleSetting(
                                                SimRole.DATA,
                                                config.wifiDataEnabled,
                                                config.wifiDataSubId,
                                                lines,
                                                { onChange { copy(wifiDataEnabled = it) } },
                                                { onChange { copy(wifiDataSubId = it) } },
                                            )
                                            WifiRoleSetting(
                                                SimRole.VOICE,
                                                config.wifiVoiceEnabled,
                                                config.wifiVoiceSubId,
                                                lines,
                                                { onChange { copy(wifiVoiceEnabled = it) } },
                                                { onChange { copy(wifiVoiceSubId = it) } },
                                            )
                                            WifiRoleSetting(
                                                SimRole.SMS,
                                                config.wifiSmsEnabled,
                                                config.wifiSmsSubId,
                                                lines,
                                                { onChange { copy(wifiSmsEnabled = it) } },
                                                { onChange { copy(wifiSmsSubId = it) } },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    SettingsPage.QUALITY -> {
                        item {
                            SettingsPageHeader(stringResource(R.string.settings_quality)) {
                                page = SettingsPage.HOME
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.monitor_interval),
                                { stringResource(R.string.unit_seconds, it) },
                                config.intervalSeconds.toFloat(),
                                15f..120f,
                                7,
                            ) {
                                onChange { copy(intervalSeconds = it) }
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.latency_threshold),
                                { stringResource(R.string.unit_ms, it) },
                                config.latencyThresholdMs.toFloat(),
                                300f..3000f,
                                8,
                            ) {
                                onChange { copy(latencyThresholdMs = it) }
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.target_speed),
                                { stringResource(R.string.unit_mbps, it / 1000.0) },
                                config.speedThresholdKbps.toFloat(),
                                500f..20000f,
                                38,
                            ) {
                                onChange { copy(speedThresholdKbps = it) }
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.weak_signal_threshold),
                                { stringResource(R.string.unit_dbm, it) },
                                config.weakSignalDbm.toFloat(),
                                -125f..-95f,
                                29,
                            ) {
                                onChange { copy(weakSignalDbm = it) }
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.consecutive_failures),
                                { stringResource(R.string.unit_count, it) },
                                config.consecutiveFailures.toFloat(),
                                2f..5f,
                                2,
                            ) {
                                onChange { copy(consecutiveFailures = it) }
                            }
                        }
                        item {
                            SettingSlider(
                                stringResource(R.string.cooldown),
                                { stringResource(R.string.unit_minutes, it) },
                                config.cooldownMinutes.toFloat(),
                                1f..30f,
                                28,
                            ) {
                                onChange { copy(cooldownMinutes = it) }
                            }
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    stringResource(R.string.quality_explanation),
                                    Modifier.padding(14.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    SettingsPage.DATA_PLANS -> {
                        item {
                            SettingsPageHeader(stringResource(R.string.settings_plans)) {
                                page = SettingsPage.HOME
                            }
                        }
                        item {
                            DataPlanSettings(
                                lines = lines,
                                plans = plans,
                                onPlansChange = onPlansChange,
                            )
                        }
                    }
                    SettingsPage.LOGS,
                    SettingsPage.LICENSES -> Unit
                }
            }
    }
}

private enum class SettingsPage {
    HOME,
    POWER_SAVING,
    WIFI,
    QUALITY,
    DATA_PLANS,
    LOGS,
    LICENSES,
}

@Composable
private fun MaterialYouSetting(dynamicColor: Boolean, onChange: (Boolean) -> Unit) {
    val supported = isMaterialYouSupported()
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.material_you),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(
                        if (supported) R.string.material_you_description
                        else R.string.material_you_unavailable,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = supported && dynamicColor,
                onCheckedChange = onChange,
                enabled = supported,
            )
        }
    }
}

@Composable
private fun SettingsPageHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back_to_settings))
        }
        Spacer(Modifier.width(4.dp))
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsCategory(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = .55f),
            contentColor = LocalContentColor.current,
        ) {
            Icon(painterResource(iconRes), null, Modifier.padding(9.dp).size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                title,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = .74f),
            )
        }
    }
}

@Composable
private fun DataPlanSettings(
    lines: List<SimLine>,
    plans: List<SimPlanConfig>,
    onPlansChange: (List<SimPlanConfig>) -> Unit,
) {
    fun update(plan: SimPlanConfig) {
        onPlansChange(plans.filterNot { it.subId == plan.subId } + plan)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lines.isEmpty()) {
            Text(
                stringResource(R.string.plan_requires_sim),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        lines.forEach { line ->
            val plan =
                plans.firstOrNull { it.subId == line.subId } ?: SimPlanConfig(subId = line.subId)
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(line.title, fontWeight = FontWeight.Bold)
                            Text(
                                stringResource(R.string.plan_use_balance),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(plan.enabled, { update(plan.copy(enabled = it)) })
                    }
                    AnimatedVisibility(plan.enabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DataPlanType.entries.forEach { type ->
                                    FilterChip(
                                        selected = plan.type == type,
                                        onClick = {
                                            update(
                                                plan.copy(type = type, manualRemainingBytes = null),
                                            )
                                        },
                                        label = { Text(stringResource(type.labelRes)) },
                                    )
                                }
                            }
                            when (plan.type) {
                                DataPlanType.MONTHLY -> {
                                    CapacitySlider(
                                        stringResource(R.string.plan_monthly_limit),
                                        plan.capacityBytes,
                                        200L * GB,
                                    ) {
                                        update(
                                            plan.copy(
                                                capacityBytes = it,
                                                manualRemainingBytes = null,
                                            ),
                                        )
                                    }
                                    SettingSlider(
                                        stringResource(R.string.plan_billing_day),
                                        { stringResource(R.string.plan_billing_day_value, it) },
                                        plan.billingDay.toFloat(),
                                        1f..31f,
                                        29,
                                    ) {
                                        update(plan.copy(billingDay = it))
                                    }
                                }
                                DataPlanType.FIXED -> {
                                    CapacitySlider(
                                        stringResource(R.string.plan_capacity),
                                        plan.capacityBytes,
                                        300L * GB,
                                    ) {
                                        update(
                                            plan.copy(
                                                capacityBytes = it,
                                                manualRemainingBytes = null,
                                            ),
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PlanDateButton(
                                            stringResource(R.string.plan_start),
                                            plan.startEpochDay,
                                            Modifier.weight(1f),
                                        ) {
                                            update(
                                                plan.copy(
                                                    startEpochDay =
                                                        it.coerceAtMost(plan.endEpochDay),
                                                ),
                                            )
                                        }
                                        PlanDateButton(
                                            stringResource(R.string.plan_end),
                                            plan.endEpochDay,
                                            Modifier.weight(1f),
                                        ) {
                                            update(
                                                plan.copy(
                                                    endEpochDay =
                                                        it.coerceAtLeast(plan.startEpochDay),
                                                ),
                                            )
                                        }
                                    }
                                }
                                DataPlanType.FLEXIBLE -> {
                                    plan.allowances.forEachIndexed { index, allowance ->
                                        FlexibleAllowanceEditor(
                                            allowance = allowance,
                                            index = index,
                                            onChange = { changed ->
                                                update(
                                                    plan.copy(
                                                        allowances =
                                                            plan.allowances.map {
                                                                if (it.id == changed.id) changed
                                                                else it
                                                            },
                                                        manualRemainingBytes = null,
                                                    ),
                                                )
                                            },
                                            onDelete = {
                                                update(
                                                    plan.copy(
                                                        allowances =
                                                            plan.allowances.filterNot {
                                                                it.id == allowance.id
                                                            },
                                                        manualRemainingBytes = null,
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            val today = LocalDate.now()
                                            val next =
                                                DataAllowance(
                                                    id = System.currentTimeMillis(),
                                                    name = "",
                                                    capacityBytes = 3L * GB,
                                                    startEpochDay = today.toEpochDay(),
                                                    endEpochDay = today.plusDays(30).toEpochDay(),
                                                )
                                            update(plan.copy(allowances = plan.allowances + next))
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.Add, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.plan_add_top_up))
                                    }
                                    if (plan.allowances.isEmpty()) {
                                        Text(
                                            stringResource(R.string.plan_add_top_up_detail),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }

                            val totalCapacity =
                                when (plan.type) {
                                    DataPlanType.FLEXIBLE ->
                                        plan.allowances.sumOf { it.capacityBytes }
                                    else -> plan.capacityBytes
                                }
                            if (totalCapacity > 0) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            stringResource(R.string.plan_manual_remaining),
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            stringResource(R.string.plan_manual_detail),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Switch(
                                        checked = plan.manualRemainingBytes != null,
                                        onCheckedChange = {
                                            update(
                                                plan.copy(
                                                    manualRemainingBytes =
                                                        if (it) totalCapacity else null,
                                                ),
                                            )
                                        },
                                    )
                                }
                                AnimatedVisibility(plan.manualRemainingBytes != null) {
                                    CapacitySlider(
                                        stringResource(R.string.plan_remaining),
                                        plan.manualRemainingBytes ?: totalCapacity,
                                        totalCapacity,
                                    ) {
                                        update(
                                            plan.copy(
                                                manualRemainingBytes =
                                                    it.coerceAtMost(totalCapacity),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(
            stringResource(R.string.plan_policy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FlexibleAllowanceEditor(
    allowance: DataAllowance,
    index: Int,
    onChange: (DataAllowance) -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    allowance.name.ifBlank {
                        stringResource(R.string.data_allowance_default_name, index + 1)
                    },
                    Modifier.weight(1f),
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete))
                }
            }
            CapacitySlider(
                stringResource(R.string.plan_capacity),
                allowance.capacityBytes,
                300L * GB,
            ) {
                onChange(allowance.copy(capacityBytes = it))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlanDateButton(
                    stringResource(R.string.plan_start),
                    allowance.startEpochDay,
                    Modifier.weight(1f),
                ) {
                    onChange(allowance.copy(startEpochDay = it.coerceAtMost(allowance.endEpochDay)))
                }
                PlanDateButton(
                    stringResource(R.string.plan_end),
                    allowance.endEpochDay,
                    Modifier.weight(1f),
                ) {
                    onChange(
                        allowance.copy(endEpochDay = it.coerceAtLeast(allowance.startEpochDay)),
                    )
                }
            }
        }
    }
}

@Composable
private fun CapacitySlider(label: String, bytes: Long, maxBytes: Long, onValue: (Long) -> Unit) {
    val maximum = capacitySteps(maxBytes).coerceAtLeast(1)
    SettingSlider(
        label,
        { stringResource(R.string.unit_gb, it * CAPACITY_STEP_BYTES.toDouble() / GB) },
        capacitySteps(bytes).toFloat(),
        0f..maximum.toFloat(),
        maximum - 1,
    ) {
        onValue(it * CAPACITY_STEP_BYTES)
    }
}

@Composable
private fun PlanDateButton(
    label: String,
    epochDay: Long,
    modifier: Modifier = Modifier,
    onDate: (Long) -> Unit,
) {
    val context = LocalContext.current
    val date = LocalDate.ofEpochDay(epochDay)
    var dialog by remember { mutableStateOf<DatePickerDialog?>(null) }
    DisposableEffect(context) {
        onDispose { dialog?.dismiss() }
    }
    FilledTonalButton(
        onClick = {
            dialog?.dismiss()
            dialog =
                DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            onDate(LocalDate.of(year, month + 1, day).toEpochDay())
                        },
                        date.year,
                        date.monthValue - 1,
                        date.dayOfMonth,
                    )
                    .apply { show() }
        },
        modifier = modifier,
    ) {
        Icon(painterResource(R.drawable.ic_calendar_month), null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(
                R.string.plan_date,
                label,
                date.format(
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                        .withLocale(LocalConfiguration.current.locales[0]),
                ),
            ),
        )
    }
}

@Composable
private fun WifiRoleSetting(
    role: SimRole,
    enabled: Boolean,
    selectedSubId: Int,
    lines: List<SimLine>,
    onEnabled: (Boolean) -> Unit,
    onSelected: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.wifi_restore_role, stringResource(role.labelRes)),
                Modifier.weight(1f),
                fontWeight = FontWeight.Medium,
            )
            Switch(enabled, onEnabled)
        }
        AnimatedVisibility(enabled) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (lines.isEmpty()) {
                    Text(
                        stringResource(R.string.no_active_sim),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        lines.forEach { line ->
                            FilterChip(
                                selected = selectedSubId == line.subId,
                                onClick = { onSelected(line.subId) },
                                label = {
                                    Text(line.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                            )
                        }
                    }
                    if (selectedSubId !in lines.map { it.subId }) {
                        Text(
                            if (selectedSubId < 0) stringResource(R.string.wifi_select_target)
                            else stringResource(R.string.wifi_target_missing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueText: @Composable (Int) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValue: (Int) -> Unit,
) {
    var draft by remember(value, range) { mutableStateOf(value.coerceIn(range)) }
    Column(Modifier.padding(horizontal = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                valueText(draft.roundToInt()),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        Slider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = {
                val chosen = draft.roundToInt()
                if (chosen != value.roundToInt()) onValue(chosen)
            },
            valueRange = range,
            steps = steps,
        )
    }
}

private const val REQUEST_SHIZUKU = 6201
