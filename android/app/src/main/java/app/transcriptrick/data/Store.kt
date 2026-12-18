package app.transcriptrick.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Kind { DOWNLOAD, TRANSCRIPT }
enum class Status { QUEUED, WORKING, DONE, FAILED, STOPPED }

/** One thing to do: a download (MP4 or M4A audio) or a transcript of one video. */
data class Job(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val url: String,
    val title: String,
    val thumbnail: String? = null,
    val durationSec: Long = 0,
    /** Channel or playlist name: downloads go into a folder with this name. */
    val group: String = "",
    /** "mp4" or "m4a". */
    val format: String = "mp4",
    val quality: Int = 1080,
    val status: Status = Status.QUEUED,
    val progress: Float = 0f,
    val message: String = "",
    /** Where the finished file is: a content:// or file:// address. */
    val fileUri: String? = null,
    val fileName: String? = null,
    val created: Long = System.currentTimeMillis(),
    val finished: Long = 0,
) {
    val active get() = status == Status.QUEUED || status == Status.WORKING

    fun toJson() = JSONObject().apply {
        put("id", id); put("kind", kind.name); put("url", url); put("title", title); put("thumbnail", thumbnail ?: "")
        put("durationSec", durationSec); put("group", group); put("format", format); put("quality", quality)
        put("status", status.name); put("progress", progress.toDouble()); put("message", message)
        put("fileUri", fileUri ?: ""); put("fileName", fileName ?: ""); put("created", created); put("finished", finished)
    }

    companion object {
        fun from(o: JSONObject) = Job(
            id = o.getString("id"),
            kind = runCatching { Kind.valueOf(o.getString("kind")) }.getOrDefault(Kind.DOWNLOAD),
            url = o.getString("url"),
            title = o.optString("title"),
            thumbnail = o.optString("thumbnail").ifBlank { null },
            durationSec = o.optLong("durationSec"),
            group = o.optString("group"),
            format = o.optString("format", "mp4"),
            quality = o.optInt("quality", 1080),
            status = runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.QUEUED),
            progress = o.optDouble("progress", 0.0).toFloat(),
            message = o.optString("message"),
            fileUri = o.optString("fileUri").ifBlank { null },
            fileName = o.optString("fileName").ifBlank { null },
            created = o.optLong("created"),
            finished = o.optLong("finished"),
        )
    }
}

/** The download and transcript queue, kept in a small file so it survives restarts. */
class Store(context: Context) {
    private val file = File(context.filesDir, "queue.json")
    val transcriptDir = File(context.filesDir, "transcripts").apply { mkdirs() }
    private val _jobs = MutableStateFlow(load())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()
    private var lastSave = 0L

    private fun load(): List<Job> = runCatching {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { Job.from(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun set(list: List<Job>, force: Boolean = true) {
        _jobs.value = list
        val now = System.currentTimeMillis()
        // Progress ticks often; write to disk at most every couple of seconds for those.
        if (force || now - lastSave > 2000) {
            lastSave = now
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
            tmp.renameTo(file)
        }
    }

    @Synchronized
    fun add(new: List<Job>) {
        val now = System.currentTimeMillis()
        set(_jobs.value + new.mapIndexed { i, j -> j.copy(created = now + i) })
    }

    @Synchronized
    fun update(id: String, force: Boolean = true, change: (Job) -> Job) {
        set(_jobs.value.map { if (it.id == id) change(it) else it }, force)
    }

    @Synchronized
    fun next(): Job? = _jobs.value.filter { it.status == Status.QUEUED }.minByOrNull { it.created }

    fun get(id: String): Job? = _jobs.value.firstOrNull { it.id == id }

    @Synchronized
    fun remove(ids: Set<String>) {
        _jobs.value.filter { it.id in ids }.forEach { transcriptFile(it).delete() }
        set(_jobs.value.filterNot { it.id in ids })
    }

    @Synchronized
    fun stopQueued(kind: Kind) = set(_jobs.value.map {
        if (it.kind == kind && it.status == Status.QUEUED) it.copy(status = Status.STOPPED, message = "Stopped") else it
    })

    @Synchronized
    fun retry(ids: Set<String>) = set(_jobs.value.map {
        if (it.id in ids && !it.active && it.status != Status.DONE) it.copy(status = Status.QUEUED, progress = 0f, message = "") else it
    })

    /** After the app was closed mid-way: put half-done work back in the queue. */
    @Synchronized
    fun requeueInterrupted() = set(_jobs.value.map {
        if (it.status == Status.WORKING) it.copy(status = Status.QUEUED, progress = 0f, message = "") else it
    })

    fun transcriptFile(job: Job) = File(transcriptDir, job.id + ".txt")
}

/** The few choices people make once and keep. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val format = MutableStateFlow(prefs.getString("format", "mp4") ?: "mp4")
    val quality = MutableStateFlow(prefs.getInt("quality", 1080))
    val english = MutableStateFlow(prefs.getBoolean("english", true))
    val lastMode = MutableStateFlow(prefs.getString("mode", "download") ?: "download")

    fun setFormat(v: String) { format.value = v; prefs.edit().putString("format", v).apply() }
    fun setQuality(v: Int) { quality.value = v; prefs.edit().putInt("quality", v).apply() }
    fun setEnglish(v: Boolean) { english.value = v; prefs.edit().putBoolean("english", v).apply() }
    fun setMode(v: String) { lastMode.value = v; prefs.edit().putString("mode", v).apply() }
}
