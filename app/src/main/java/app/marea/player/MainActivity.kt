package app.marea.player

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel

private val audioPermission =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent { MareaTheme { MareaRoot({ Lang.choose(this, it) }) } }
    }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Lang.wrap(newBase))
}

/** Permesso di leggere la musica del telefono: facoltativo. */
class PhoneAccess(val granted: Boolean, val denied: Boolean, val request: () -> Unit)

@Composable
private fun MareaRoot(onLanguage: (String) -> Unit, vm: MareaViewModel = viewModel()) {
    val context = LocalContext.current
    fun allowed() =
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(allowed()) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
        vm.refresh(ok)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        granted = allowed()
        vm.refresh(granted)
    }
    val access = PhoneAccess(granted, denied) {
        if (denied) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
            )
        } else {
            ask.launch(audioPermission)
        }
    }
    var welcomed by remember { mutableStateOf(Lang.welcomed(context)) }
    if (welcomed && !vm.infoOpen) {
        MainShell(vm, access)
    } else {
        BackHandler(enabled = welcomed) { vm.infoOpen = false }
        WelcomeScreen(vm, welcomed, onLanguage) {
            Lang.setWelcomed(context)
            welcomed = true
            vm.infoOpen = false
        }
    }
}

@Composable
fun AskPhoneAccess(access: PhoneAccess) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (access.denied) tr(R.string.welcome_denied) else tr(R.string.welcome_body),
            color = Mist, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = access.request, modifier = Modifier.height(52.dp)) {
            Text(if (access.denied) tr(R.string.open_settings) else tr(R.string.allow_access))
        }
    }
}

@Composable
private fun MainShell(vm: MareaViewModel, access: PhoneAccess) {
    val snackbar = remember { SnackbarHostState() }
    val message = vm.message
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            vm.message = null
        }
    }
    var menuFor by remember { mutableStateOf<MenuTarget?>(null) }

    BackHandler(enabled = !vm.playerOpen && (vm.detail != null || vm.tab != Tab.NOW)) {
        if (vm.detail != null) vm.detail = null else vm.tab = Tab.NOW
    }

    val linked = vm.linked
    val video = vm.video
    val colors = rememberArtColors(video?.song?.asPlaying() ?: linked?.asPlaying() ?: vm.player.trackId?.let { vm.byId[it] }?.asPlaying())
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val full = maxHeight
        Box(
            Modifier.fillMaxWidth().height(340.dp)
                .background(Brush.verticalGradient(listOf(colors.first.copy(alpha = 0.55f), Color.Transparent)))
        )
        // Il margine della tastiera si applica qui, una volta sola, e le barre si nascondono mentre scrivi.
        val typing = WindowInsets.isImeVisible
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.weight(1f).statusBarsPadding()) {
                val onMenu: (MenuTarget) -> Unit = { menuFor = it }
                Crossfade(vm.detail to vm.tab, animationSpec = tween(260), label = "schermata") { (detail, tab) ->
                    when {
                        detail != null -> DetailScreen(vm, detail, onMenu)
                        tab == Tab.NOW -> NowScreen(vm, onMenu)
                        tab == Tab.SEARCH -> SearchScreen(vm, onMenu)
                        else -> CollectionScreen(vm, access, onMenu)
                    }
                }
            }
            vm.starting?.let {
                Text(
                    tr(R.string.link_starting, it), Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    color = Amber, fontSize = 13.sp, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            val web = vm.web
            if (video != null) VideoDock(vm, video, colors, full) else if (web != null) WebDock(vm, web)
            val covered = video != null && (vm.videoLarge || LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp })
            if (!typing && !covered) {
                if (web != null || video != null) Unit
                else if (linked != null) LinkedMiniPlayer(vm, linked, colors)
                else MiniPlayer(vm, colors)
                BottomBar(vm)
            }
        }
        AnimatedVisibility(
            visible = vm.playerOpen && (vm.linked != null || vm.player.trackId != null),
            enter = slideInVertically(spring(dampingRatio = 0.88f, stiffness = 320f)) { it },
            exit = slideOutVertically(tween(280)) { it }
        ) {
            Box(Modifier.fillMaxSize()) {
                if (linked != null) LinkedPlayerScreen(vm, linked, colors) else PlayerScreen(vm, colors) { menuFor = it }
            }
        }
        SnackbarHost(
            snackbar,
            // Il video non va mai coperto: con il video aperto gli avvisi stanno in alto.
            if (video != null) Modifier.align(Alignment.TopCenter).statusBarsPadding()
            else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp)
        )
    }

    vm.unanswered?.let { (app, song) ->
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { vm.unanswered = null },
            title = { Text(tr(R.string.link_failed, app.name)) },
            text = { Text(tr(R.string.link_failed_body, app.name)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.unanswered = null
                    Linked.openAndReturn(context.applicationContext, app, song)
                }) { Text(tr(R.string.link_open, app.name)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.unanswered = null
                    Linked.preferKorda(context)
                    vm.playVideo(listOf(song), 0)
                }) { Text(tr(R.string.listen_in)) }
            }
        )
    }

    menuFor?.let { target -> TrackMenu(vm, target) { menuFor = null } }
}

@Composable
private fun BottomBar(vm: MareaViewModel) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().height(60.dp)) {
        BarItem(vm, Tab.NOW, R.drawable.ic_wave, tr(R.string.tab_now))
        BarItem(vm, Tab.SEARCH, R.drawable.ic_search, tr(R.string.tab_search))
        BarItem(vm, Tab.COLLECTION, R.drawable.ic_library, tr(R.string.tab_collection))
    }
}

@Composable
private fun RowScope.BarItem(vm: MareaViewModel, tab: Tab, icon: Int, label: String) {
    val selected = vm.tab == tab
    val color = if (selected) Amber else Mist
    Column(
        Modifier.weight(1f).fillMaxHeight().selectable(selected, role = Role.Tab) {
            if (selected && tab == Tab.SEARCH) vm.genre = null
            vm.tab = tab
            vm.detail = null
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = color)
        Spacer(Modifier.height(4.dp))
        Text(label, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
}
