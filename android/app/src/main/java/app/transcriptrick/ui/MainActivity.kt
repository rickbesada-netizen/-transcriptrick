package app.transcriptrick.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.transcriptrick.App
import app.transcriptrick.UpdateState
import app.transcriptrick.data.Job
import app.transcriptrick.data.Kind
import app.transcriptrick.data.Status
import app.transcriptrick.work.QueueWorker
import app.transcriptrick.yt.Link
import app.transcriptrick.yt.LinkKind
import app.transcriptrick.yt.YouTube
import kotlinx.coroutines.launch

val Ink = Color(0xFF1B1F5E)
val Green = Color(0xFF1E7A46)
val Marker = Color(0xFFFFE14D)
val Paper = Color(0xFFF4F6FB)
val Soft = Color(0xFF5B6089)
val Danger = Color(0xFFB3261E)

sealed interface Screen {
    data object Home : Screen
    data object Queue : Screen
    data object Settings : Screen
    data class Grid(val link: Link) : Screen
    data class Reader(val jobId: String) : Screen
}

class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    val current: Screen get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun root(s: Screen) { stack.clear(); stack.add(s) }
}

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<String?>(null)
    private val openQueue = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        askPermissions()
        val app = application as App
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Ink, onPrimary = Color.White, secondary = Green,
                background = Paper, surface = Color.White, surfaceVariant = Color(0xFFE7EAF5), onSurface = Ink,
                onBackground = Ink, secondaryContainer = Marker, onSecondaryContainer = Ink)) {
                Root(app, shared, openQueue)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
        if (intent.getStringExtra("open") == "queue") openQueue.value = true
    }

    private fun askPermissions() {
        val want = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (want.isNotEmpty()) registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}.launch(want.toTypedArray())
    }
}

fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** Adds jobs and starts the background queue. */
fun enqueue(app: App, jobs: List<Job>) {
    if (jobs.isEmpty()) return
    app.store.add(jobs)
    QueueWorker.kick(app)
}

@Composable
fun Root(app: App, shared: androidx.compose.runtime.MutableState<String?>, openQueue: androidx.compose.runtime.MutableState<Boolean>) {
    val nav = remember { Nav() }
    val jobs by app.store.jobs.collectAsState()
    val active = jobs.count { it.active }
    LaunchedEffect(Unit) { runCatching { app.updater.check() } }
    LaunchedEffect(openQueue.value) { if (openQueue.value) { nav.root(Screen.Queue); openQueue.value = false } }
    LaunchedEffect(shared.value) { if (shared.value != null) nav.root(Screen.Home) }
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    val top = nav.stack.first()
    val showBar = nav.stack.size == 1
    Scaffold(
        containerColor = Paper,
        bottomBar = {
            if (showBar) NavigationBar(containerColor = Color.White) {
                NavigationBarItem(selected = top == Screen.Home, onClick = { nav.root(Screen.Home) },
                    icon = { Icon(Icons.Filled.Home, null) }, label = { Text("Home") })
                NavigationBarItem(selected = top == Screen.Queue, onClick = { nav.root(Screen.Queue) },
                    icon = {
                        BadgedBox(badge = { if (active > 0) Badge { Text("$active") } }) { Icon(Icons.Filled.Download, null) }
                    }, label = { Text("Downloads & text") })
                NavigationBarItem(selected = top == Screen.Settings, onClick = { nav.root(Screen.Settings) },
                    icon = { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") })
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (val s = nav.current) {
                Screen.Home -> HomeScreen(app, nav, shared)
                Screen.Queue -> QueueScreen(app, nav)
                Screen.Settings -> SettingsScreen(app)
                is Screen.Grid -> GridScreen(app, nav, s.link)
                is Screen.Reader -> ReaderScreen(app, nav, s.jobId)
            }
        }
    }
}

@Composable
fun Logo() {
    Text(buildAnnotatedString {
        withStyle(SpanStyle(background = Marker, fontWeight = FontWeight.Black)) { append("Transcriptrick") }
    }, fontSize = 26.sp, color = Ink)
}

@Composable
fun FormatPicker(app: App) {
    val format by app.settings.format.collectAsState()
    val quality by app.settings.quality.collectAsState()
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
            SegmentedButton(selected = format == "mp4", onClick = { app.settings.setFormat("mp4") },
                shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Video MP4") }
            SegmentedButton(selected = format == "m4a", onClick = { app.settings.setFormat("m4a") },
                shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Audio M4A") }
        }
        if (format == "mp4") Box {
            OutlinedButton(onClick = { open = true }) { Text("${quality}p") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                listOf(1080, 720, 480, 360).forEach { q ->
                    DropdownMenuItem(text = { Text("${q}p") }, onClick = { app.settings.setQuality(q); open = false })
                }
            }
        }
    }
}

@Composable
fun ModeButtons(
    downloadLabel: String, transcribeLabel: String, enabled: Boolean, busy: Boolean,
    onDownload: () -> Unit, onTranscribe: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = onTranscribe, enabled = enabled && !busy, modifier = Modifier.weight(1f).height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ink)) {
            Icon(Icons.Filled.Description, null); Spacer(Modifier.width(6.dp)); Text(transcribeLabel, fontWeight = FontWeight.Bold)
        }
        Button(onClick = onDownload, enabled = enabled && !busy, modifier = Modifier.weight(1f).height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Green)) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            else Icon(Icons.Filled.Download, null)
            Spacer(Modifier.width(6.dp)); Text(downloadLabel, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun UpdateBanner(app: App) {
    val st by app.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val (text, action) = when (val s = st) {
        is UpdateState.Available -> "Version ${s.info.versionName} is out." to ("Update" to { scope.launch { app.updater.downloadAndInstall(s.info) }; Unit })
        is UpdateState.Downloading -> "Downloading the update, ${(s.progress * 100).toInt()}%" to null
        is UpdateState.ReadyToInstall -> "The update is ready." to ("Install" to { app.updater.install(s.file) })
        is UpdateState.Failed -> (s.message) to (s.info?.let { i -> "Try again" to { scope.launch { app.updater.downloadAndInstall(i) }; Unit } })
        UpdateState.Idle -> return
    }
    Surface(color = Marker, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold)
            action?.let { (label, go) -> Button(onClick = go, colors = ButtonDefaults.buttonColors(containerColor = Ink)) { Text(label) } }
        }
    }
}

@Composable
fun HomeScreen(app: App, nav: Nav, shared: androidx.compose.runtime.MutableState<String?>) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val jobs by app.store.jobs.collectAsState()
    val format by app.settings.format.collectAsState()
    val mode by app.settings.lastMode.collectAsState()

    LaunchedEffect(shared.value) {
        shared.value?.let { text = it; shared.value = null; error = null }
    }

    fun go(download: Boolean) {
        error = null
        app.settings.setMode(if (download) "download" else "transcribe")
        val link = YouTube.classify(text)
        if (link == null) { error = "That isn't a YouTube video, channel or playlist link."; return }
        if (link.kind != LinkKind.VIDEO) { nav.push(Screen.Grid(link)); return }
        busy = true
        scope.launch {
            try {
                val v = YouTube.video(link.url)
                enqueue(app, listOf(Job(kind = if (download) Kind.DOWNLOAD else Kind.TRANSCRIPT, url = v.url, title = v.title,
                    thumbnail = v.thumbnail, durationSec = v.durationSec, format = app.settings.format.value,
                    quality = app.settings.quality.value)))
                toast(context, if (download) "Downloading “${v.title}”" else "Getting the words of “${v.title}”")
                text = ""
                nav.root(Screen.Queue)
            } catch (e: Exception) {
                error = e.message ?: "That link couldn't be read."
            } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Logo()
        UpdateBanner(app)
        Text("Paste a YouTube video, channel or playlist link, or share one to Transcriptrick from the YouTube app.", color = Soft)
        OutlinedTextField(
            value = text, onValueChange = { text = it; error = null },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("youtube.com/@channel or a video link") },
            trailingIcon = {
                IconButton(onClick = { clipboard.getText()?.text?.let { text = it; error = null } }) { Icon(Icons.Filled.ContentPaste, "Paste") }
            },
            isError = error != null,
            supportingText = { error?.let { Text(it, color = Danger) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go(mode == "download") }),
        )
        FormatPicker(app)
        ModeButtons(
            downloadLabel = if (format == "m4a") "Download audio" else "Download MP4",
            transcribeLabel = "Transcribe", enabled = text.isNotBlank(), busy = busy,
            onDownload = { go(true) }, onTranscribe = { go(false) },
        )
        Text("Download saves the video to your phone. Transcribe gets the words as text from YouTube's captions" +
            (if (app.settings.english.value) ", translated into English." else "."), color = Soft, fontSize = 13.sp)

        val recent = jobs.sortedByDescending { it.created }.take(6)
        if (recent.isNotEmpty()) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Recent", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { nav.root(Screen.Queue) }) { Text("See all") }
            }
            recent.forEach { j -> JobRow(app, nav, j, compact = true) }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("How it works", fontWeight = FontWeight.Bold)
                    Text("• A channel link opens all its videos as a grid. Tap to tick, long-press to tick everything up to there.")
                    Text("• Videos and audio go to Downloads/Transcriptrick, in a folder named after the channel.")
                    Text("• Transcripts appear under Downloads & text, and as .txt files in Downloads/Transcriptrick/Transcripts.")
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(app: App) {
    val st by app.updater.state.collectAsState()
    val english by app.settings.english.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var checking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Settings", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Downloads", fontWeight = FontWeight.Bold)
                FormatPicker(app)
                Text("MP4 is H.264 video with AAC sound, up to 1080p, and plays on everything. Audio is saved as M4A " +
                    "(the same sound YouTube sends, with no quality lost); it plays like an MP3 on phones and computers.",
                    color = Soft, fontSize = 13.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Transcripts", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Translate into English", Modifier.weight(1f))
                    Switch(checked = english, onCheckedChange = { app.settings.setEnglish(it) })
                }
                Text("Videos in Arabic or other languages come out in English, using YouTube's own caption translation. " +
                    "Turn this off to keep the original language. On a phone, transcripts come from YouTube's captions; " +
                    "for a video with none, use the Windows app, which listens to the audio.", color = Soft, fontSize = 13.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Updates", fontWeight = FontWeight.Bold)
                Text("You have version ${app.updater.currentVersion}. The app checks for new versions when it opens.", color = Soft)
                UpdateBanner(app)
                if (st == UpdateState.Idle) OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    scope.launch {
                        val found = runCatching { app.updater.check(force = true) }
                        checking = false
                        found.exceptionOrNull()?.let { toast(context, it.message ?: "Couldn't check for updates") }
                            ?: if (found.getOrNull() == null) toast(context, "You have the latest version.") else Unit
                    }
                }) { Text(if (checking) "Checking…" else "Check for updates") }
            }
        }
    }
}

@Composable
fun Progress(job: Job) {
    if (job.status == Status.WORKING) {
        if (job.progress > 0f) LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}

fun statusLine(j: Job): String = when (j.status) {
    Status.QUEUED -> "Waiting"
    Status.WORKING -> j.message.ifBlank { "Working" }
    Status.DONE -> if (j.kind == Kind.DOWNLOAD) j.message.ifBlank { "Saved" } else "Transcript ready, ${j.message}"
    Status.FAILED -> j.message.ifBlank { "Didn't work" }
    Status.STOPPED -> "Stopped"
}

@Composable
fun Tag(text: String, bg: Color, fg: Color = Color.White) {
    Box(Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

val noPad = PaddingValues(0.dp)
