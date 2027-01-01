package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsScreenTest {
    private fun screen(store: MutableMap<String, Any>): Pair<SettingsScreen, View> {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        activity.setTheme(R.style.App)
        val root = LayoutInflater.from(activity).inflate(R.layout.settings, FrameLayout(activity))
        val settings = Settings(
            { key, default -> store[key] as? Boolean ?: default },
            { key, value -> store[key] = value },
            { key, default -> store[key] as? Int ?: default },
            { key, value -> store[key] = value },
        )
        val screen = SettingsScreen(
            root, settings, { 0 }, { false },
            Typeface.MONOSPACE, Typeface.SANS_SERIF, Typeface.DEFAULT_BOLD,
            {}, {}, {}, {}, {},
        )
        return screen to root
    }

    @Test
    fun refresh_untouchedSettings_writesNothing() {
        val store = mutableMapOf<String, Any>()
        val (screen) = screen(store)

        screen.refresh()

        assertTrue("Opening Settings must not turn defaults into choices", store.isEmpty())
    }

    @Test
    fun progressCard_standsBetweenLessMotionAndLicences() {
        val (_, root) = screen(mutableMapOf())
        val progress = root.findViewById<View>(R.id.progress_card)
        val parent = progress.parent as ViewGroup

        val lessMotion = parent.indexOfChild(root.findViewById(R.id.less_motion_card))
        val progressIndex = parent.indexOfChild(progress)
        val licences = parent.indexOfChild(root.findViewById(R.id.licences_card))

        assertTrue(lessMotion < progressIndex)
        assertTrue(progressIndex < licences)
    }

    @Test
    fun progressButtons_haveNamesAndLargeTargets() {
        val (_, root) = screen(mutableMapOf())
        val density = root.resources.displayMetrics.density
        val save = root.findViewById<Button>(R.id.save_progress)
        val putBack = root.findViewById<Button>(R.id.put_back)

        assertEquals(root.context.getString(R.string.save_progress_description), save.contentDescription)
        assertEquals(root.context.getString(R.string.put_back_description), putBack.contentDescription)
        assertTrue(save.minHeight >= 48 * density)
        assertTrue(putBack.minHeight >= 48 * density)
    }

    @Test
    fun progressInfo_opensTheExplanation() {
        val (_, root) = screen(mutableMapOf())
        val about = root.findViewById<View>(R.id.progress_about)
        val explanation = root.findViewById<View>(R.id.progress_about_text)

        about.performClick()

        assertEquals(View.VISIBLE, explanation.visibility)
        assertEquals(root.context.getString(R.string.shown), about.stateDescription)
    }
}
