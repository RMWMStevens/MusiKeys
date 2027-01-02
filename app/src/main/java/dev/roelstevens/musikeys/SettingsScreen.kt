package dev.roelstevens.musikeys

import android.graphics.Typeface
import android.view.View
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView

/**
 * The Settings screen in [root]. [refresh] fills it with the stored values. [timing] and [lessMotion] give the
 * values in use now; [motionChanged] is called after the player changes less motion.
 */
class SettingsScreen(
    private val root: View,
    private val settings: Settings,
    private val timing: () -> Int,
    private val lessMotion: () -> Boolean,
    serif: Typeface,
    plain: Typeface,
    bold: Typeface,
    openTiming: () -> Unit,
    openLine: () -> Unit,
    motionChanged: () -> Unit,
    saveProgress: () -> Unit,
    putBack: () -> Unit,
) {
    private val context = root.context

    init {
        root.setTypefaces(
            mapOf(
                serif to listOf(R.id.settings_title),
                plain to listOf(
                    R.id.speed_about_text, R.id.bluetooth_about_text, R.id.less_motion_about_text,
                    R.id.speed_up_about_text, R.id.hold_about_text, R.id.licences_text, R.id.progress_about_text,
                ),
                bold to listOf(
                    R.id.speed_up_label, R.id.hold_label, R.id.speed_label, R.id.speed_slow,
                    R.id.speed_normal, R.id.speed_fast, R.id.timing_label, R.id.timing_value,
                    R.id.line_label, R.id.line_value, R.id.bluetooth_label, R.id.less_motion_label,
                    R.id.licences_label, R.id.progress_label, R.id.save_progress, R.id.put_back,
                ),
            ),
        )

        val timingRow = root.findViewById<View>(R.id.timing_row)
        timingRow.accessibilityDelegate = AsButton
        timingRow.setOnClickListener { openTiming() }

        val lineRow = root.findViewById<View>(R.id.line_row)
        lineRow.accessibilityDelegate = AsButton
        lineRow.setOnClickListener { openLine() }

        root.findViewById<ChoicesView>(R.id.speed_choices).onPress { settings.speed = SongSpeed.entries[it] }
        root.setUpAbout(R.id.speed_about, R.id.speed_about_text)

        root.findViewById<Switch>(R.id.speed_up).setOnCheckedChangeListener { _, checked ->
            if (checked != settings.speedUp) settings.speedUp = checked
        }
        root.setUpAbout(R.id.speed_up_about, R.id.speed_up_about_text)
        root.findViewById<Switch>(R.id.hold_notes).setOnCheckedChangeListener { _, checked ->
            if (checked != settings.holdLongNotes) settings.holdLongNotes = checked
        }
        root.setUpAbout(R.id.hold_about, R.id.hold_about_text)

        val bluetooth = root.findViewById<Switch>(R.id.bluetooth_mode)
        bluetooth.setOnCheckedChangeListener { _, checked ->
            if (checked != settings.bluetoothMode) settings.bluetoothMode = checked
        }
        root.setUpAbout(R.id.bluetooth_about, R.id.bluetooth_about_text)

        val lessMotionSwitch = root.findViewById<Switch>(R.id.less_motion)
        // On a change, not a click: a swipe sends no click. Setting the switch to what is in use, as
        // `refresh` does, stores nothing, so the phone's "Remove animations" still counts
        lessMotionSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked != lessMotion()) {
                settings.setLessMotion(checked)
                root.giveOnPress(!checked)
                motionChanged()
            }
        }
        root.setUpAbout(R.id.less_motion_about, R.id.less_motion_about_text)

        root.setUpAbout(R.id.progress_about, R.id.progress_about_text)
        root.findViewById<View>(R.id.save_progress).setOnClickListener { saveProgress() }
        root.findViewById<View>(R.id.put_back).setOnClickListener { putBack() }

        // Music and licences: a row that opens its text, like the (i) buttons
        val licencesRow = root.findViewById<View>(R.id.licences_row)
        val chevron = root.findViewById<ImageView>(R.id.licences_chevron)
        licencesRow.contentDescription = context.getString(R.string.music_licences)
        licencesRow.accessibilityDelegate = AsButton
        root.setUpAbout(R.id.licences_row, R.id.licences_text) { open -> chevron.rotation = if (open) 270f else 90f }
    }

    /** The Timing and red line height rows are off until the pictures are there: their screens show them. */
    fun allowPictures(allowed: Boolean) {
        root.findViewById<View>(R.id.timing_row).isEnabled = allowed
        root.findViewById<View>(R.id.line_row).isEnabled = allowed
    }

    /** The Timing row shows the value in use now; called when Settings opens and the output changes. */
    fun refreshTiming() {
        val row = root.findViewById<View>(R.id.timing_row)
        val ms = timing()
        root.findViewById<TextView>(R.id.timing_value).text = context.getString(R.string.timing_value, ms)
        row.contentDescription = context.getString(R.string.timing_row, ms)
    }

    /** Fills the Settings screen with the stored values; called when it opens. */
    fun refresh() {
        root.findViewById<ChoicesView>(R.id.speed_choices).mark(settings.speed.ordinal)
        val height = context.getString(settings.lineHeight.word)
        root.findViewById<TextView>(R.id.line_value).text = height
        root.findViewById<View>(R.id.line_row).contentDescription = context.getString(R.string.line_row, height)
        root.findViewById<Switch>(R.id.speed_up).isChecked = settings.speedUp
        root.findViewById<Switch>(R.id.hold_notes).isChecked = settings.holdLongNotes
        root.findViewById<Switch>(R.id.bluetooth_mode).isChecked = settings.bluetoothMode
        root.findViewById<Switch>(R.id.less_motion).isChecked = lessMotion()
        refreshTiming()
    }
}
