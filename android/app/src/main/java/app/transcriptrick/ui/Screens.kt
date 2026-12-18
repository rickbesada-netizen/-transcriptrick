package app.transcriptrick.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.transcriptrick.App
import app.transcriptrick.data.Job
import app.transcriptrick.data.Kind
import app.transcriptrick.data.Status
import app.transcriptrick.yt.Link
import app.transcriptrick.yt.LinkKind
import app.transcriptrick.yt.Lister
import app.transcriptrick.yt.Tab as YtTab
import app.transcriptrick.yt.VideoItem
import app.transcriptrick.yt.YouTube
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.io.File

private fun views(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000 -> "%.1fM views".format(n / 1e6).replace(".0M", "M")
    n >= 1_000 -> "%.1fK views".format(n / 1e3).replace(".0K", "K")
    else -> "$n views"
}

@Composable
private fun BackRow(nav: Nav, title: String, extra: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
        IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        extra()
    }
}

// ---------------------------------------------------------------------------------------- grid

/** A whole channel or playlist as thumbnails: tick the videos you want, then download or transcribe them. */
@Composable
fun GridScreen(app: App, nav: Nav, link: Link) {
    val context = LocalContext.current
    var tab by remember(link) { mutableStateOf(YtTab.VIDEOS) }
    var title by remember(link) { mutableStateOf("") }
    var tabs by remember(link) { mutableStateOf(emptyList<YtTab>()) }
    val items = remember(link, tab) { mutableStateListOf<VideoItem>() }
    var selected by remember(link, tab) { mutableStateOf(setOf<Int>()) }
    var anchor by remember(link, tab) { mutableIntStateOf(-1) }
    var auto by remember(link, tab) { mutableStateOf(false) }
    var loading by remember(link, tab) { mutableStateOf(true) }
    var error by remember(link, tab) { mutableStateOf<String?>(null) }
    var filter by remember(link) { mutableStateOf("") }
    val format by app.settings.format.collectAsState()

    // Load every page in the background; ticking works while it carries on.
    LaunchedEffect(link, tab) {
        try {
            val lister: Lister = if (link.kind == LinkKind.CHANNEL) {
                val (name, t, l) = YouTube.channel(link.url, tab)
                title = name; tabs = t; l
            } else {
                val (name, l) = YouTube.playlist(link.url)
                title = name; l
            }
            while (!lister.done && items.size < 20000) {
                val page = lister.load()
                val from = items.size
                items.addAll(page)
                if (auto) selected = selected + (from until items.size)
                delay(250)
            }
            if (items.isEmpty()) error = "Nothing is listed here."
        } catch (e: Exception) {
            error = e.message ?: "This link couldn't be read."
        } finally {
            loading = false
        }
    }

    val needle = filter.trim().lowercase()
    val visible = if (needle.isEmpty()) items.indices.toList() else items.indices.filter { items[it].title.lowercase().contains(needle) }
    val secs = selected.sumOf { items.getOrNull(it)?.durationSec ?: 0L }

    fun toggle(i: Int) {
        selected = if (i in selected) { auto = false; selected - i } else selected + i
        anchor = i
    }
    fun range(i: Int) {
        val a = visible.indexOf(anchor)
        val b = visible.indexOf(i)
        if (anchor < 0 || a < 0 || b < 0) { toggle(i); return }
        selected = selected + visible.subList(minOf(a, b), maxOf(a, b) + 1)
        anchor = i
        toast(context, "Ticked ${maxOf(a, b) - minOf(a, b) + 1} videos")
    }
    fun start(download: Boolean) {
        val group = title.removeSuffix(" - Videos").ifBlank { "YouTube" }
        val jobs = selected.sorted().mapNotNull { items.getOrNull(it) }.map { v ->
            Job(kind = if (download) Kind.DOWNLOAD else Kind.TRANSCRIPT, url = v.url, title = v.title, thumbnail = v.thumbnail,
                durationSec = v.durationSec, group = group, format = app.settings.format.value, quality = app.settings.quality.value)
        }
        enqueue(app, jobs)
        app.settings.setMode(if (download) "download" else "transcribe")
        toast(context, if (download) "${jobs.size} added to downloads" else "${jobs.size} added to transcripts")
        nav.root(Screen.Queue)
    }

    Column(Modifier.fillMaxSize()) {
        BackRow(nav, title.ifBlank { "Reading the channel…" })
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Tag("Tap to tick · long-press ticks everything up to there", Marker, Ink)
            if (tabs.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEach { t -> FilterChip(selected = t == tab, onClick = { tab = t }, label = { Text(t.label) }) }
            }
            Text(
                when {
                    error != null -> error!!
                    loading -> "Loading, ${items.size} found so far. You can start ticking now."
                    needle.isNotEmpty() -> "${items.size} videos, ${visible.size} match"
                    else -> "${items.size} videos"
                }, color = if (error != null) Danger else Soft, fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                AssistChip(onClick = { selected = selected + visible; auto = needle.isEmpty() && loading }, label = { Text("All") })
                AssistChip(onClick = { selected = emptySet(); auto = false }, label = { Text("None") })
                AssistChip(onClick = { selected = visible.filterNot { it in selected }.toSet() + selected.filterNot { it in visible }; auto = false }, label = { Text("Invert") })
                OutlinedTextField(value = filter, onValueChange = { filter = it }, singleLine = true,
                    placeholder = { Text("Filter", fontSize = 13.sp) }, modifier = Modifier.weight(1f).height(52.dp))
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(visible, key = { it }) { i ->
                val v = items[i]
                VideoCard(v, i in selected, onTap = { toggle(i) }, onLong = { range(i) })
            }
        }
        Surface(shadowElevation = 8.dp, color = Color.White) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${selected.size} ticked" + (if (secs > 0) ", ${YouTube.clock(secs)}" else ""),
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                FormatPicker(app)
                ModeButtons(
                    downloadLabel = (if (format == "m4a") "Audio " else "MP4 ") + selected.size,
                    transcribeLabel = "Text " + selected.size,
                    enabled = selected.isNotEmpty(), busy = false,
                    onDownload = { start(true) }, onTranscribe = { start(false) },
                )
            }
        }
    }
}

@Composable
private fun VideoCard(v: VideoItem, on: Boolean, onTap: () -> Unit, onLong: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (on) Color(0xFFE3E7F7) else Color.Transparent)
            .then(if (on) Modifier.border(2.dp, Ink, RoundedCornerShape(12.dp)) else Modifier)
            .combinedClickable(onClick = onTap, onLongClick = onLong)
            .padding(5.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color(0xFFD5D9EA))) {
            AsyncImage(model = v.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.padding(6.dp).size(24.dp).clip(CircleShape)
                    .background(if (on) Marker else Color(0x66000000)).border(2.dp, if (on) Marker else Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (on) Icon(Icons.Filled.Check, null, tint = Ink, modifier = Modifier.size(16.dp)) }
            if (v.durationSec > 0) Text(
                YouTube.clock(v.durationSec), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color(0xCC000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            lineHeight = 16.sp, modifier = Modifier.padding(top = 5.dp))
        val meta = listOf(views(v.views), v.uploaded).filter { it.isNotBlank() }.joinToString(" · ")
        if (meta.isNotBlank()) Text(meta, fontSize = 11.sp, color = Soft, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------- queue

@Composable
fun QueueScreen(app: App, nav: Nav) {
    val jobs by app.store.jobs.collectAsState()
    var kind by remember { mutableStateOf(if (app.settings.lastMode.value == "transcribe") Kind.TRANSCRIPT else Kind.DOWNLOAD) }
    val mine = jobs.filter { it.kind == kind }
    val ordered = mine.filter { it.active }.sortedBy { it.created } + mine.filterNot { it.active }.sortedByDescending { it.finished }
    val waiting = mine.count { it.status == Status.QUEUED }
    val failed = mine.filter { it.status == Status.FAILED || it.status == Status.STOPPED }
    val finished = mine.filter { it.status == Status.DONE }

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = if (kind == Kind.DOWNLOAD) 0 else 1, containerColor = Color.White) {
            Tab(selected = kind == Kind.DOWNLOAD, onClick = { kind = Kind.DOWNLOAD },
                text = { Text("Downloads (${jobs.count { it.kind == Kind.DOWNLOAD }})", fontWeight = FontWeight.Bold) })
            Tab(selected = kind == Kind.TRANSCRIPT, onClick = { kind = Kind.TRANSCRIPT },
                text = { Text("Transcripts (${jobs.count { it.kind == Kind.TRANSCRIPT }})", fontWeight = FontWeight.Bold) })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (waiting > 0) TextButton(onClick = { app.store.stopQueued(kind) }) { Text("Stop $waiting waiting") }
            if (failed.isNotEmpty()) TextButton(onClick = { app.store.retry(failed.map { it.id }.toSet()); app.workKick() }) {
                Text("Retry ${failed.size}")
            }
            if (finished.isNotEmpty() || failed.isNotEmpty()) TextButton(onClick = { app.store.remove((finished + failed).map { it.id }.toSet()) }) {
                Text("Clear list")
            }
        }
        if (ordered.isEmpty()) {
            Text(
                if (kind == Kind.DOWNLOAD) "Nothing downloaded yet. Paste a link on Home and press Download."
                else "No transcripts yet. Paste a link on Home and press Transcribe.",
                color = Soft, modifier = Modifier.padding(20.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            items(ordered, key = { it.id }) { j ->
                JobRow(app, nav, j, compact = false)
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun JobRow(app: App, nav: Nav, j: Job, compact: Boolean) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable {
            when {
                j.status == Status.DONE && j.kind == Kind.TRANSCRIPT -> nav.push(Screen.Reader(j.id))
                j.status == Status.DONE -> openFile(context, j)
                j.status == Status.FAILED || j.status == Status.STOPPED -> { app.store.retry(setOf(j.id)); app.workKick() }
            }
        }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(model = j.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Color(0xFFD5D9EA)))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (compact) Tag(if (j.kind == Kind.DOWNLOAD) (if (j.format == "m4a") "AUDIO" else "MP4") else "TEXT",
                    if (j.kind == Kind.DOWNLOAD) Green else Ink)
                Text(j.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            Text(statusLine(j) + if (j.status == Status.FAILED || j.status == Status.STOPPED) " · tap to retry" else "",
                fontSize = 12.sp, maxLines = 3, color = if (j.status == Status.FAILED) Danger else Soft)
            Progress(j)
        }
        if (!compact) {
            if (j.status == Status.DONE) IconButton(onClick = { shareJob(context, app, j) }) { Icon(Icons.Filled.Share, "Share") }
            if (j.status == Status.FAILED) IconButton(onClick = { app.store.retry(setOf(j.id)); app.workKick() }) { Icon(Icons.Filled.Refresh, "Retry") }
            if (j.status != Status.WORKING) IconButton(onClick = { app.store.remove(setOf(j.id)) }) { Icon(Icons.Filled.Close, "Remove from list") }
        }
    }
}

private fun fileUri(context: Context, j: Job): Uri? {
    val raw = j.fileUri ?: return null
    val u = Uri.parse(raw)
    return if (u.scheme == "file") FileProvider.getUriForFile(context, context.packageName + ".files", File(u.path!!)) else u
}

fun openFile(context: Context, j: Job) {
    val uri = fileUri(context, j) ?: return toast(context, "The file wasn't found.")
    val mime = if (j.kind == Kind.TRANSCRIPT) "text/plain" else if (j.format == "m4a") "audio/*" else "video/*"
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (e: ActivityNotFoundException) {
        toast(context, "No app on this phone can open it. It's in Downloads/Transcriptrick.")
    } catch (e: Exception) {
        toast(context, "It may have been moved or deleted from Downloads.")
    }
}

fun shareJob(context: Context, app: App, j: Job) {
    val send = Intent(Intent.ACTION_SEND)
    if (j.kind == Kind.TRANSCRIPT) {
        val text = runCatching { app.store.transcriptFile(j).readText() }.getOrDefault("")
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, j.title)
        send.putExtra(Intent.EXTRA_TEXT, text.take(90_000))
    } else {
        val uri = fileUri(context, j) ?: return
        send.type = if (j.format == "m4a") "audio/mp4" else "video/mp4"
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(send, j.title)) }
}

// ---------------------------------------------------------------------------------------- reader

@Composable
fun ReaderScreen(app: App, nav: Nav, jobId: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val job = app.store.get(jobId)
    val text = remember(jobId) { job?.let { runCatching { app.store.transcriptFile(it).readText() }.getOrNull() } ?: "" }
    Column(Modifier.fillMaxSize()) {
        BackRow(nav, job?.title ?: "Transcript")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { clipboard.setText(AnnotatedString(text)); toast(context, "Copied") },
                colors = ButtonDefaults.buttonColors(containerColor = Ink)) { Text("Copy all") }
            OutlinedButton(onClick = { job?.let { shareJob(context, app, it) } }) { Text("Share") }
            if (job?.fileUri != null) OutlinedButton(onClick = { openFile(context, job) }) { Text("Open .txt") }
        }
        SelectionContainer(Modifier.weight(1f)) {
            Text(text.ifBlank { "This transcript is empty." }, fontSize = 15.sp, lineHeight = 22.sp,
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
}
