package com.gomusicdl.android

import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.PodcastProvider
import com.gomusicdl.android.model.MusicSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastFeaturesTest {

    @Test
    fun srtSubtitles_convertToSyncedLyricsWithHtmlStripped() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,200
            <i>Welcome to</i> 6 Minute English!

            2
            00:00:04,500 --> 00:00:08,000
            Today we're talking about
            running &amp; endurance.
        """.trimIndent()

        val parsed = LyricParser.parsePodcastTranscript(srt, "application/srt")
        assertEquals(2, parsed.lines.size)
        assertEquals(1_500L, parsed.lines[0].startMs)
        assertEquals(4_200L, parsed.lines[0].endMs)
        assertEquals("Welcome to 6 Minute English!", parsed.lines[0].text)
        assertEquals(4_500L, parsed.lines[1].startMs)
        assertEquals("Today we're talking about running & endurance.", parsed.lines[1].text)
        assertTrue(parsed.rawLrc.contains("[00:01.50]Welcome to 6 Minute English!"))
    }

    @Test
    fun webVttSubtitles_handleVoiceTagsAndShortTimestamps() {
        val vtt = """
            WEBVTT

            NOTE auto-generated captions

            00:02.000 --> 00:05.500
            <v Neil>Hello. This is 6 Minute English from BBC Learning English.</v>

            01:02:03.250 --> 01:02:07.750
            <v Beth>I'm Beth, and today we explore AI podcasts.</v>
        """.trimIndent()

        val parsed = LyricParser.parsePodcastTranscript(vtt, "text/vtt")
        assertEquals(2, parsed.lines.size)
        assertEquals(2_000L, parsed.lines[0].startMs)
        assertEquals("Neil: Hello. This is 6 Minute English from BBC Learning English.", parsed.lines[0].text)
        assertEquals(3_723_250L, parsed.lines[1].startMs)
        assertEquals("Beth: I'm Beth, and today we explore AI podcasts.", parsed.lines[1].text)
    }

    @Test
    fun podcastJsonTranscript_parsesSegmentsAndSpeakers() {
        val json = """
            {
              "version": "1.0.0",
              "segments": [
                {"speaker": "Host", "startTime": 1.25, "endTime": 4.5, "body": "Let's warm up your ears."},
                {"speaker": "Guest", "startTime": 5.0, "endTime": 9.2, "body": "Sounds great!"}
              ]
            }
        """.trimIndent()

        val parsed = LyricParser.parsePodcastTranscript(json, "application/json")
        assertEquals(2, parsed.lines.size)
        assertEquals(1_250L, parsed.lines[0].startMs)
        assertEquals("Host: Let's warm up your ears.", parsed.lines[0].text)
        assertEquals(5_000L, parsed.lines[1].startMs)
        assertEquals("Guest: Sounds great!", parsed.lines[1].text)
    }

    @Test
    fun plainShowNotes_extractTimestampsOrDistributeSentences() {
        val withChapters = """
            <p>Episode topics:</p>
            <p>00:00 Intro &amp; warm up</p>
            <p>(02:30) Key vocabulary breakdown</p>
            <p>10:15 Listener Q&amp;A</p>
        """.trimIndent()
        val chapterLyrics = LyricParser.parsePlainTextAsLyrics(withChapters, durationSec = 900)
        assertEquals(3, chapterLyrics.lines.size)
        assertEquals(0L, chapterLyrics.lines[0].startMs)
        assertEquals("Intro & warm up", chapterLyrics.lines[0].text)
        assertEquals(150_000L, chapterLyrics.lines[1].startMs)
        assertEquals(615_000L, chapterLyrics.lines[2].startMs)

        val plainOnly = "<p>First sentence for listening practice. Second sentence with useful idioms!</p>"
        val distributed = LyricParser.parsePlainTextAsLyrics(plainOnly, durationSec = 60)
        assertTrue(distributed.lines.isNotEmpty())
        assertTrue(distributed.lines.first().text.contains("First sentence"))
    }

    @Test
    fun rssFeedParser_extractsEpisodesDurationsAndPreferredTranscript() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title>Daily English Lab</title>
                <itunes:author>Coach Alex</itunes:author>
                <description><![CDATA[Practice English listening on the run & stay sharp.]]></description>
                <itunes:image href="https://example.com/show.jpg" />
                <item>
                  <title><![CDATA[Episode 1: Running &amp; Rhythm]]></title>
                  <guid>ep-001</guid>
                  <pubDate>Mon, 21 Dec 2026 08:00:00 GMT</pubDate>
                  <itunes:duration>06:15</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep1.mp3?src=rss" length="4500000" type="audio/mpeg" />
                  <podcast:transcript url="https://cdn.example.com/ep1.html" type="text/html" />
                  <podcast:transcript url="https://cdn.example.com/ep1.vtt" type="text/vtt" />
                  <podcast:transcript url="https://cdn.example.com/ep1.srt" type="application/srt" />
                  <description>Short notes for episode 1.</description>
                </item>
                <item>
                  <title>Episode 2: Long Talk</title>
                  <itunes:duration>1:02:05</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep2.m4a" length="12000000" type="audio/mp4" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val result = PodcastProvider.parseRssFeed(xml, "https://example.com/feed.xml")
        assertNotNull(result)
        val (playlist, songs) = result!!
        assertEquals("Daily English Lab", playlist.name)
        assertEquals("Coach Alex", playlist.creator)
        assertEquals("https://example.com/show.jpg", playlist.cover)
        assertEquals(MusicSource.PODCAST.id, playlist.source)
        assertEquals(2, songs.size)

        val ep1 = songs[0]
        assertEquals("Episode 1: Running & Rhythm", ep1.name)
        assertEquals(375, ep1.duration)
        assertEquals("mp3", ep1.ext)
        assertEquals("https://cdn.example.com/ep1.mp3?src=rss", ep1.url)
        // Must pick SRT over VTT and HTML
        assertEquals("https://cdn.example.com/ep1.srt", ep1.extra[PodcastProvider.EXTRA_TRANSCRIPT_URL])
        assertEquals("application/srt", ep1.extra[PodcastProvider.EXTRA_TRANSCRIPT_TYPE])

        val ep2 = songs[1]
        assertEquals(3_725, ep2.duration)
        assertEquals("m4a", ep2.ext)
    }

    @Test
    fun curatedCatalogAndUrlDetection_areValid() {
        assertTrue(PodcastProvider.CURATED_PODCASTS.size >= 15)
        val ids = PodcastProvider.CURATED_PODCASTS.map { it.id }.toSet()
        assertEquals(PodcastProvider.CURATED_PODCASTS.size, ids.size)
        PodcastProvider.CURATED_PODCASTS.forEach { p ->
            assertTrue("${p.id} feedUrl must be https", p.feedUrl.startsWith("https://"))
            assertTrue("${p.id} cover must be https", p.cover.startsWith("https://"))
        }

        assertEquals(
            "262026947",
            PodcastProvider.extractApplePodcastId("https://podcasts.apple.com/us/podcast/6-minute-english/id262026947"),
        )
        assertTrue(PodcastProvider.looksLikePodcastUrl("https://feeds.npr.org/510318/podcast.xml"))
        assertTrue(PodcastProvider.looksLikePodcastUrl("https://podcasts.files.bbci.co.uk/p02pc9tn.rss"))
        assertTrue(PodcastProvider.looksLikePodcastUrl("https://podcasts.apple.com/gb/podcast/ted-talks-daily/id160904630"))
        assertFalse(PodcastProvider.looksLikePodcastUrl("https://music.163.com/#/song?id=123456"))
    }
}
