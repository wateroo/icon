package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.navigation.AppDetailRoute
import com.example.ui.navigation.AppsRoute
import com.example.ui.navigation.IconPackRoute
import com.example.ui.navigation.MyPackRoute
import com.example.ui.navigation.StudioRoute
import com.example.ui.navigation.WorkbenchRoute
import com.example.ui.screens.AppIconDetailScreen
import com.example.ui.screens.AppsAndLibraryScreen
import com.example.ui.screens.IconPackManagerScreen
import com.example.ui.screens.MyPackExportScreen
import com.example.ui.screens.StudioRulesScreen
import com.example.ui.screens.WorkbenchScreen
import com.example.ui.theme.CraftIconTheme
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.AppDetailViewModel
import com.example.ui.viewmodel.AppsAndVaultViewModel
import com.example.ui.viewmodel.IconPackManagerViewModel
import com.example.ui.viewmodel.MyPackExportViewModel
import com.example.ui.viewmodel.StudioViewModel
import com.example.ui.viewmodel.WorkbenchViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val incomingEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    val appContainer = (application as CraftIconApp).container
    handleIncomingShareIntent(intent, appContainer)

    setContent {
      val prefs by appContainer.settingsDataStore.preferencesFlow
        .collectAsStateWithLifecycle(initialValue = com.example.data.local.prefs.StudioPreferences())

      val darkTheme = when (prefs.themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
      }

      CraftIconTheme(darkTheme = darkTheme) {
        CraftStudioRoot(
          container = appContainer,
          incomingEvents = incomingEvents.asSharedFlow(),
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    val appContainer = (application as CraftIconApp).container
    handleIncomingShareIntent(intent, appContainer)
  }

  private fun handleIncomingShareIntent(intent: Intent?, container: AppContainer) {
    if (intent?.action != Intent.ACTION_SEND) return
    val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
      @Suppress("DEPRECATION")
      intent.getParcelableExtra(Intent.EXTRA_STREAM)
    }
    if (streamUri == null) return

    val mime = intent.type?.lowercase().orEmpty()
    val pathHint = (contentResolver.getType(streamUri)?.lowercase().orEmpty()) + " " +
      (streamUri.lastPathSegment?.lowercase().orEmpty())
    val looksLikeVector = mime.contains("svg") ||
      mime.contains("xml") ||
      pathHint.contains("svg") ||
      pathHint.endsWith(".xml")
    val looksLikeRaster = mime.startsWith("image/") ||
      pathHint.contains("image/") ||
      pathHint.endsWith(".png") ||
      pathHint.endsWith(".webp") ||
      pathHint.endsWith(".jpg") ||
      pathHint.endsWith(".jpeg")

    lifecycleScope.launch {
      if (looksLikeVector) {
        container.repository.importVectorFromUri(streamUri)
          .onSuccess { item ->
            incomingEvents.emit("已接收分享矢量「${item.name}」并加入图标库")
          }
          .onFailure { err ->
            if (looksLikeRaster) {
              container.repository.importSharedImageUri(streamUri)
                .onSuccess { name -> incomingEvents.emit("已接收分享图片「$name」并加入图标库") }
                .onFailure { incomingEvents.emit("导入分享图标失败：${err.message ?: "格式不支持"}") }
            } else {
              incomingEvents.emit("导入分享矢量失败：${err.message ?: "格式不支持"}")
            }
          }
      } else if (looksLikeRaster) {
        container.repository.importSharedImageUri(streamUri)
          .onSuccess { name ->
            incomingEvents.emit("已接收分享图片「$name」并加入图标库")
          }
          .onFailure { err ->
            incomingEvents.emit("导入分享图片失败：${err.message ?: "无法解码"}")
          }
      }
    }
  }
}

@Composable
private fun CraftStudioRoot(
  container: AppContainer,
  incomingEvents: SharedFlow<String>,
) {
  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val destination = navBackStackEntry?.destination
  val snackbarHostState = remember { SnackbarHostState() }
  val lifecycleOwner = LocalLifecycleOwner.current
  val rootScope = rememberCoroutineScope()

  val appsViewModel: AppsAndVaultViewModel = viewModel(
    factory = AppsAndVaultViewModel.Factory(container.repository),
  )
  val iconPackViewModel: IconPackManagerViewModel = viewModel(
    factory = IconPackManagerViewModel.Factory(container.repository),
  )
  val studioViewModel: StudioViewModel = viewModel(
    factory = StudioViewModel.Factory(container.repository),
  )
  val exportViewModel: MyPackExportViewModel = viewModel(
    factory = MyPackExportViewModel.Factory(container.repository),
  )

  LaunchedEffect(Unit) {
    launch { appsViewModel.events.collect { snackbarHostState.showSnackbar(it) } }
    launch { iconPackViewModel.events.collect { snackbarHostState.showSnackbar(it) } }
    launch { studioViewModel.events.collect { snackbarHostState.showSnackbar(it) } }
    launch { exportViewModel.events.collect { snackbarHostState.showSnackbar(it) } }
    launch { incomingEvents.collect { snackbarHostState.showSnackbar(it) } }
  }

  var hasResumedOnce by remember { mutableStateOf(false) }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        if (!hasResumedOnce) {
          hasResumedOnce = true
        } else {
          rootScope.launch {
            val changed = container.repository.syncNewOrRemovedAppsIfNeeded()
            if (changed > 0) {
              snackbarHostState.showSnackbar("检测到应用增删变化，已轻量同步 $changed 项")
            }
          }
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  val isTopTab = destination?.hasRoute<AppsRoute>() == true ||
    destination?.hasRoute<IconPackRoute>() == true ||
    destination?.hasRoute<StudioRoute>() == true ||
    destination?.hasRoute<MyPackRoute>() == true ||
    destination == null

  val palette = LocalCraftPalette.current

  Scaffold(
    containerColor = palette.canvasBackground,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    bottomBar = {
      if (isTopTab) {
        androidx.compose.foundation.layout.Column {
          HorizontalDivider(thickness = 0.7.dp, color = palette.hairline)
          NavigationBar(
            containerColor = palette.cardSurface,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets.navigationBars,
          ) {
            val appsSelected = destination?.hasRoute<AppsRoute>() != false &&
              destination?.hasRoute<IconPackRoute>() != true &&
              destination?.hasRoute<StudioRoute>() != true &&
              destination?.hasRoute<MyPackRoute>() != true
            val iconPackSelected = destination?.hasRoute<IconPackRoute>() == true
            val studioSelected = destination?.hasRoute<StudioRoute>() == true
            val myPackSelected = destination?.hasRoute<MyPackRoute>() == true

            NavigationBarItem(
              selected = appsSelected,
              onClick = {
                navController.navigate(AppsRoute) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (appsSelected) Icons.Rounded.Apps else Icons.Outlined.Apps,
                  contentDescription = "应用",
                )
              },
              label = { Text("应用") },
              colors = NavigationBarItemDefaults.colors(
                selectedIconColor = palette.accent,
                selectedTextColor = palette.accent,
                indicatorColor = Color.Transparent,
                unselectedIconColor = palette.textTertiary,
                unselectedTextColor = palette.textTertiary,
              ),
              modifier = Modifier.testTag("nav_apps"),
            )

            NavigationBarItem(
              selected = iconPackSelected,
              onClick = {
                navController.navigate(IconPackRoute) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (iconPackSelected) Icons.Rounded.FolderZip else Icons.Outlined.FolderZip,
                  contentDescription = "图标包",
                )
              },
              label = { Text("图标包") },
              colors = NavigationBarItemDefaults.colors(
                selectedIconColor = palette.accent,
                selectedTextColor = palette.accent,
                indicatorColor = Color.Transparent,
                unselectedIconColor = palette.textTertiary,
                unselectedTextColor = palette.textTertiary,
              ),
              modifier = Modifier.testTag("nav_icon_pack"),
            )

            NavigationBarItem(
              selected = studioSelected,
              onClick = {
                navController.navigate(StudioRoute) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (studioSelected) Icons.Rounded.AutoFixHigh else Icons.Outlined.AutoFixHigh,
                  contentDescription = "工坊",
                )
              },
              label = { Text("工坊") },
              colors = NavigationBarItemDefaults.colors(
                selectedIconColor = palette.accent,
                selectedTextColor = palette.accent,
                indicatorColor = Color.Transparent,
                unselectedIconColor = palette.textTertiary,
                unselectedTextColor = palette.textTertiary,
              ),
              modifier = Modifier.testTag("nav_studio"),
            )

            NavigationBarItem(
              selected = myPackSelected,
              onClick = {
                navController.navigate(MyPackRoute) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (myPackSelected) Icons.Rounded.Inventory2 else Icons.Outlined.Inventory2,
                  contentDescription = "我的",
                )
              },
              label = { Text("我的") },
              colors = NavigationBarItemDefaults.colors(
                selectedIconColor = palette.accent,
                selectedTextColor = palette.accent,
                indicatorColor = Color.Transparent,
                unselectedIconColor = palette.textTertiary,
                unselectedTextColor = palette.textTertiary,
              ),
              modifier = Modifier.testTag("nav_my_pack"),
            )
          }
        }
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      NavHost(
        navController = navController,
        startDestination = AppsRoute,
      ) {
        composable<AppsRoute> {
          val state by appsViewModel.uiState.collectAsStateWithLifecycle()
          AppsAndLibraryScreen(
            uiState = state,
            viewModel = appsViewModel,
            repository = container.repository,
            onOpenAppDetail = { pkg -> navController.navigate(AppDetailRoute(pkg)) },
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
          )
        }

        composable<IconPackRoute> {
          val state by iconPackViewModel.uiState.collectAsStateWithLifecycle()
          IconPackManagerScreen(
            uiState = state,
            viewModel = iconPackViewModel,
            repository = container.repository,
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
          )
        }

        composable<StudioRoute> {
          val state by studioViewModel.uiState.collectAsStateWithLifecycle()
          StudioRulesScreen(
            uiState = state,
            viewModel = studioViewModel,
            repository = container.repository,
            onOpenAppDetail = { pkg -> navController.navigate(AppDetailRoute(pkg)) },
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
          )
        }

        composable<MyPackRoute> {
          val state by exportViewModel.uiState.collectAsStateWithLifecycle()
          MyPackExportScreen(
            uiState = state,
            viewModel = exportViewModel,
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
          )
        }

        composable<AppDetailRoute> { entry ->
          val args = entry.toRoute<AppDetailRoute>()
          val vm: AppDetailViewModel = viewModel(
            key = "detail_${args.packageName}",
            factory = AppDetailViewModel.Factory(args.packageName, container.repository),
          )
          val state by vm.uiState.collectAsStateWithLifecycle()
          AppIconDetailScreen(
            uiState = state,
            viewModel = vm,
            repository = container.repository,
            onBack = { navController.popBackStack() },
            onOpenWorkbench = { pkg -> navController.navigate(WorkbenchRoute(pkg)) },
          )
        }

        composable<WorkbenchRoute> { entry ->
          val args = entry.toRoute<WorkbenchRoute>()
          val vm: WorkbenchViewModel = viewModel(
            key = "wb_${args.packageName}",
            factory = WorkbenchViewModel.Factory(args.packageName, container.repository),
          )
          val state by vm.uiState.collectAsStateWithLifecycle()
          WorkbenchScreen(
            uiState = state,
            viewModel = vm,
            repository = container.repository,
            onBack = { navController.popBackStack() },
          )
        }
      }
    }
  }
}

