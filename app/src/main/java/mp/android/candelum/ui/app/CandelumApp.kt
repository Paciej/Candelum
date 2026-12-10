package mp.android.candelum.ui.app

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import mp.android.candelum.home.Scope
import mp.android.candelum.home.toTarget
import mp.android.candelum.light.Light
import mp.android.candelum.light.LightCommand
import mp.android.candelum.light.LightTarget
import mp.android.candelum.ui.addlight.AddLightRoute
import mp.android.candelum.ui.addlight.AddLightViewModel
import mp.android.candelum.ui.devices.DevicesScreen
import mp.android.candelum.ui.devices.DevicesViewModel
import mp.android.candelum.ui.home.AssignRoomSheet
import mp.android.candelum.ui.home.HomeOverviewScreen
import mp.android.candelum.ui.home.RoomScreen
import mp.android.candelum.ui.lights.LightDetailScreen
import mp.android.candelum.ui.lights.displayName
import mp.android.candelum.ui.lights.LightActionsSheet
import mp.android.candelum.ui.lights.RenameLightDialog
import mp.android.candelum.ui.modes.ModesScreen
import mp.android.candelum.ui.pairing.PairingScreen
import mp.android.candelum.ui.pairing.PairingViewModel
import mp.android.candelum.ui.settings.SettingsScreen

@Composable
fun CandelumApp(viewModel: AppViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBars = MainTab.entries.any { it.route == currentRoute }

    val connection by viewModel.connection.collectAsState()
    val lights by viewModel.visibleLights.collectAsState()
    val rooms by viewModel.rooms.collectAsState()
    val selected by viewModel.selected.collectAsState()
    val title by viewModel.title.collectAsState()
    val overview by viewModel.overview.collectAsState()
    val names by viewModel.names.collectAsState()
    val allLights by viewModel.lights.collectAsState()
    var assigning by remember { mutableStateOf<Light?>(null) }
    var actionsFor by remember { mutableStateOf<Light?>(null) }
    var renaming by remember { mutableStateOf<Light?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showSelector by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!viewModel.mqttSettings.value.isConfigured) navController.navigate(Routes.PAIRING)
    }

    Scaffold(
        topBar = {
            if (showBars) {
                CandelumTopBar(
                    title = title,
                    connection = connection,
                    onTitleClick = { showSelector = true },
                    onSettingsClick = { navController.navigate(Routes.SETTINGS)},
                )
            }
        },
        bottomBar = {
            if (showBars) {
                CandelumBottomBar(currentRoute = currentRoute) { tab ->
                    navController.navigate(tab.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = MainTab.Control.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(MainTab.Control.route) {
                val onOpen = { light: Light -> navController.navigate(Routes.light(light.id)) }
                val onPower = { light: Light, on: Boolean ->
                    viewModel.send(LightTarget.Device(light.id), LightCommand.Power(on))
                }
                if (selected == Scope.Home) {
                    HomeOverviewScreen(
                        overview = overview,
                        names = names,
                        onOpenLight = onOpen,
                        onLightPower = onPower,
                        onAddLight = { id -> navController.navigate(Routes.addLight(id)) },
                        onAssign = { actionsFor = it },
                        onHomePower = { on -> viewModel.sendToScope(LightCommand.Power(on)) },
                        onManageRooms = { navController.navigate(Routes.MANAGE_ROOMS) },
                    )
                } else {
                    RoomScreen(
                        lights = lights,
                        names = names,
                        onOpenLight = onOpen,
                        onLightPower = onPower,
                        onAddLight = { navController.navigate(Routes.addLight((selected as? Scope.OfRoom)?.roomId)) },
                        onAssign = { actionsFor = it },
                        onRoomPower = { on -> viewModel.sendToScope(LightCommand.Power(on)) },
                        onLightBrightness = { light, value ->
                            viewModel.send(LightTarget.Device(light.id), LightCommand.Brightness(value))
                        }
                    )
                }
            }
            composable(
                Routes.LIGHT,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                LightDetailScreen(
                    light = allLights[id],
                    label = displayName(id, names),
                    onBack = { navController.popBackStack() },
                    onCommand = viewModel::send,
                )
            }
            composable(MainTab.Modes.route) {
                ModesScreen(
                    scopeTitle = title,
                    target = selected.toTarget(),
                    lights = lights,
                    onCommand = viewModel::send
                )
            }
            composable(MainTab.Automations.route) { PlaceholderScreen("Automations") }
            composable(Routes.SETTINGS) {
                val mqttSettings by viewModel.mqttSettings.collectAsState()
                SettingsScreen(
                    current = mqttSettings,
                    connection = connection,
                    onSave = viewModel::saveBroker,
                    onPair = { navController.navigate(Routes.PAIRING) },
                    onOpenDevices = {navController.navigate(Routes.DEVICES)},
                    onDisconnect = viewModel::disconnect,
                    onBack = { navController.popBackStack() },
                    onAddLight = { navController.navigate(Routes.addLight())}
                )
            }
            composable(Routes.DEVICES) {
                val vm: DevicesViewModel = viewModel(factory = DevicesViewModel.Factory)
                DevicesScreen(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onManageRooms = { navController.navigate(Routes.MANAGE_ROOMS) },
                    onSelfRevoked = {
                        navController.navigate(Routes.PAIRING) { popUpTo(MainTab.Control.route) }
                    },
                )
            }
            composable(
                Routes.ADD_LIGHT,
                arguments = listOf(navArgument("room") { type = NavType.StringType; nullable = true; defaultValue = null })
                ) {
                val vm: AddLightViewModel = viewModel(factory = AddLightViewModel.Factory)
                AddLightRoute(vm = vm, onBack = { vm.cancel(); navController.popBackStack() }, onDone = { navController.popBackStack() })
            }
            composable(Routes.PAIRING) {
                val vm: PairingViewModel = viewModel(factory = PairingViewModel.Factory)
                val hubs by vm.hubs.collectAsState()
                val state by vm.state.collectAsState()
                PairingScreen(
                    hubs = hubs,
                    state = state,
                    onInspect = vm::inspect,
                    onPair = vm::pair,
                    onRestart = vm::restart,
                    onBack = { navController.popBackStack() },
                    onDone = {
                        navController.navigate(MainTab.Control.route) {
                            popUpTo(Routes.PAIRING) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.MANAGE_ROOMS) {
                ManageRoomsScreen(
                    rooms = rooms,
                    onBack = { navController.popBackStack() },
                    onCreate = viewModel::createRoom,
                    onRename = viewModel::renameRoom,
                    onDelete = viewModel::deleteRoom,
                )
            }
        }
    }

    if (showSelector) {
       SpaceSelectorSheet(
           rooms = rooms,
           selected = selected,
           onSelect = { viewModel.select(it); showSelector = false },
           onManage = { showSelector = false; navController.navigate(Routes.MANAGE_ROOMS)},
           onDismiss = { showSelector = false }
       )
    }

    assigning?.let { light ->
        val currentRoomId = overview.rooms
            .firstOrNull { entry -> entry.lights.any { it.id == light.id } }?.room?.id
        AssignRoomSheet(
            lightLabel = displayName(light.id, names),
            rooms = rooms,
            currentRoomId = currentRoomId,
            onAssign = { roomId ->
                val ok = viewModel.assignLight(light.id, roomId)
                error = if (ok) null else "Not connected to the broker - change not saved."
                assigning = null
            },
            onManageRooms = { assigning = null; navController.navigate(Routes.MANAGE_ROOMS) },
            onDismiss = { assigning = null },
        )
    }

    actionsFor?.let { light ->
        LightActionsSheet(
            lightLabel = displayName(light.id, names),
            showRetryWifi = light.viaBle,
            onRename = { actionsFor = null; renaming = light },
            onAssignRoom = { actionsFor = null; assigning = light },
            onRetryWifi = {
                viewModel.send(LightTarget.Device(light.id), LightCommand.RetryWifi)
                actionsFor = null },
            onDismiss = { actionsFor = null },
        )
    }

    renaming?.let { light ->
        RenameLightDialog(
            currentName = light.name!!,
            onConfirm = { newName ->
                val ok = viewModel.renameLight(light.id, newName)
                error = if (ok) null else "Not connected to the broker - change not saved."
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
}