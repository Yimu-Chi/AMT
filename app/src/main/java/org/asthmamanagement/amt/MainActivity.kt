package org.asthmamanagement.amt

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val control by viewModels<ControlViewModel>()
    private val daily by viewModels<DailyViewModel>()
    private val maintenance by viewModels<MaintenanceViewModel>()
    private val visits by viewModels<VisitViewModel>()
    private val export by viewModels<ExportViewModel>()
    private val exportDestination = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        export.saveTo(result.data?.data.takeIf { result.resultCode == RESULT_OK })
    }
    private var notificationDose by mutableStateOf<DoseKey?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) notificationDose = doseFromIntent(intent)
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) {
                darkColorScheme(primary = Color(0xFF92D5CC))
            } else {
                lightColorScheme(primary = Color(0xFF135A56), background = Color(0xFFF5F8F6))
            }
            MaterialTheme(colorScheme = colors) {
                AmtApp(
                    control, daily, maintenance, visits, export, ::chooseExportDestination, notificationDose,
                ) { notificationDose = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationDose = doseFromIntent(intent)
    }

    private fun chooseExportDestination(intent: Intent) {
        try {
            exportDestination.launch(intent)
        } catch (_: ActivityNotFoundException) {
            export.pickerUnavailable()
        }
    }
}

private enum class Destination(val title: String, val tabIcon: ImageVector? = null) {
    HOME("首页", Icons.Filled.Home),
    CONTROL("控制状况", Icons.Filled.Favorite),
    MEDICATION("用药管理", Icons.Filled.AddCircle),
    VISITS("就诊与复查", Icons.Filled.DateRange),
    PROFILE("档案与行动计划", Icons.Filled.Person),
    JOURNAL("日常记录"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AmtApp(
    control: ControlViewModel, daily: DailyViewModel, maintenance: MaintenanceViewModel, visits: VisitViewModel,
    export: ExportViewModel, chooseExportDestination: (Intent) -> Unit,
    notificationDose: DoseKey?, consumeNotification: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(Destination.HOME) }
    var readingMode by rememberSaveable { mutableStateOf(ReadingMode.NONE) }
    var readingFromHome by rememberSaveable { mutableStateOf(false) }
    var profileForm by rememberSaveable { mutableStateOf<ProfileForm?>(null) }
    var medication by rememberSaveable { mutableStateOf(MedicationRoute()) }
    var journal by rememberSaveable { mutableStateOf(JournalRoute()) }
    var visitRoute by rememberSaveable { mutableStateOf(VisitRoute()) }
    var visitOrigin by rememberSaveable { mutableStateOf<Destination?>(null) }
    var journalOrigin by rememberSaveable { mutableStateOf(Destination.HOME) }
    var chooseVisitFor by rememberSaveable { mutableStateOf<String?>(null) }
    var returnToJournal by rememberSaveable { mutableStateOf(false) }
    var maintenanceRoute by rememberSaveable { mutableStateOf<MaintenanceRoute?>(null) }
    var medicationFromHome by rememberSaveable { mutableStateOf(false) }
    var eventId by rememberSaveable { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    val data by control.data.collectAsStateWithLifecycle()
    val busy by control.busy.collectAsStateWithLifecycle()
    val alerts by control.alerts.collectAsStateWithLifecycle()
    val error by control.error.collectAsStateWithLifecycle()
    val dailyData by daily.data.collectAsStateWithLifecycle()
    val savingDaily by daily.busy.collectAsStateWithLifecycle()
    val dailyAlerts by daily.alerts.collectAsStateWithLifecycle()
    val dailyError by daily.error.collectAsStateWithLifecycle()
    val maintenanceData by maintenance.data.collectAsStateWithLifecycle()
    val savingMaintenance by maintenance.busy.collectAsStateWithLifecycle()
    val maintenanceError by maintenance.error.collectAsStateWithLifecycle()
    val reminderAccess by maintenance.access.collectAsStateWithLifecycle()
    val visitData by visits.data.collectAsStateWithLifecycle()
    val savingVisit by visits.busy.collectAsStateWithLifecycle()
    val visitError by visits.error.collectAsStateWithLifecycle()
    val pageState = rememberSaveableStateHolder()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
            }
        }
    }
    LifecycleResumeEffect(Unit) {
        now = Instant.now()
        maintenance.resume()
        onPauseOrDispose { }
    }
    LaunchedEffect(notificationDose) {
        if (notificationDose != null) {
            returnToJournal = false
            visitOrigin = null
            journalOrigin = Destination.HOME
            chooseVisitFor = null
            visitRoute = VisitRoute()
            medicationFromHome = false
            readingMode = ReadingMode.NONE
            readingFromHome = false
            profileForm = null
            eventId = null
            medication = MedicationRoute()
            maintenanceRoute = MaintenanceRoute(MaintenancePage.DOSE, notificationDose)
            destination = Destination.MEDICATION
            consumeNotification()
        }
    }
    val isHome = destination == Destination.HOME
    val openVisit: (String) -> Unit = { id ->
        if (destination == Destination.JOURNAL && journalOrigin == Destination.VISITS && visitRoute.visitId == id) {
            journalOrigin = Destination.HOME
            journal = JournalRoute()
        } else {
            if (destination != Destination.VISITS && journalOrigin != Destination.VISITS) visitOrigin = destination
            if (journalOrigin == Destination.VISITS) journalOrigin = Destination.HOME
            visitRoute = VisitRoute(VisitPage.DETAILS, id)
        }
        eventId = null
        destination = Destination.VISITS
    }
    val closeReading = {
        readingMode = ReadingMode.NONE
        if (readingFromHome) destination = Destination.HOME
        readingFromHome = false
    }
    val back = {
        when {
            destination == Destination.MEDICATION && maintenanceRoute != null -> {
                val route = maintenanceRoute
                maintenanceRoute = if (route?.page == MaintenancePage.DOSE && route.day != null)
                    MaintenanceRoute(MaintenancePage.DOSES, day = route.day) else null
                if (medicationFromHome) destination = Destination.HOME
                medicationFromHome = false
            }
            returnToJournal -> {
                returnToJournal = false
                medication = MedicationRoute()
                destination = Destination.JOURNAL
            }
            readingMode != ReadingMode.NONE -> closeReading()
            destination == Destination.PROFILE && profileForm != null -> profileForm = null
            destination == Destination.VISITS -> {
                val origin = visitOrigin
                when {
                    visitRoute.page == VisitPage.DETAILS && origin != null -> {
                        visitRoute = VisitRoute()
                        visitOrigin = null
                        destination = origin
                    }
                    visitRoute.page == VisitPage.LIST -> destination = Destination.HOME
                    else -> visitRoute = visitRoute.parent()
                }
            }
            destination == Destination.MEDICATION && medication.page != MedicationPage.LIST -> {
                val canister = medication.canisterId
                medication = if (canister != null && medication.page != MedicationPage.CANISTER)
                    MedicationRoute(MedicationPage.CANISTER, canister) else MedicationRoute()
                if (medication.page == MedicationPage.LIST && medicationFromHome) {
                    destination = Destination.HOME
                    medicationFromHome = false
                }
            }
            destination == Destination.JOURNAL && journal.page != JournalPage.LIST -> {
                val record = journal.recordId
                if (journal.page == JournalPage.EDITOR && record != null) {
                    journal = JournalRoute(JournalPage.DETAILS, record)
                } else {
                    journal = JournalRoute()
                    if (journalOrigin != Destination.HOME) {
                        destination = journalOrigin
                        journalOrigin = Destination.HOME
                    }
                }
            }
            destination == Destination.JOURNAL -> {
                destination = journalOrigin
                journalOrigin = Destination.HOME
            }
            else -> destination = Destination.HOME
        }
    }
    BackHandler(enabled = !isHome, onBack = back)

    val showTabs = when (destination) {
        Destination.HOME -> true
        Destination.PROFILE -> profileForm == null
        Destination.CONTROL -> readingMode == ReadingMode.NONE
        Destination.MEDICATION -> medication.page == MedicationPage.LIST && maintenanceRoute == null
        Destination.VISITS -> visitRoute.page == VisitPage.LIST
        Destination.JOURNAL -> false
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(when {
                        isHome -> "A.M.T."
                        destination == Destination.PROFILE && profileForm == ProfileForm.EXPORT -> "导出记录"
                        else -> destination.title
                    })
                },
                navigationIcon = {
                    if (!showTabs) {
                        IconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (showTabs) MainNavigation(destination) { tab ->
                if (tab != destination) {
                    destination = tab
                    visitOrigin = null
                    journalOrigin = Destination.HOME
                    journal = JournalRoute()
                }
            }
        },
    ) { padding ->
        val scroll = key(destination, readingMode, medication, journal, maintenanceRoute, visitRoute, profileForm) {
            rememberScrollState()
        }
        val current = data
        val dailySnapshot = dailyData
        val maintenanceSnapshot = maintenanceData
        val visitSnapshot = visitData
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isHome) {
                if (current != null) TodayReadings(current, today) {
                    readingFromHome = true
                    readingMode = it
                    destination = Destination.CONTROL
                }
                if (maintenanceSnapshot != null) TodayDoses(maintenanceSnapshot, today, now) { dose ->
                    medicationFromHome = true
                    medication = MedicationRoute()
                    maintenanceRoute = MaintenanceRoute(MaintenancePage.DOSE, dose)
                    destination = Destination.MEDICATION
                }
                if (dailySnapshot != null) {
                    SectionCard("日常记录") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                journalOrigin = Destination.HOME
                                journal = JournalRoute(JournalPage.EDITOR)
                                destination = Destination.JOURNAL
                            }) { Text("记录不适") }
                            OutlinedButton(onClick = {
                                medicationFromHome = true
                                medication = MedicationRoute(MedicationPage.USE_FORM)
                                destination = Destination.MEDICATION
                            }) { Text("记录缓解用药") }
                        }
                    }
                    val activeCanisters = dailySnapshot.canisters.filter { it.active }
                    if (activeCanisters.isNotEmpty()) SectionCard("在用药罐") {
                        activeCanisters.forEach { canister ->
                            TextButton(onClick = {
                                medicationFromHome = true
                                medication = MedicationRoute(MedicationPage.CANISTER, canister.id)
                                destination = Destination.MEDICATION
                            }) { Text("${canister.title} · ${canister.balance(dailySnapshot.usesFor(canister)).label}") }
                        }
                    }
                }
                DevelopmentChecks()
            } else when (destination) {
                Destination.PROFILE -> if (current != null) ProfileScreen(
                    current, control, busy, today, profileForm,
                    exportContent = { ExportScreen(export, chooseExportDestination) },
                ) { profileForm = it }
                else Text("正在读取本机档案…")
                Destination.CONTROL -> if (current != null) pageState.SaveableStateProvider("control") {
                    ControlScreen(
                        current, today, control, busy, readingMode, dailySnapshot, maintenanceSnapshot,
                        visitSnapshot, { eventId = it }, openVisit,
                        openJournal = {
                            journalOrigin = Destination.CONTROL
                            journal = JournalRoute()
                            destination = Destination.JOURNAL
                        },
                    ) { mode -> if (mode == ReadingMode.NONE) closeReading() else readingMode = mode }
                } else Text("正在读取本机记录…")
                Destination.MEDICATION -> {
                    val planRoute = maintenanceRoute
                    if (planRoute != null) {
                        if (maintenanceSnapshot != null) MaintenanceScreen(
                            maintenanceSnapshot, maintenance, planRoute, today, now, savingMaintenance, reminderAccess,
                            { maintenanceRoute = it }, { eventId = it }, back,
                        ) else Text("正在读取维持处方…")
                    } else {
                        if (medication.page == MedicationPage.LIST && maintenanceSnapshot != null) {
                            MaintenanceOverview(maintenanceSnapshot, today) { maintenanceRoute = it }
                        }
                        if (dailySnapshot != null) MedicationScreen(
                            dailySnapshot, daily, medication, today, savingDaily, { medication = it },
                            finishUse = { canister ->
                                if (returnToJournal) back() else medication = MedicationRoute(MedicationPage.CANISTER, canister)
                            },
                            back = back,
                        ) else Text("正在读取药罐…")
                    }
                }
                Destination.JOURNAL -> if (dailySnapshot != null) JournalScreen(
                    dailySnapshot, current, daily, journal, today, savingDaily, { journal = it },
                    openUse = { use ->
                        returnToJournal = true
                        medication = MedicationRoute(MedicationPage.USE_FORM, use.canisterId, use.id)
                        destination = Destination.MEDICATION
                    },
                    back = back,
                    linkedVisit = visitSnapshot?.let { snapshot -> journal.recordId?.let(snapshot::forDiscomfort) },
                    openVisit = openVisit,
                    chooseVisit = if (visitSnapshot == null) null else { id -> chooseVisitFor = id },
                ) else Text("正在读取不适记录…")
                Destination.VISITS -> if (visitSnapshot != null) {
                    // Retain filters and the selected metric when opening linked details.
                    val stateKey = when (visitRoute.page) {
                        VisitPage.LIST -> "visit_timeline"
                        VisitPage.TRENDS -> "check_trends"
                        else -> null
                    }
                    val visitContent: @Composable () -> Unit = {
                        VisitScreen(
                            visitRoute, visitSnapshot, dailySnapshot, maintenanceSnapshot, today, visits, savingVisit,
                            { visitRoute = it }, { eventId = it },
                        ) { id ->
                            journalOrigin = Destination.VISITS
                            journal = JournalRoute(JournalPage.DETAILS, id)
                            destination = Destination.JOURNAL
                        }
                    }
                    if (stateKey == null) visitContent() else pageState.SaveableStateProvider(stateKey, visitContent)
                } else Text("正在读取就诊记录…")
                Destination.HOME -> Unit
            }
        }
    }
    if (dailyAlerts.isNotEmpty()) ControlAlerts(dailyAlerts, daily::dismissAlerts)
    else ControlAlerts(alerts, control::dismissAlerts)
    maintenanceData?.let { data ->
        data.events.firstOrNull { it.id == eventId }?.let { event ->
            val linked = visitData?.forEvent(event.id)
            PrescriptionEventDetails(data, event, linked, openVisit) { eventId = null }
        }
    }
    val editingLink = chooseVisitFor
    val visitSnapshot = visitData
    if (editingLink != null && visitSnapshot != null) {
        ChooseDiscomfortVisit(visitSnapshot, visitSnapshot.forDiscomfort(editingLink), savingVisit, select = { id ->
            visits.linkDiscomfort(editingLink, id) { chooseVisitFor = null }
        }, close = { chooseVisitFor = null })
    }
    (visitError ?: maintenanceError ?: dailyError ?: error)?.let {
        val dismiss: () -> Unit = when {
            visitError != null -> visits::dismissError
            maintenanceError != null -> { { maintenance.error.value = null } }
            dailyError != null -> daily::dismissError
            else -> control::dismissError
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("未能保存") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } },
        )
    }
}

@Composable
private fun MainNavigation(selected: Destination, select: (Destination) -> Unit) {
    NavigationBar {
        Destination.entries.forEach { tab ->
            val icon = tab.tabIcon ?: return@forEach
            NavigationBarItem(
                selected = selected == tab,
                onClick = { select(tab) },
                icon = { Icon(icon, contentDescription = null) },
                label = { Text(tab.title, textAlign = TextAlign.Center, maxLines = 2) },
            )
        }
    }
}
