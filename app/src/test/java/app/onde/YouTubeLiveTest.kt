package app.onde

import app.onde.data.RateLimitedException
import app.onde.data.SearchFilter
import app.onde.data.USER_AGENT
import app.onde.data.YouTube
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.File

/** Vérifie que YouTube répond toujours comme prévu. Lancé chaque jour par GitHub Actions, ignoré sinon. */
class YouTubeLiveTest {
    @Test fun `recherche, radio et flux audio`() {
        assumeTrue(System.getenv("ONDE_LIVE") == "1")
        val report = File(System.getenv("ONDE_REPORT") ?: "build/youtube.txt")
        try {
            runBlocking { check() }
            report.writeText("ok")
        } catch (e: Throwable) {
            val refused = generateSequence(e) { it.cause }.any { it is RateLimitedException || it is SignInConfirmNotBotException }
            report.writeText(if (refused) "refuse" else "casse\n${e.stackTraceToString().take(3000)}")
            throw e
        }
    }

    private suspend fun check() {
        val http = OkHttpClient()
        val youtube = YouTube(http)
        val tracks = youtube.search("daft punk", SearchFilter.Songs).tracks
        assertTrue("Recherche vide", tracks.size >= 5)
        assertTrue("Radio vide", youtube.radio(tracks.first().id).size >= 5)
        val audio = youtube.audio(tracks.first().id, null, true)
        val request = Request.Builder().url(audio.url).header("User-Agent", USER_AGENT).header("Range", "bytes=0-65535").build()
        http.newCall(request).execute().use {
            assertEquals("Flux audio refusé", 206, it.code)
            assertEquals(65536, it.body.bytes().size)
        }
    }
}
