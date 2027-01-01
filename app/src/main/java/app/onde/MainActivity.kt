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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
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
        app.account.sync()
        launching = false
    }

    override fun onDestroy() {
        if (isFinishing) app.player.disconnect()
        super.onDestroy()
    }
}

private enum class Root(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Accueil", OndeIcons.home),
    Search("search", "Recherche", OndeIcons.search),
    Library("library", "Bibliothèque", OndeIcons.library),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val app = LocalApp.current
    val player by app.player.state.collectAsStateWithLifecycle()
    val coverColors by app.settings.coverColors.flow.collectAsStateWithLifecycle()
    val seed = rememberCoverSeed(player.track?.cover)
    // Sans « Couleurs de la pochette », tout garde la teinte du site.
    val hue = if (coverColors) seed else DefaultSeed
    val liked by remember { app.library.liked() }.collectAsStateWithLifecycle(emptyList())
    val likedSet = remember(liked) { liked.mapTo(HashSet()) { it.id } }
    val sheets = remember { Sheets() }
    val context = LocalContext.current
    val tv = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
    val snackbar = remember { SnackbarHostState() }
    val backupFailed by app.settings.backupFailed.flow.collectAsStateWithLifecycle()
    LaunchedEffect(backupFailed) { if (backupFailed) snackbar.showSnackbar(AutoBackup.FAILED, withDismissAction = true, duration = SnackbarDuration.Long) }
    LaunchedEffect(Unit) { app.messages.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }

    if (Build.VERSION.SDK_INT >= 33) {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) app.errors.reportOnce("autorisation", "Notifications refusées", "Sans elles, pas de commandes de lecture dans le volet ni d'avancement des téléchargements")
        }
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    CompositionLocalProvider(LocalSheets provides sheets, LocalLiked provides likedSet) {
        OndeTheme(hue) {
            Surface(Modifier.fillMaxSize(), color = Onde.bg, contentColor = Onde.text) {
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
                            if (layout.rail) Column(
                                Modifier.width(88.dp).fillMaxHeight().focusGroup(), Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                            ) { Root.entries.forEach { r -> NavItem(r, root == r, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { nav.navigateRoot(r) } } }
                            Box(Modifier.weight(1f).fillMaxHeight().focusGroup()) {
                                NavHost(nav, Root.Home.route, enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
                                    val openPlaylist = { id: Long -> nav.navigate("playlist/$id") }
                                    composable(Root.Home.route) { HomeScreen({ nav.navigate("settings") }, { car = true }, openPlaylist, { nav.navigateRoot(Root.Search) }, { nav.navigate("stations") }) { nav.navigateRoot(Root.Library) } }
                                    composable("stations") { StationsScreen { nav.popBackStack() } }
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

                                // Comme sur le site, rien ne défile sous l'heure et la batterie.
                                val tint = Onde.bg
                                Spacer(
                                    Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                                        .background(tint)
                                )

                                if (!layout.rail) Row(
                                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(barHeight).graphicsLayer { translationY = size.height * progress.value }
                                        .background(Onde.surface).padding(bottom = inset),
                                ) { Root.entries.forEach { r -> NavItem(r, root == r, Modifier.weight(1f).fillMaxHeight()) { nav.navigateRoot(r) } } }

                                if (!layout.panel) OndeTheme(hue) { PlayerSheet(progress, barHeight) }
                                // En haut quand le lecteur est ouvert, pour ne pas masquer ses commandes.
                                val expanded by remember { derivedStateOf { progress.value > 0.5f } }
                                SnackbarHost(
                                    snackbar,
                                    if (expanded) Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp)
                                    else Modifier.align(Alignment.BottomCenter).padding(bottom = BottomSpace - 8.dp),
                                ) { Toast(it.visuals.message) }
                            }
                            if (layout.panel && player.track != null) OndeTheme(hue) { PlayerPanel(Modifier.width(Layout.Panel).fillMaxHeight().focusGroup()) }
                        }
                        // Par-dessus tout le reste, aux couleurs de la pochette comme le lecteur.
                        if (car) OndeTheme(hue) { CarScreen { car = false } }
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

/** Onglet : l'icône dans une pilule, teintée quand il est choisi, et son nom dessous. */
@Composable
private fun NavItem(root: Root, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (on) Onde.primary else Onde.muted
    Column(
        modifier.selectable(on, role = Role.Tab, onClick = onClick), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.background(if (on) Onde.container else Color.Transparent, RoundedCornerShape(16.dp)).padding(horizontal = 20.dp, vertical = 4.dp)) {
            Icon(root.icon, null, tint = color)
        }
        Text(root.label, color = color, fontSize = 12.sp, lineHeight = 16.8.sp)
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
