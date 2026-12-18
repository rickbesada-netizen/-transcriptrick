package app.transcriptrick.yt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException

/** One video in a channel or playlist grid. */
data class VideoItem(
    val url: String,
    val title: String,
    val durationSec: Long,
    val views: Long,
    val thumbnail: String?,
    val uploaded: String,
    val author: String,
)

enum class LinkKind { VIDEO, CHANNEL, PLAYLIST }

data class Link(val kind: LinkKind, val url: String)

enum class Tab(val label: String, val filter: String) {
    VIDEOS("Videos", ChannelTabs.VIDEOS),
    SHORTS("Shorts", ChannelTabs.SHORTS),
    LIVE("Live", ChannelTabs.LIVESTREAMS),
}

/** Loads a long list page by page. */
class Lister(
    private val first: () -> ListExtractor.InfoItemsPage<*>,
    private val more: (Page) -> ListExtractor.InfoItemsPage<*>,
) {
    private var next: Page? = null
    private var started = false
    var done = false
        private set

    suspend fun load(): List<VideoItem> = withContext(Dispatchers.IO) {
        if (done) return@withContext emptyList()
        val page = if (!started) first() else {
            val n = next ?: run { done = true; return@withContext emptyList() }
            more(n)
        }
        started = true
        next = page.nextPage
        if (!Page.isValid(next)) done = true
        page.items.mapNotNull { (it as? StreamInfoItem)?.let(YouTube::toItem) }
    }
}

/** What to fetch for one download. */
data class DownloadPlan(
    val title: String,
    val author: String,
    val videoUrl: String?,
    val audioUrl: String?,
    /** The video stream already has sound (no merging needed). */
    val muxed: Boolean,
    val height: Int,
)

data class Captions(val text: String, val language: String, val auto: Boolean, val translated: Boolean)

object YouTube {
    private val yt: StreamingService = ServiceList.YouTube
    private val urlRe = Regex("""https?://\S+""")

    /** Finds the first link in pasted or shared text and works out what it points at. */
    fun classify(text: String): Link? {
        val raw = urlRe.find(text)?.value?.trimEnd('.', ',', ')', ']', '"', '\'') ?: return null
        val url = raw.replace("://m.youtube.com", "://www.youtube.com").replace("://music.youtube.com", "://www.youtube.com")
        return when (runCatching { yt.getLinkTypeByUrl(url) }.getOrNull()) {
            StreamingService.LinkType.STREAM -> Link(LinkKind.VIDEO, url)
            StreamingService.LinkType.CHANNEL -> Link(LinkKind.CHANNEL, url)
            StreamingService.LinkType.PLAYLIST -> Link(LinkKind.PLAYLIST, url)
            else -> null
        }
    }

    fun toItem(s: StreamInfoItem): VideoItem? {
        val url = s.url ?: return null
        val name = s.name ?: return null
        if (name == "[Private video]" || name == "[Deleted video]") return null
        return VideoItem(
            url = url,
            title = name,
            durationSec = s.duration.coerceAtLeast(0),
            views = s.viewCount,
            thumbnail = s.thumbnails.mediumUrl(),
            uploaded = s.textualUploadDate ?: "",
            author = s.uploaderName ?: "",
        )
    }

    /** A channel's name, which tabs it has, and a lister for the chosen tab. */
    suspend fun channel(url: String, tab: Tab): Triple<String, List<Tab>, Lister> = withContext(Dispatchers.IO) {
        val info = friendly { ChannelInfo.getInfo(yt, url) }
        val tabs = Tab.entries.filter { t -> info.tabs.any { it.contentFilters.contains(t.filter) } }
        val handler = info.tabs.firstOrNull { it.contentFilters.contains(tab.filter) }
            ?: throw IOException("This channel has no ${tab.label.lowercase()}.")
        val ex = yt.getChannelTabExtractor(handler)
        val lister = Lister(
            first = { friendly { ex.fetchPage(); ex.initialPage } },
            more = { p -> friendly { ex.getPage(p) } },
        )
        Triple(info.name ?: "Channel", tabs, lister)
    }

    suspend fun playlist(url: String): Pair<String, Lister> = withContext(Dispatchers.IO) {
        val info = friendly { PlaylistInfo.getInfo(yt, url) }
        var firstPage: ListExtractor.InfoItemsPage<*>? = ListExtractor.InfoItemsPage(info.relatedItems, info.nextPage, info.errors)
        val lister = Lister(
            first = { firstPage!!.also { firstPage = null } },
            more = { p -> friendly { PlaylistInfo.getMoreItems(yt, url, p) } },
        )
        (info.name ?: "Playlist") to lister
    }

    suspend fun video(url: String): VideoItem = withContext(Dispatchers.IO) {
        val info = friendly { StreamInfo.getInfo(yt, url) }
        VideoItem(info.url ?: url, info.name ?: "Video", info.duration.coerceAtLeast(0), info.viewCount,
            info.thumbnails.mediumUrl(), info.textualUploadDate ?: "", info.uploaderName ?: "")
    }

    /** The best MP4 (H.264 + AAC, merged on the phone without re-encoding) at or below [maxHeight], or the best audio. */
    suspend fun plan(url: String, maxHeight: Int, audioOnly: Boolean): DownloadPlan = withContext(Dispatchers.IO) {
        val info = friendly { StreamInfo.getInfo(yt, url) }
        val audios = info.audioStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
        val original = audios.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { audios }
        val m4a = original.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.kbps() }
        val title = info.name ?: "Video"
        val author = info.uploaderName ?: ""
        if (audioOnly) {
            val a = m4a ?: throw IOException("YouTube offered no M4A audio for this video.")
            return@withContext DownloadPlan(title, author, null, a.content, muxed = false, height = 0)
        }
        val avc = info.videoOnlyStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.height > 0 &&
                it.format == MediaFormat.MPEG_4 && (it.codec ?: "").lowercase().startsWith("avc1")
        }
        val pick = avc.filter { it.height <= maxHeight }
            .maxWithOrNull(compareBy<VideoStream>({ it.height }, { -it.fps }, { it.bitrate }))
            ?: avc.minByOrNull { it.height }
        if (pick != null && m4a != null) {
            return@withContext DownloadPlan(title, author, pick.content, m4a.content, muxed = false, height = pick.height)
        }
        val muxed = info.videoStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && !it.isVideoOnly && it.format == MediaFormat.MPEG_4
        }.maxByOrNull { it.height } ?: throw IOException("YouTube offered no MP4 for this video.")
        DownloadPlan(title, author, muxed.content, null, muxed = true, height = muxed.height)
    }

    /**
     * The video's captions as readable text. Uses the uploader's captions when there are any, else
     * YouTube's automatic ones; with [english] set, YouTube translates other languages into English.
     */
    suspend fun captions(url: String, english: Boolean, fetch: (String) -> String): Captions = withContext(Dispatchers.IO) {
        val info = friendly { StreamInfo.getInfo(yt, url) }
        val tracks = info.subtitles.filter { it.format == MediaFormat.VTT && it.isUrl }
        if (tracks.isEmpty()) {
            throw IOException("This video has no captions on YouTube, not even automatic ones, so there's nothing to read. " +
                "The Windows app can still transcribe it by listening to the audio.")
        }
        fun lang(t: org.schabi.newpipe.extractor.stream.SubtitlesStream) = t.languageTag.substringBefore('-').lowercase()
        val spoken = tracks.firstOrNull { it.isAutoGenerated }?.let(::lang)
        val pick = (if (english) tracks.filter { lang(it) == "en" }.minByOrNull { it.isAutoGenerated } else null)
            ?: spoken?.let { s -> tracks.filter { lang(it) == s }.minByOrNull { it.isAutoGenerated } }
            ?: tracks.minBy { it.isAutoGenerated }
        val translate = english && lang(pick) != "en"
        val base = pick.content
        var text = ""
        var translated = false
        if (translate) {
            text = runCatching { vttToText(fetch("$base&tlang=en")) }.getOrDefault("")
            translated = text.isNotBlank()
        }
        if (text.isBlank()) text = vttToText(fetch(base))
        if (text.isBlank()) throw IOException("YouTube sent empty captions for this video. Try again later.")
        Captions(text, if (translated) "English (translated from ${pick.displayLanguageName ?: pick.languageTag})"
            else (pick.displayLanguageName ?: pick.languageTag), pick.isAutoGenerated, translated)
    }

    /** WebVTT to paragraphs with a [mm:ss] mark about every half minute; drops the repeats in automatic captions. */
    fun vttToText(vtt: String): String {
        val timeRe = Regex("""^(\d{1,2}:)?(\d{2}):(\d{2})[.,]\d{3}\s+-->""")
        val out = StringBuilder()
        val recent = ArrayDeque<String>()
        var cueStart = 0
        var markAt = -1
        for (raw in vtt.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line == "WEBVTT" || line.startsWith("Kind:") || line.startsWith("Language:") ||
                line.startsWith("NOTE") || line.startsWith("STYLE") || line.all { it.isDigit() }) continue
            val m = timeRe.find(line)
            if (m != null) {
                val h = m.groupValues[1].trimEnd(':').toIntOrNull() ?: 0
                cueStart = h * 3600 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
                continue
            }
            val clean = line.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&nbsp;", " ").replace("&#39;", "'").replace("&quot;", "\"").trim()
            if (clean.isEmpty() || clean in recent) continue
            recent.addLast(clean)
            if (recent.size > 4) recent.removeFirst()
            if (markAt < 0 || cueStart - markAt >= 30) {
                if (out.isNotEmpty()) out.append("\n\n")
                out.append('[').append(clock(cueStart.toLong())).append("] ")
                markAt = cueStart
            } else out.append(' ')
            out.append(clean)
        }
        return out.toString().trim()
    }

    fun clock(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private fun AudioStream.kbps(): Int = if (averageBitrate > 0) averageBitrate else bitrate / 1000

    private fun List<Image>.mediumUrl(): String? =
        filter { it.url.isNotBlank() }.let { imgs ->
            imgs.filter { it.height in 1..400 }.maxByOrNull { it.height }?.url
                ?: imgs.minByOrNull { if (it.height > 0) it.height else Int.MAX_VALUE }?.url
        }

    /** Turns the extractor's errors into sentences people can act on. */
    private inline fun <T> friendly(block: () -> T): T = try {
        block()
    } catch (e: ReCaptchaException) {
        throw IOException("YouTube wants to check this phone isn't a robot. Wait half an hour, then retry.", e)
    } catch (e: AgeRestrictedContentException) {
        throw IOException("This video is age-restricted, so YouTube won't give it out without a signed-in account.", e)
    } catch (e: PrivateContentException) {
        throw IOException("This video is private.", e)
    } catch (e: PaidContentException) {
        throw IOException("This video is for paying members only.", e)
    } catch (e: GeographicRestrictionException) {
        throw IOException("This video isn't available in your country.", e)
    } catch (e: ContentNotAvailableException) {
        throw IOException(e.message?.takeIf { it.isNotBlank() } ?: "This video isn't available.", e)
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message?.takeIf { it.isNotBlank() }?.take(200) ?: ("YouTube couldn't be read: " + e.javaClass.simpleName), e)
    }
}
