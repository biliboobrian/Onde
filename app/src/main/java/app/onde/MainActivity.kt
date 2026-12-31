package app.onde

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.onde.data.AutoBackup
import app.onde.playback.ImportWorker
import app.onde.ui.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as OndeApp
    /** Faux après une rotation ou un retour dans l'app. */
    private var launching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.player.connect()
        launching = savedInstanceState == null
        if (launching) {
            receiveShare(intent)
            receiveSearch(intent)
            app.scope.launch { ImportWorker.resume(app) }
            app.scope.launch { app.autoBackup.runIfDue() }
        }
        setContent {
            CompositionLocalProvider(LocalApp provides app) {
                val dark = isDark()
                LaunchedEffect(dark) {
                    val style = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                    enableEdgeToEdge(style, style)
                }
                App()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
        receiveSearch(intent)
    }

    /** Loupe du widget. */
    private fun receiveSearch(intent: Intent) {
        if (intent.action == SEARCH && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) app.searchRequest.value = true
    }

    /** « Partager » une playlist depuis une autre app ouvre la fenêtre d'import. */
    private fun receiveShare(intent: Intent) {
        // Rouvrir l'app depuis les apps récentes redonne l'ancien partage.
        if (intent.action != Intent.ACTION_SEND || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        app.importRequest.value = Regex("https?://\\S+").find(text)?.value ?: text
    }

    override fun onStart() {
        super.onStart()
        app.updater.checkOnOpen(launching)
        launching = false
    }

    override fun onDestroy() {
        if (isFinishing) app.player.disconnect()
        super.onDestroy()
    }

    companion object { const val SEARCH = "app.onde.SEARCH" }
}

private enum class Root(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Accueil", Icons.Rounded.Home),
    Search("search", "Recherche", Icons.Rounded.Search),
    Library("library", "Bibliothèque", Icons.Rounded.Bookmark),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val app = LocalApp.current
    val player by app.player.state.collectAsStateWithLifecycle()
    val coverColors by app.settings.coverColors.flow.collectAsStateWithLifecycle()
    val seed = rememberCoverSeed(player.track?.cover)
    val sheets = remember { Sheets() }
    val context = LocalContext.current
    val tv = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
    val snackbar = remember { SnackbarHostState() }
    val backupFailed by app.settings.backupFailed.flow.collectAsStateWithLifecycle()
    LaunchedEffect(backupFailed) { if (backupFailed) snackbar.showSnackbar(AutoBackup.FAILED, withDismissAction = true, duration = SnackbarDuration.Long) }
    LaunchedEffect(Unit) { app.messages.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }

    if (Build.VERSION.SDK_INT >= 33) {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    CompositionLocalProvider(LocalSheets provides sheets) {
        OndeTheme(if (coverColors) seed else DefaultSeed) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val layout = Layout.of(maxWidth, maxHeight, tv, player.track != null)
                    val nav = rememberNavController()
                    val progress = remember { Animatable(0f) }
                    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val barHeight = (if (layout.rail) 0.dp else 64.dp) + inset
                    // Le lecteur fixe remplace celui qui se déploie.
                    LaunchedEffect(layout.panel) { if (layout.panel) progress.snapTo(0f) }

                    val scope = rememberCoroutineScope()
                    var car by rememberSaveable { mutableStateOf(false) }
                    sheets.openArtist = { name ->
                        scope.launch { progress.animateTo(0f) }
                        nav.navigate("artist/${Uri.encode(name)}") { launchSingleTop = true }
                    }
                    sheets.openPlayer = { if (!layout.panel) scope.launch { progress.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) } }
                    val route = nav.currentBackStackEntryAsState().value?.destination?.route
                    var root by remember { mutableStateOf(Root.Home) }
                    LaunchedEffect(route) { Root.entries.find { it.route == route }?.let { root = it } }

                    CompositionLocalProvider(LocalLayout provides layout, LocalRippleConfiguration provides if (tv) TvRipple else LocalRippleConfiguration.current) {
                        // Les bords d'une télévision peuvent être rognés.
                        Row(Modifier.fillMaxSize().padding(horizontal = if (tv) 24.dp else 0.dp, vertical = if (tv) 12.dp else 0.dp)) {
                            // Trois groupes pour la télécommande : gauche et droite passent de l'un à l'autre, où que soit leur contenu.
                            if (layout.rail) NavigationRail(Modifier.focusGroup(), containerColor = Color.Transparent) {
                                Spacer(Modifier.weight(1f))
                                Root.entries.forEach { r ->
                                    NavigationRailItem(root == r, { nav.navigateRoot(r) }, { Icon(r.icon, r.label) }, Modifier.padding(vertical = 8.dp))
                                }
                                Spacer(Modifier.weight(1f))
                            }
                            Box(Modifier.weight(1f).fillMaxHeight().focusGroup()) {
                                NavHost(nav, Root.Home.route, enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
                                    val openPlaylist = { id: Long -> nav.navigate("playlist/$id") }
                                    composable(Root.Home.route) { HomeScreen({ nav.navigate("settings") }, { car = true }, openPlaylist) { nav.navigateRoot(Root.Library) } }
                                    composable(Root.Search.route) { SearchScreen({ nav.navigate("remote/${Uri.encode(it)}") }) }
                                    composable(Root.Library.route) { LibraryScreen(openPlaylist) }
                                    composable("artist/{name}") { entry ->
                                        ArtistScreen(entry.arguments!!.getString("name")!!, { nav.popBackStack() }, sheets.openArtist) { nav.navigate("remote/${Uri.encode(it)}") }
                                    }
                                    composable("settings") { SettingsScreen { nav.popBackStack() } }
                                    composable("playlist/{id}") { PlaylistScreen(it.arguments!!.getString("id")!!.toLong()) { nav.popBackStack() } }
                                    composable("remote/{url}") { entry ->
                                        RemotePlaylistScreen(entry.arguments!!.getString("url")!!, { nav.popBackStack() }) { id ->
                                            nav.popBackStack(); openPlaylist(id)
                                        }
                                    }
                                }

                                // Après NavHost, qui installe le graphe de navigation.
                                val search by app.searchRequest.collectAsStateWithLifecycle()
                                LaunchedEffect(search) {
                                    if (!search) return@LaunchedEffect
                                    app.searchRequest.value = false
                                    car = false
                                    nav.navigateRoot(Root.Search)
                                    scope.launch { progress.animateTo(0f) }
                                }

                                // Garde l'heure et la batterie lisibles quand le contenu défile dessous.
                                val tint = MaterialTheme.colorScheme.background
                                Spacer(
                                    Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                                        .background(Brush.verticalGradient(0.6f to tint.copy(alpha = 0.85f), 1f to Color.Transparent))
                                )

                                if (!layout.rail) NavigationBar(
                                    Modifier.align(Alignment.BottomCenter).height(barHeight).graphicsLayer { translationY = size.height * progress.value },
                                ) {
                                    Root.entries.forEach { r ->
                                        NavigationBarItem(root == r, { nav.navigateRoot(r) }, { Icon(r.icon, r.label) })
                                    }
                                }

                                if (!layout.panel) OndeTheme(seed) { PlayerSheet(progress, barHeight) }
                                // En haut quand le lecteur est ouvert, pour ne pas masquer ses commandes.
                                val expanded by remember { derivedStateOf { progress.value > 0.5f } }
                                SnackbarHost(
                                    snackbar,
                                    if (expanded) Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp)
                                    else Modifier.align(Alignment.BottomCenter).padding(bottom = BottomSpace - 8.dp),
                                )
                            }
                            if (layout.panel && player.track != null) OndeTheme(seed) { PlayerPanel(Modifier.width(Layout.Panel).fillMaxHeight().focusGroup()) }
                        }
                        // Par-dessus tout le reste, aux couleurs de la pochette comme le lecteur.
                        if (car) OndeTheme(seed) { CarScreen { car = false } }
                        SheetHost(sheets)
                        ImportDialog { id ->
                            scope.launch { progress.animateTo(0f) }
                            nav.navigate("playlist/$id")
                        }
                        UpdateDialog()
                    }
                }
            }
        }
    }
}

private fun androidx.navigation.NavController.navigateRoot(root: Root) {
    // Retoucher l'onglet actif depuis un sous-écran y ramène.
    if (popBackStack(root.route, inclusive = false)) return
    navigate(root.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
