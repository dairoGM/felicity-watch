package com.dairoroberto.felicitywatch.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.SpaceDashboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dairoroberto.felicitywatch.ui.alerts.AlertsHostScreen
import com.dairoroberto.felicitywatch.ui.appliances.AppliancesScreen
import com.dairoroberto.felicitywatch.ui.billing.BillingScreen
import com.dairoroberto.felicitywatch.ui.calculator.BatteryAutonomyCalculatorScreen
import com.dairoroberto.felicitywatch.ui.clients.ClientDetailScreen
import com.dairoroberto.felicitywatch.ui.clients.ClientsScreen
import com.dairoroberto.felicitywatch.ui.dashboard.DashboardScreen
import com.dairoroberto.felicitywatch.ui.devices.DevicesScreen
import com.dairoroberto.felicitywatch.ui.events.EventDetailScreen
import com.dairoroberto.felicitywatch.ui.events.EventDetailViewModel
import com.dairoroberto.felicitywatch.ui.events.EventsScreen
import com.dairoroberto.felicitywatch.ui.more.MoreMenuItem
import com.dairoroberto.felicitywatch.ui.more.MoreScreen
import com.dairoroberto.felicitywatch.ui.onboarding.OnboardingScreen
import com.dairoroberto.felicitywatch.ui.report.ReportScreen
import com.dairoroberto.felicitywatch.ui.settings.SettingsScreen
import com.dairoroberto.felicitywatch.ui.theme.ThemeViewModel
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Barra inferior fija a 4 destinos de uso diario; todo lo demás (Alertas,
 * Calculadora, Ajustes, y lo que se agregue después) vive en "Más" como una
 * lista de filas — así el menú escala sin saturar la barra inferior (más de
 * 5 ítems ahí se ve apretado y deja de ser legible en pantallas angostas).
 */
private sealed class MainDestination(val route: String, val label: String, val icon: ImageVector) {
    data object Dashboard : MainDestination("dashboard", "Panel", Icons.Default.SpaceDashboard)
    data object Devices : MainDestination("devices", "Equipos", Icons.Default.Memory)
    data object Report : MainDestination("report", "Reporte", Icons.AutoMirrored.Filled.ShowChart)
    data object More : MainDestination("more", "Más", Icons.Default.MoreHoriz)
}

private sealed class MoreDestination(val route: String) {
    data object Alerts : MoreDestination("alerts")
    data object Calculator : MoreDestination("calculator")
    data object Appliances : MoreDestination("appliances")
    data object Billing : MoreDestination("billing")
    data object Settings : MoreDestination("settings")
    data object Clients : MoreDestination("clients")
    data object Events : MoreDestination("events")
    data object EventDetail : MoreDestination("eventDetail/{eventId}") {
        fun buildRoute(eventId: String): String = "eventDetail/" + URLEncoder.encode(eventId, "UTF-8")
    }
    // displayName va codificado en la URL de la ruta y puede ser null (sin
    // nombre asignado aún) — "null" literal como sentinel, decodificado de
    // vuelta a null en el composable de destino.
    data object ClientDetail : MoreDestination("clientDetail/{deviceId}/{displayName}") {
        fun buildRoute(deviceId: String, displayName: String?): String {
            val encodedName = URLEncoder.encode(displayName ?: "null", "UTF-8")
            return "clientDetail/$deviceId/$encodedName"
        }
    }
}

private val bottomDestinations = listOf(
    MainDestination.Dashboard,
    MainDestination.Devices,
    MainDestination.Report,
    MainDestination.More
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FelicityWatchNavHost(
    rootViewModel: RootViewModel = hiltViewModel(),
    themeViewModel: ThemeViewModel = hiltViewModel()
) {
    val onboardingCompleted by rootViewModel.onboardingCompleted.collectAsState()

    if (!onboardingCompleted) {
        OnboardingScreen(onFinished = { rootViewModel.completeOnboarding() })
        return
    }

    // Un cliente ya aprobado puede ser revocado por la master en cualquier
    // momento, pero EvaluateDeviceApprovalUseCase solo se corría una vez al
    // arrancar — si la app quedaba abierta, seguía funcionando con
    // normalidad pese a la revocación hasta que el usuario la cerraba y
    // volvía a abrir. Re-chequear en cada ON_RESUME cubre el caso real
    // (cambiar de app y volver, o directamente reabrir) sin necesidad de
    // pollear en segundo plano.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                rootViewModel.checkDeviceAccess(showCheckingState = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val deviceAccessState by rootViewModel.deviceAccessState.collectAsState()
    when (val access = deviceAccessState) {
        DeviceAccessState.Checking -> {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.material3.MaterialTheme.colorScheme.background),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            return
        }
        DeviceAccessState.Blocked -> {
            DeviceBlockedScreen(
                onAccessGranted = { rootViewModel.checkDeviceAccess() },
                onRetryCheck = { rootViewModel.checkDeviceAccess() }
            )
            return
        }
        // Venció el periodo free: pide el ID de la transferencia. No es la
        // misma pantalla que Blocked — ahí falta un código, aquí falta el pago.
        is DeviceAccessState.TransferRequired -> {
            LicenseTransferScreen(
                license = access.license,
                freePeriodDays = access.freePeriodDays,
                onStateChanged = { rootViewModel.checkDeviceAccess() }
            )
            return
        }
        is DeviceAccessState.LicenseBlocked -> {
            LicenseBlockedScreen(license = access.license)
            return
        }
        DeviceAccessState.Allowed -> Unit
    }

    val navController = rememberNavController()
    val darkModeEnabled by themeViewModel.darkModeEnabled.collectAsState()
    // Compartido con ClientsScreen/SettingsScreen (mismo hiltViewModel sin
    // scope de ruta) — solo se usa aquí para decidir si "Clientes" aparece
    // en el menú Más, igual criterio que antes ocultaba la pestaña entera.
    val settingsViewModelForMoreMenu: com.dairoroberto.felicitywatch.ui.settings.SettingsViewModel = hiltViewModel()
    val isMasterDevice by settingsViewModelForMoreMenu.isMasterDevice.collectAsState()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Solo pedimos confirmación de salida si el usuario intenta presionar atrás
    // desde la pestaña principal (Panel). Si está en otra pestaña, el botón atrás
    // simplemente lo regresará al Panel (comportamiento estándar).
    var showExitConfirm by remember { mutableStateOf(false) }
    val activity = LocalContext.current as? android.app.Activity
    BackHandler(enabled = currentRoute == MainDestination.Dashboard.route) { showExitConfirm = true }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("¿Salir de Felicity Watch?") },
            text = { Text("El monitoreo en segundo plano sigue activo aunque cierres la app.") },
            confirmButton = {
                TextButton(onClick = {
                    showExitConfirm = false
                    activity?.finish()
                }) { Text("Salir") }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text("Cancelar") }
            }
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Felicity Watch") }) },
        bottomBar = {
            NavigationBar {
                val moreRoutes = setOf(
                    MainDestination.More.route,
                    MoreDestination.Alerts.route,
                    MoreDestination.Calculator.route,
                    MoreDestination.Appliances.route,
                    MoreDestination.Billing.route,
                    MoreDestination.Settings.route,
                    MoreDestination.Events.route,
                    MoreDestination.EventDetail.route
                )
                bottomDestinations.forEach { destination ->
                    val isMoreTab = destination == MainDestination.More
                    val isCurrentlyInMoreTab = currentRoute in moreRoutes
                    NavigationBarItem(
                        selected = if (isMoreTab) isCurrentlyInMoreTab else currentRoute == destination.route,
                        onClick = {
                            // Cada ítem de la barra es una pestaña independiente:
                            // popUpTo(startDestination) descarta CUALQUIER resto
                            // de las otras ramas (incluida la de "Más" con sus
                            // subrutas acumuladas) antes de entrar, así nunca se
                            // apilan Dashboard→More→Alerts→More→Alerts... — sin
                            // esto, "atrás" desde Panel tenía que atravesar cada
                            // capa vieja en vez de ir directo a la anterior real.
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = !isMoreTab
                            }
                        },
                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                        label = { Text(destination.label) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = MainDestination.Dashboard.route,
            modifier = Modifier.padding(padding)
        ) {
            composable(MainDestination.Dashboard.route) { DashboardScreen() }
            composable(MainDestination.Devices.route) { DevicesScreen() }
            composable(MainDestination.Report.route) { ReportScreen() }
            composable(MainDestination.More.route) {
                MoreScreen(
                    items = listOfNotNull(
                        if (isMasterDevice) {
                            MoreMenuItem(
                                label = "Clientes",
                                subtitle = "Códigos de acceso, listado y detalle de cada dispositivo",
                                icon = Icons.Default.Memory,
                                onClick = { navController.navigate(MoreDestination.Clients.route) { launchSingleTop = true } }
                            )
                        } else null,
                        MoreMenuItem(
                            label = "Eventos del sistema",
                            subtitle = "Qué pasó en cada corte o alarma, explicado paso a paso",
                            icon = Icons.Default.ReportProblem,
                            onClick = { navController.navigate(MoreDestination.Events.route) { launchSingleTop = true } }
                        ),
                        MoreMenuItem(
                            label = "Historial de alertas",
                            subtitle = "Eventos disparados y notificaciones push recibidas",
                            icon = Icons.Default.DisplaySettings,
                            onClick = { navController.navigate(MoreDestination.Alerts.route) { launchSingleTop = true } }
                        ),
                        MoreMenuItem(
                            label = "Calculadora de autonomía",
                            subtitle = "Simula cuánto duraría la batería con otro consumo",
                            icon = Icons.Default.Calculate,
                            onClick = { navController.navigate(MoreDestination.Calculator.route) { launchSingleTop = true } }
                        ),
                        MoreMenuItem(
                            label = "Equipos de la casa",
                            subtitle = "Registra tus equipos por habitación y ve qué se encendió",
                            icon = Icons.Default.Kitchen,
                            onClick = { navController.navigate(MoreDestination.Appliances.route) { launchSingleTop = true } }
                        ),
                        MoreMenuItem(
                            label = "Factura y ahorro",
                            subtitle = "Cuánto vas a pagar este mes y cuánto te ahorró el sol",
                            icon = Icons.Default.Savings,
                            onClick = { navController.navigate(MoreDestination.Billing.route) { launchSingleTop = true } }
                        ),
                        MoreMenuItem(
                            label = "Ajustes",
                            subtitle = "Cuenta, tema, polling y diagnóstico",
                            icon = Icons.Default.Settings,
                            onClick = { navController.navigate(MoreDestination.Settings.route) { launchSingleTop = true } }
                        )
                    )
                )
            }
            composable(MoreDestination.Alerts.route) { AlertsHostScreen() }
            composable(MoreDestination.Events.route) {
                EventsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenEvent = { id -> navController.navigate(MoreDestination.EventDetail.buildRoute(id)) { launchSingleTop = true } }
                )
            }
            composable(
                route = MoreDestination.EventDetail.route,
                arguments = listOf(androidx.navigation.navArgument(EventDetailViewModel.ARG_EVENT_ID) { type = androidx.navigation.NavType.StringType })
            ) {
                EventDetailScreen(onBack = { navController.popBackStack() })
            }
            composable(MoreDestination.Calculator.route) { BatteryAutonomyCalculatorScreen() }
            composable(MoreDestination.Appliances.route) { AppliancesScreen() }
            composable(MoreDestination.Billing.route) { BillingScreen() }
            composable(MoreDestination.Settings.route) {
                SettingsScreen(
                    darkModeEnabled = darkModeEnabled,
                    onToggleDarkMode = themeViewModel::setDarkMode,
                    onLoggedOut = { rootViewModel.resetOnboarding() }
                )
            }
            composable(MoreDestination.Clients.route) {
                ClientsScreen(
                    onOpenClientDetail = { deviceId, displayName ->
                        navController.navigate(MoreDestination.ClientDetail.buildRoute(deviceId, displayName)) {
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(
                route = MoreDestination.ClientDetail.route,
                arguments = listOf(
                    androidx.navigation.navArgument("deviceId") { type = androidx.navigation.NavType.StringType },
                    androidx.navigation.navArgument("displayName") { type = androidx.navigation.NavType.StringType }
                )
            ) { backStackEntry ->
                val deviceId = backStackEntry.arguments?.getString("deviceId").orEmpty()
                val encodedName = backStackEntry.arguments?.getString("displayName").orEmpty()
                val displayName = URLDecoder.decode(encodedName, "UTF-8").takeIf { it != "null" }
                ClientDetailScreen(
                    deviceId = deviceId,
                    displayName = displayName,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
