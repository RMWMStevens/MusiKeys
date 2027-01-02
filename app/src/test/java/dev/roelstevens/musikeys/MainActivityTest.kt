package dev.roelstevens.musikeys

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun progressFileOfSize(size: Int): ProgressFile {
    val overhead = ProgressFile.serialize(ProgressFile(best = mapOf("" to 100)))
        .toByteArray(Charsets.UTF_8).size
    return ProgressFile(best = mapOf("a".repeat(size - overhead) to 100))
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {
    @Test
    fun showCount_openExplanationThenUnlock_resetsHiddenState() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val root = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.main, root)
        val header = root.findViewById<View>(R.id.songs_header)
        MainActivity::class.java.getDeclaredField("songsHeader").apply {
            isAccessible = true
            set(activity, header)
        }
        header.setUpAbout(R.id.stars_about, R.id.stars_text)
        val showCount = MainActivity::class.java.getDeclaredMethod("showCount", Count::class.java).apply {
            isAccessible = true
        }
        val about = header.findViewById<View>(R.id.stars_about)
        val explanation = header.findViewById<View>(R.id.stars_text)

        showCount.invoke(activity, Count.Stars(0))
        about.performClick()
        assertEquals(View.VISIBLE, explanation.visibility)
        assertEquals(activity.getString(R.string.shown), about.stateDescription)

        showCount.invoke(activity, Count.ToOpen(1))
        showCount.invoke(activity, Count.Stars(0))

        assertEquals(View.GONE, explanation.visibility)
        assertEquals(activity.getString(R.string.hidden), about.stateDescription)
        about.performClick()
        assertEquals(View.VISIBLE, explanation.visibility)
        assertEquals(activity.getString(R.string.shown), about.stateDescription)
    }

    @Test
    fun progressRestoredMessage_starCount_selectsThePlural() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()

        assertEquals(
            "Put back. You have 1 star and 9 songs unlocked.",
            progressRestoredMessage(activity.resources, stars = 1, unlocked = 9),
        )
        assertEquals(
            "Put back. You have 2 stars and 9 songs unlocked.",
            progressRestoredMessage(activity.resources, stars = 2, unlocked = 9),
        )
    }

    @Test
    fun writeProgressFile_sizeLimit_rejectsOnlyWhatRestoreRejects() {
        val atLimit = progressFileOfSize(MAX_PROGRESS_FILE_BYTES)
        val output = ByteArrayOutputStream()
        writeProgressFile(atLimit) { output }
        val saved = output.toByteArray()
        assertEquals(MAX_PROGRESS_FILE_BYTES, saved.size)
        val restored = readProgressText(ByteArrayInputStream(saved))?.let(ProgressFile::parse)
        assertEquals(atLimit, restored)

        val overLimit = progressFileOfSize(MAX_PROGRESS_FILE_BYTES + 1)
        var opened = false
        assertThrows(IOException::class.java) {
            writeProgressFile(overLimit) {
                opened = true
                ByteArrayOutputStream()
            }
        }
        assertFalse("An oversized save opens no output stream", opened)
        val refused = ProgressFile.serialize(overLimit).toByteArray(Charsets.UTF_8)
        assertNull(readProgressText(ByteArrayInputStream(refused)))
    }

    @Test
    fun writeProgressFile_oversizedPlays_stopsBeforeReadingTheWholeHistory() {
        val play = Play(
            at = "2027-01-02T20:00:00+01:00",
            song = "a".repeat(30_000),
            speed = 100,
            round = 1,
            hits = 50,
            total = 100,
            ms = 1000,
            reason = Reason.Missed,
        )
        val plays = object : AbstractList<Play>() {
            override val size: Int = 800

            override fun get(index: Int): Play {
                if (index >= 750) throw AssertionError("The whole history was read")
                return play
            }
        }
        var opened = false

        assertThrows(IOException::class.java) {
            writeProgressFile(ProgressFile(plays = plays)) {
                opened = true
                ByteArrayOutputStream()
            }
        }

        assertFalse("An oversized save opens no output stream", opened)
    }

    @Test
    fun writeProgressFile_utf8SizeLimit_countsBytesBeforeOpening() {
        val file = ProgressFile(best = mapOf("é".repeat(MAX_PROGRESS_FILE_BYTES / 2) to 100))
        var opened = false

        assertThrows(IOException::class.java) {
            writeProgressFile(file) {
                opened = true
                ByteArrayOutputStream()
            }
        }

        assertFalse("An oversized UTF-8 save opens no output stream", opened)
    }

    @Test
    fun writeProgressFile_acceptedFile_streamsRecords() {
        val file = ProgressFile(best = mapOf("a".repeat(9000) to 100))
        val writes = mutableListOf<Int>()
        val output = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                writes += len
                super.write(b, off, len)
            }
        }

        writeProgressFile(file) { output }

        assertTrue("The accepted file is not copied in one byte array", writes.size > 1)
        assertEquals(ProgressFile.serialize(file), output.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun providerStream_providerRuntimeException_becomesIOExceptionWithTheCause() {
        val failures = listOf(IllegalArgumentException("wt"), UnsupportedOperationException("wt"))

        for (failure in failures) {
            val error = assertThrows(IOException::class.java) {
                providerStream<Any>("output") { throw failure }
            }
            assertSame(failure, error.cause)
        }
    }
}
