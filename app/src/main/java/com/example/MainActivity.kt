package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.ai.GeminiTacticalAssistant
import com.example.data.firebase.PredictionAuditRepository
import com.example.data.firebase.authStateFlow
import com.example.data.firebase.configureAppCheck
import com.example.data.firebase.onGoogleSignInClicked
import com.example.data.firebase.signOutUser
import com.example.data.local.GUEST_USER_ID
import com.example.data.local.GuestSessionStore
import com.example.data.local.RadarDatabase
import com.example.data.remote.SportsDataRepository
import com.example.domain.model.MarketCategory
import com.example.ui.RadarMainViewModel
import com.example.ui.components.ProbabilitySurgeSnackbarHost
import com.example.ui.components.ProbabilitySurgeSnackbarVisuals
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

object RadarRoutes {
    const val EN_VIVO = "en_vivo"
    const val TODOS_PARTIDOS = "todos_partidos"
    const val PICKS_IA = "picks_ia"
    const val RADAR_VALOR = "radar_valor"
    const val TOP_10 = "top_10"
    const val MATCH_DETAIL = "match_detail/{matchId}"
    fun matchDetail(matchId: String) = "match_detail/$matchId"
}

private data class MainNavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val tag: String
)

private val PrimaryNavTabs = listOf(
    MainNavTab(RadarRoutes.EN_VIVO, "En Vivo", Icons.Filled.LiveTv, "nav_en_vivo"),
    MainNavTab(RadarRoutes.TODOS_PARTIDOS, "Partidos", Icons.Filled.CalendarMonth, "nav_todos_partidos"),
    MainNavTab(RadarRoutes.PICKS_IA, "Picks IA", Icons.Filled.AutoAwesome, "nav_picks_ia"),
    MainNavTab(RadarRoutes.RADAR_VALOR, "Radar Valor", Icons.AutoMirrored.Filled.TrendingUp, "nav_radar_valor"),
    MainNavTab(RadarRoutes.TOP_10, "Top 10", Icons.Filled.Leaderboard, "nav_top_10")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // App Check antes de UI, ViewModels u operaciones Firebase
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            FootballRadarTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val auth = remember { Firebase.auth }
    val guestSessionStore = remember(context) { GuestSessionStore(context) }

    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val isGuestMode by guestSessionStore.isGuestModeFlow
        .collectAsStateWithLifecycle(initialValue = false)

    val user = currentUser
    LaunchedEffect(user?.uid) {
        if (user != null && isGuestMode) {
            guestSessionStore.setGuestMode(false)
        }
    }

    var guestUpgradeError by remember { mutableStateOf<String?>(null) }

    when {
        user != null -> {
            key(user.uid) {
                RadarAuthenticatedRoot(
                    currentUserId = user.uid,
                    userDisplayName = user.displayName ?: user.email ?: "Analista",
                    isGuestMode = false,
                    onConnectGoogle = {},
                    onSignOutOrExitGuest = {
                        signOutUser(credentialManager, scope) {
                            scope.launch { guestSessionStore.setGuestMode(false) }
                        }
                    },
                    externalErrorMessage = null,
                    onClearExternalError = {}
                )
            }
        }
        isGuestMode -> {
            key(GUEST_USER_ID) {
                RadarAuthenticatedRoot(
                    currentUserId = GUEST_USER_ID,
                    userDisplayName = "Modo Invitado",
                    isGuestMode = true,
                    onConnectGoogle = {
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                scope.launch { guestSessionStore.setGuestMode(false) }
                            },
                            onAuthError = { msg -> guestUpgradeError = msg },
                            scope = scope,
                            onAuthCancelled = {}
                        )
                    },
                    onSignOutOrExitGuest = {
                        scope.launch { guestSessionStore.setGuestMode(false) }
                    },
                    externalErrorMessage = guestUpgradeError,
                    onClearExternalError = { guestUpgradeError = null }
                )
            }
        }
        else -> {
            AuthScreen(
                onAuthSuccess = {
                    scope.launch { guestSessionStore.setGuestMode(false) }
                },
                onContinueAsGuest = {
                    scope.launch { guestSessionStore.setGuestMode(true) }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarAuthenticatedRoot(
    currentUserId: String,
    userDisplayName: String,
    isGuestMode: Boolean,
    onConnectGoogle: () -> Unit,
    onSignOutOrExitGuest: () -> Unit,
    externalErrorMessage: String?,
    onClearExternalError: () -> Unit
) {
    val viewModel: RadarMainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val localDao = RadarDatabase.getInstance(app).radarDao()
                val auditRepo = PredictionAuditRepository(db = db, localDao = localDao)
                val sportsRepo = SportsDataRepository.create(app)
                val gemini = GeminiTacticalAssistant()
                RadarMainViewModel(sportsRepo, auditRepo, gemini, currentUserId)
            }
        }
    )

    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val allMatches by viewModel.allMatches.collectAsStateWithLifecycle()
    val filteredMatches by viewModel.filteredMatches.collectAsStateWithLifecycle()
    val liveMatches by viewModel.liveMatches.collectAsStateWithLifecycle()
    val upcomingMatches by viewModel.upcomingMatches.collectAsStateWithLifecycle()
    val historiesByMatchId by viewModel.historiesByMatchId.collectAsStateWithLifecycle()
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val picksIa by viewModel.picksIa.collectAsStateWithLifecycle()
    val radarDeValor by viewModel.radarDeValor.collectAsStateWithLifecycle()
    val top10Trends by viewModel.top10Trends.collectAsStateWithLifecycle()
    val pollingSec by viewModel.pollingIntervalSec.collectAsStateWithLifecycle()
    val probabilitySurges by viewModel.probabilitySurges.collectAsStateWithLifecycle()
    val pendingSnackbarSurge by viewModel.pendingSnackbarSurge.collectAsStateWithLifecycle()
    val trackedState by viewModel.trackedMatchesState.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    val availableCountries = remember(allMatches) {
        listOf("Todos") + allMatches.map { it.competition.country }.distinct().sorted()
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: RadarRoutes.EN_VIVO
    val isDetailRoute = currentRoute.startsWith("match_detail")

    val snackbarHostState = remember { SnackbarHostState() }
    var showSettingsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    LaunchedEffect(externalErrorMessage) {
        val msg = externalErrorMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearExternalError()
        }
    }

    LaunchedEffect(pendingSnackbarSurge) {
        val surge = pendingSnackbarSurge
        if (surge != null) {
            viewModel.consumeSnackbarSurge()
            snackbarHostState.showSnackbar(ProbabilitySurgeSnackbarVisuals(surge))
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openMatch(matchId: String) {
        viewModel.openMatchDetail(matchId)
        navController.navigate(RadarRoutes.matchDetail(matchId))
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = ObsidianBlack,
        snackbarHost = {
            ProbabilitySurgeSnackbarHost(
                hostState = snackbarHostState,
                onOpenMatch = ::openMatch
            )
        },
        topBar = {
            if (!isDetailRoute) {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "FOOTBALL RADAR AI",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = CrispWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = DeepEmeraldContainer,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "${liveMatches.size} VIVO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonPitchGreen,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.refreshNow(force = true) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("topbar_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Sincronizar ahora",
                                tint = NeonPitchGreen
                            )
                        }
                        IconButton(
                            onClick = { showSettingsDialog = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("topbar_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Ajustes y cuenta",
                                tint = SlateText
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = PitchSurface)
                )
            }
        },
        bottomBar = {
            if (!isDetailRoute) {
                NavigationBar(
                    containerColor = PitchSurface,
                    contentColor = CrispWhite,
                    windowInsets = WindowInsets.navigationBars
                ) {
                    PrimaryNavTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = { navigateTopLevel(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = {
                                Text(
                                    text = tab.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.testTag(tab.tag),
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = NeonPitchGreen,
                                selectedTextColor = NeonPitchGreen,
                                indicatorColor = DeepEmeraldContainer,
                                unselectedIconColor = SlateText,
                                unselectedTextColor = SlateText
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBlack)
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            NavHost(
                navController = navController,
                startDestination = RadarRoutes.EN_VIVO,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
            ) {
                composable(RadarRoutes.EN_VIVO) {
                    EnVivoScreen(
                        diagnostics = diagnostics,
                        liveMatches = liveMatches,
                        upcomingMatches = upcomingMatches,
                        allMatchesCount = allMatches.size,
                        historiesByMatchId = historiesByMatchId,
                        picksIa = picksIa,
                        radarDeValor = radarDeValor,
                        top10Trends = top10Trends,
                        probabilitySurges = probabilitySurges,
                        trackedMatchesState = trackedState,
                        onRefresh = { viewModel.refreshNow(force = true) },
                        onNavigateSection = ::navigateTopLevel,
                        onOpenMatch = ::openMatch,
                        onTogglePin = viewModel::togglePinMatch,
                        onDismissSurgeAlert = viewModel::dismissProbabilitySurge
                    )
                }

                composable(RadarRoutes.TODOS_PARTIDOS) {
                    TodosPartidosScreen(
                        diagnostics = diagnostics,
                        matches = filteredMatches,
                        availableCountries = availableCountries,
                        filters = filters,
                        historiesByMatchId = historiesByMatchId,
                        trackedMatchesState = trackedState,
                        onRefresh = { viewModel.refreshNow(force = true) },
                        onUpdateFilters = viewModel::updateFilters,
                        onOpenMatch = ::openMatch,
                        onTogglePin = viewModel::togglePinMatch
                    )
                }

                composable(RadarRoutes.PICKS_IA) {
                    PicksIaScreen(
                        diagnostics = diagnostics,
                        picksIa = picksIa,
                        onRefresh = { viewModel.refreshNow(force = true) },
                        onOpenMatch = ::openMatch,
                        onLogMarket = { mk ->
                            viewModel.logMarketPrediction(mk, mk.realDecimalOdds, mk.expectedValue)
                        }
                    )
                }

                composable(RadarRoutes.RADAR_VALOR) {
                    RadarValorScreen(
                        diagnostics = diagnostics,
                        opportunities = radarDeValor,
                        onRefresh = { viewModel.refreshNow(force = true) },
                        onOpenMatch = ::openMatch,
                        onLogValueBet = { vb ->
                            val pseudoMarket = com.example.domain.model.MarketAnalysis(
                                matchId = vb.matchId,
                                matchTitle = vb.matchTitle,
                                competitionName = vb.competitionName,
                                category = MarketCategory.OTHER,
                                marketName = vb.marketName,
                                selection = vb.selection,
                                modelProbability = vb.modelProbability,
                                fairOdds = 1.0 / vb.modelProbability.coerceAtLeast(0.01),
                                confidence = vb.confidence,
                                methodology = vb.methodology,
                                statisticalDrivers = vb.supportingStats
                            )
                            viewModel.logMarketPrediction(
                                pseudoMarket,
                                vb.realDecimalOdds,
                                vb.expectedValue
                            )
                        }
                    )
                }

                composable(RadarRoutes.TOP_10) {
                    Top10Screen(
                        diagnostics = diagnostics,
                        trends = top10Trends,
                        onRefresh = { viewModel.refreshNow(force = true) },
                        onOpenMatch = ::openMatch
                    )
                }

                composable(
                    route = RadarRoutes.MATCH_DETAIL,
                    arguments = listOf(navArgument("matchId") { type = NavType.StringType })
                ) { backStackEntry ->
                    val matchId = backStackEntry.arguments?.getString("matchId").orEmpty()
                    MatchDetailScreen(
                        detailState = detailState,
                        onBack = { navController.popBackStack() },
                        onRefreshDetail = { viewModel.openMatchDetail(matchId) },
                        onSetHalfFilter = viewModel::setDetailHalfFilter,
                        onSetRadarWindow = viewModel::setDetailRadarWindow,
                        onRequestGeminiInsight = viewModel::requestGeminiInsight,
                        onLogCardForecast = viewModel::logNextCardForecast,
                        onLogRadarPrediction = viewModel::logRadarPrediction,
                        onLogMarket = { mk ->
                            viewModel.logMarketPrediction(mk, mk.realDecimalOdds, mk.expectedValue)
                        },
                        onLogValueBet = { vb ->
                            val pseudoMarket = com.example.domain.model.MarketAnalysis(
                                matchId = vb.matchId,
                                matchTitle = vb.matchTitle,
                                competitionName = vb.competitionName,
                                category = MarketCategory.OTHER,
                                marketName = vb.marketName,
                                selection = vb.selection,
                                modelProbability = vb.modelProbability,
                                fairOdds = 1.0 / vb.modelProbability.coerceAtLeast(0.01),
                                confidence = vb.confidence,
                                methodology = vb.methodology,
                                statisticalDrivers = vb.supportingStats
                            )
                            viewModel.logMarketPrediction(
                                pseudoMarket,
                                vb.realDecimalOdds,
                                vb.expectedValue
                            )
                        }
                    )
                }
            }
        }
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            containerColor = ElevatedCard,
            titleContentColor = CrispWhite,
            textContentColor = SlateText,
            title = {
                Text("Ajustes y Cuenta", style = MaterialTheme.typography.titleLarge)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Sesión: $userDisplayName",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrispWhite
                    )
                    Text(
                        text = "Frecuencia de actualización en vivo",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateText
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = pollingSec == sec,
                                onClick = { viewModel.setPollingInterval(sec) },
                                label = { Text("${sec}s") }
                            )
                        }
                    }
                    if (isGuestMode) {
                        Button(
                            onClick = {
                                showSettingsDialog = false
                                onConnectGoogle()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPitchGreen,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dialog_connect_google_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Conectar con Google")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            showSettingsDialog = false
                            onSignOutOrExitGuest()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sign_out_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            tint = CrimsonAlert,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isGuestMode) "Salir del modo invitado" else "Cerrar sesión",
                            color = CrimsonAlert
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Listo", color = NeonPitchGreen)
                }
            }
        )
    }
}
