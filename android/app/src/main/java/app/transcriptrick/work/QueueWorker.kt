package app.transcriptrick.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.transcriptrick.App
import app.transcriptrick.data.Job
import app.transcriptrick.data.Kind
import app.transcriptrick.data.Status
import app.transcriptrick.net.HttpStatusException
import app.transcriptrick.net.YoutubeStreamHttp
import app.transcriptrick.net.executeChecked
import app.transcriptrick.net.BROWSER_USER_AGENT
import app.transcriptrick.ui.MainActivity
import app.transcriptrick.yt.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Works through the queue one item at a time, in the background, with a notification showing progress. */
class QueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext as App
    private val store get() = app.store
    private val http get() = app.http
    private var lastPct = -1

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("Getting ready", 0)

    override suspend fun doWork(): Result {
        runCatching { setForeground(foreground("Getting ready", 0)) }
        var lastWasYouTube = false
        while (true) {
            val job = store.next() ?: break
            // A short pause between videos keeps YouTube from treating a big batch as a robot.
            if (lastWasYouTube) delay(2500)
            lastWasYouTube = true
            store.update(job.id) { it.copy(status = Status.WORKING, progress = 0f, message = "Starting") }
            lastPct = -1
            try {
                when (job.kind) {
                    Kind.DOWNLOAD -> download(job)
                    Kind.TRANSCRIPT -> transcript(job)
                }
            } catch (e: CancellationException) {
                store.update(job.id) { it.copy(status = Status.QUEUED, progress = 0f, message = "") }
                throw e
            } catch (e: Exception) {
                if (store.get(job.id)?.status == Status.STOPPED) continue
                val msg = when {
                    e is HttpStatusException && e.code == 403 -> "YouTube refused the download (403). Retry in a while."
                    e is HttpStatusException && e.code == 429 -> "YouTube asked to slow down. Retry in half an hour."
                    else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                }
                store.update(job.id) { it.copy(status = Status.FAILED, message = msg, finished = System.currentTimeMillis()) }
                // A robot check means more requests would only fail too: wait it out before carrying on.
                if (msg.contains("robot") || msg.contains("slow down")) delay(10 * 60 * 1000L)
            }
        }
        return Result.success()
    }

    private suspend fun progress(job: Job, label: String, p: Float) {
        val pct = (p * 100).toInt()
        if (pct == lastPct) return
        lastPct = pct
        store.update(job.id, force = false) { it.copy(progress = p, message = label) }
        val left = store.jobs.value.count { it.active }
        runCatching { setForeground(foreground("$pct% ${job.title}", pct, left)) }
    }

    // ------------------------------------------------------------------ downloads

    private suspend fun download(job: Job) {
        val audioOnly = job.format == "m4a"
        progress(job, "Finding the best quality", 0f)
        val plan = YouTube.plan(job.url, job.quality, audioOnly)
        val tmp = File(applicationContext.cacheDir, "dl").apply { mkdirs() }
        val v = File(tmp, job.id + ".v")
        val a = File(tmp, job.id + ".a")
        val merged = File(tmp, job.id + ".mp4")
        try {
            val out: File = when {
                audioOnly -> {
                    fetch(plan.audioUrl!!, a) { d, t -> progress(job, "Downloading audio", 0.97f * d / t) }
                    a
                }
                plan.muxed -> {
                    fetch(plan.videoUrl!!, v) { d, t -> progress(job, "Downloading ${plan.height}p", 0.97f * d / t) }
                    v
                }
                else -> {
                    fetch(plan.videoUrl!!, v) { d, t -> progress(job, "Downloading ${plan.height}p video", 0.8f * d / t) }
                    fetch(plan.audioUrl!!, a) { d, t -> progress(job, "Downloading sound", 0.8f + 0.12f * d / t) }
                    progress(job, "Putting picture and sound together", 0.93f)
                    merged.delete()
                    VideoMuxer.mux(v, a, merged)
                    merged
                }
            }
            val ext = if (audioOnly) "m4a" else "mp4"
            val name = safeName(plan.title) + "." + ext
            progress(job, "Saving", 0.98f)
            val uri = save(out, name, if (audioOnly) "audio/mp4" else "video/mp4", job.group)
            store.update(job.id) {
                it.copy(status = Status.DONE, progress = 1f, message = "Saved to Downloads/Transcriptrick" +
                    (if (job.group.isNotBlank()) "/" + safeName(job.group) else ""), fileUri = uri, fileName = name,
                    title = plan.title, finished = System.currentTimeMillis())
            }
        } finally {
            listOf(v, a, merged).forEach { it.delete() }
        }
    }

    /** Ranged download in 1 MB pieces (what YouTube's servers expect), resuming if interrupted. */
    private suspend fun fetch(url: String, file: File, onProgress: suspend (Long, Long) -> Unit) {
        var done = if (file.exists()) file.length() else 0L
        var total = -1L
        val buffer = ByteArray(64 * 1024)
        var stalls = 0
        while (total < 0 || done < total) {
            currentCoroutineContext().ensureActive()
            val request = YoutubeStreamHttp.build(url, done, done + CHUNK - 1)
            val response = try {
                http.executeChecked(request)
            } catch (e: HttpStatusException) {
                if (e.code == 416 && done > 0) break else throw e
            }
            response.use { r ->
                val body = r.body ?: throw IOException("Empty response")
                val append = r.code == 206
                if (append) total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: total
                else { total = body.contentLength().takeIf { it > 0 } ?: -1L; done = 0 }
                var got = 0L
                FileOutputStream(file, append).use { out ->
                    val input = body.byteStream()
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        got += n
                    }
                }
                if (total > 0) onProgress(done, total)
                if (got == 0L) {
                    if (total < 0) total = done else if (++stalls > 3) throw IOException("The download stalled. Retry it.")
                }
                if (!append && total < 0) total = done
            }
        }
    }

    // ------------------------------------------------------------------ transcripts

    private suspend fun transcript(job: Job) {
        progress(job, "Reading the captions", 0.1f)
        val caps = YouTube.captions(job.url, app.settings.english.value) { u ->
            http.newCall(Request.Builder().url(u).header("User-Agent", BROWSER_USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) throw HttpStatusException(r.code, u)
                r.body?.string().orEmpty()
            }
        }
        val header = buildString {
            append(job.title).append('\n').append(job.url).append('\n')
            append("Captions: ").append(caps.language).append(if (caps.auto) " (automatic)" else "").append("\n\n")
        }
        val text = header + caps.text + "\n"
        store.transcriptFile(job).writeText(text)
        val name = safeName(job.title) + ".txt"
        val uri = runCatching {
            val f = File(applicationContext.cacheDir, job.id + ".txt").apply { writeText(text) }
            save(f, name, "text/plain", "Transcripts" + if (job.group.isNotBlank()) "/" + safeName(job.group) else "")
                .also { f.delete() }
        }.getOrNull()
        store.update(job.id) {
            it.copy(status = Status.DONE, progress = 1f, fileUri = uri, fileName = name, finished = System.currentTimeMillis(),
                message = caps.language + (if (caps.auto) ", automatic captions" else ""))
        }
    }

    // ------------------------------------------------------------------ saving

    /** Copies a finished file into Downloads/Transcriptrick/<folder>, where the Files and Gallery apps can see it. */
    private fun save(src: File, name: String, mime: String, folder: String): String {
        val sub = listOf("Transcriptrick") + folder.split('/').filter { it.isNotBlank() }.map(::safeName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = applicationContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + sub.joinToString("/"))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android wouldn't let the app save into Downloads.")
            try {
                resolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out, 256 * 1024) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw IOException("Couldn't save the file: ${e.message}", e)
            }
            return uri.toString()
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), sub.joinToString("/"))
        dir.mkdirs()
        var target = File(dir, name)
        var n = 2
        while (target.exists()) target = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.')).also { n++ }
        src.copyTo(target)
        return Uri.fromFile(target).toString()
    }

    private fun foreground(text: String, pct: Int, left: Int = 0): ForegroundInfo {
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java).putExtra("open", "queue"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (left > 1) "Transcriptrick: $left left" else "Transcriptrick")
            .setContentText(text)
            .setProgress(100, pct, pct <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTE_ID, n)
    }

    companion object {
        private const val CHUNK = 1L * 1024 * 1024
        private const val CHANNEL = "queue"
        private const val NOTE_ID = 7
        private const val WORK = "queue"

        fun safeName(s: String): String =
            s.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("\\s+"), " ").trim().take(120).ifBlank { "video" }

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, "Downloads and transcripts", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }

        /** Starts working through the queue (does nothing if it's already running). */
        fun kick(context: Context) {
            val req = OneTimeWorkRequestBuilder<QueueWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
