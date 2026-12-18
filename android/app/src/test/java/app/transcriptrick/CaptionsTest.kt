package app.transcriptrick

import app.transcriptrick.yt.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    @Test
    fun automaticCaptionsLoseTheirRepeatsAndTags() {
        val vtt = """
            WEBVTT
            Kind: captions
            Language: en

            00:00:00.320 --> 00:00:02.150 align:start position:0%
            hello<00:00:00.800><c> everyone</c>

            00:00:02.150 --> 00:00:02.160 align:start position:0%
            hello everyone

            00:00:02.160 --> 00:00:05.000 align:start position:0%
            hello everyone
            welcome &amp; enjoy

            00:00:40.000 --> 00:00:42.000
            a new part
        """.trimIndent()
        val text = YouTube.vttToText(vtt)
        assertEquals("[0:00] hello everyone welcome & enjoy\n\n[0:40] a new part", text)
        assertFalse(text.contains("<"))
    }

    @Test
    fun hoursShowInTheMarks() {
        val text = YouTube.vttToText("WEBVTT\n\n01:02:03.000 --> 01:02:05.000\nlate words\n")
        assertTrue(text.startsWith("[1:02:03]"))
    }

    @Test
    fun linksAreRecognised() {
        assertEquals(null, YouTube.classify("no link here"))
    }
}
