package dev.roelstevens.musikeys

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** One best percentage in a progress file. */
data class FileBest(val song: String, val percent: Int)

/** One best round in a progress file; a null speed was not kept by an older version. */
data class FileRound(val song: String, val round: Int, val speed: Int?)

/** A setting in a progress file, with its type checked before anything is restored. */
sealed interface FileSetting {
    val key: String
    val text: String
}

data class BooleanFileSetting(override val key: String, val value: Boolean) : FileSetting {
    override val text get() = value.toString()
}

data class IntFileSetting(override val key: String, val value: Int) : FileSetting {
    override val text get() = value.toString()
}

/** The contents of the plain-text progress file. */
data class ProgressFile(
    val best: List<FileBest> = emptyList(),
    val rounds: List<FileRound> = emptyList(),
    val opened: List<String> = emptyList(),
    val settings: List<FileSetting> = emptyList(),
    val plays: List<Play> = emptyList(),
) {
    companion object {
        const val HEADER = "MusiKeys progress 1"

        /** The file as text. Records stand sorted, except plays, which keep their order. */
        fun serialize(file: ProgressFile): String {
            val lines = mutableListOf(HEADER)
            for (best in file.best.sortedBy { it.song }) {
                lines += listOf("best", best.song, best.percent.toString()).joinToString("\t")
            }
            for (round in file.rounds.sortedBy { it.song }) {
                lines += listOf("round", round.song, round.round.toString(), round.speed?.toString() ?: "-")
                    .joinToString("\t")
            }
            for (id in file.opened.sorted()) lines += listOf("opened", id).joinToString("\t")
            for (setting in file.settings.sortedBy { it.key }) {
                lines += listOf("setting", setting.key, setting.text).joinToString("\t")
            }
            for (play in file.plays) lines += "play\t${play.line()}"
            lines += "end"
            return lines.joinToString("\n", postfix = "\n")
        }

        /** Parses and checks the whole file. Null means that nothing may be restored from it. */
        fun parse(text: String): ProgressFile? {
            val lines = text.split('\n').let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }
            if (lines.size < 2 || lines.first() != HEADER || lines.last() != "end") return null
            if (lines.any { it.isEmpty() }) return null

            val best = mutableListOf<FileBest>()
            val rounds = mutableListOf<FileRound>()
            val opened = mutableListOf<String>()
            val settings = mutableListOf<FileSetting>()
            val plays = mutableListOf<Play>()
            for (line in lines.subList(1, lines.lastIndex)) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "best" -> {
                        if (parts.size != 3 || parts[1].isEmpty()) return null
                        val percent = parts[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
                        best += FileBest(parts[1], percent)
                    }
                    "round" -> {
                        if (parts.size != 4 || parts[1].isEmpty()) return null
                        val round = parts[2].toIntOrNull()?.takeIf { it >= 1 } ?: return null
                        val speed = if (parts[3] == "-") null else {
                            parts[3].toIntOrNull()?.takeIf { it in 1..200 } ?: return null
                        }
                        rounds += FileRound(parts[1], round, speed)
                    }
                    "opened" -> {
                        if (parts.size != 2 || parts[1].isEmpty()) return null
                        opened += parts[1]
                    }
                    "setting" -> {
                        if (parts.size != 3) return null
                        settings += parseSetting(parts[1], parts[2]) ?: return null
                    }
                    "play" -> {
                        if (parts.size != 9) return null
                        val play = Play.of(parts.drop(1).joinToString("\t")) ?: return null
                        if (play.speed !in 1..200 || !validTime(play.at)) return null
                        plays += play
                    }
                    else -> return null
                }
            }
            return ProgressFile(best, rounds, opened, settings, plays)
        }

        private fun validTime(value: String) = try {
            OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            true
        } catch (_: DateTimeParseException) {
            false
        }

        private fun parseSetting(key: String, value: String): FileSetting? {
            if (key in BOOLEAN_KEYS) {
                if (value != "true" && value != "false") return null
                return BooleanFileSetting(key, value.toBoolean())
            }
            val number = value.toIntOrNull() ?: return null
            val valid = when {
                key == Settings.SONG_SORT -> number in SongSort.entries.indices
                key == Settings.LINE_HEIGHT -> number in LineHeight.entries.indices
                key == Settings.SPEED -> SongSpeed.entries.any { it.percent == number }
                key == Settings.TIMING || key == Settings.TIMING_BLUETOOTH -> number in -500..500
                key.startsWith(SPEED_PREFIX) && key.length > SPEED_PREFIX.length ->
                    SongSpeed.entries.any { it.percent == number }
                else -> return null
            }
            return if (valid) IntFileSetting(key, number) else null
        }
    }
}

/** The progress kept on the phone, before or after a file is put back. */
data class ProgressState(
    val best: Map<String, Int> = emptyMap(),
    val rounds: Map<String, BestRound> = emptyMap(),
    val opened: Set<String> = emptySet(),
    val plays: List<Play> = emptyList(),
)

/** A phone snapshot as a file, with the chosen settings supplied separately. */
fun progressFileOf(state: ProgressState, settings: List<FileSetting>) = ProgressFile(
    best = state.best.map { (id, percent) -> FileBest(id, percent) },
    rounds = state.rounds.map { (id, round) -> FileRound(id, round.round, round.speed) },
    opened = state.opened.toList(),
    settings = settings,
    plays = state.plays,
)

/**
 * Keeps the better of phone and file. Songs this version does not know keep their plays, but no best result,
 * unlock or per-song setting is applied to them. Exact plays already on the phone are not added again.
 */
fun mergeProgress(current: ProgressState, file: ProgressFile, knownSongs: Set<String>): ProgressState {
    val best = current.best.toMutableMap()
    for (record in file.best) {
        if (record.song !in knownSongs) continue
        best[record.song] = maxOf(best[record.song] ?: 0, record.percent)
    }

    val rounds = current.rounds.toMutableMap()
    for (record in file.rounds) {
        if (record.song !in knownSongs) continue
        val stored = rounds[record.song] ?: BestRound(1, null)
        rounds[record.song] = if (record.speed != null) {
            bestRound(stored, record.round, record.speed)
        } else if (record.round > stored.round) {
            BestRound(record.round, null)
        } else {
            stored
        }
    }

    // Match each phone copy once; extra identical lines in the file are rounds still to add
    val remaining = current.plays.groupingBy { it }.eachCount().toMutableMap()
    val missing = file.plays.filter { play ->
        val left = remaining[play] ?: 0
        if (left == 0) return@filter true
        remaining[play] = left - 1
        false
    }
    return ProgressState(
        best = best,
        rounds = rounds,
        opened = current.opened + file.opened.filter { it in knownSongs },
        plays = current.plays + missing,
    )
}

private val BOOLEAN_KEYS = setOf(
    Settings.GROUP_BY_DIFFICULTY,
    Settings.SPEED_UP,
    Settings.HOLD_LONG_NOTES,
    Settings.BLUETOOTH_MODE,
    Settings.LESS_MOTION,
)

private const val SPEED_PREFIX = "speed_"

/** The settings the player chose, as canonical file values. [keys] is the preference store's key set. */
fun fileSettings(settings: Settings, keys: Set<String>): List<FileSetting> {
    val file = mutableListOf<FileSetting>()
    if (Settings.SONG_SORT in keys) file += IntFileSetting(Settings.SONG_SORT, settings.songSort.ordinal)
    if (Settings.GROUP_BY_DIFFICULTY in keys) {
        file += BooleanFileSetting(Settings.GROUP_BY_DIFFICULTY, settings.groupByDifficulty)
    }
    if (Settings.SPEED_UP in keys) file += BooleanFileSetting(Settings.SPEED_UP, settings.speedUp)
    if (Settings.HOLD_LONG_NOTES in keys) {
        file += BooleanFileSetting(Settings.HOLD_LONG_NOTES, settings.holdLongNotes)
    }
    if (Settings.SPEED in keys) file += IntFileSetting(Settings.SPEED, settings.speed.percent)
    if (Settings.LINE_HEIGHT in keys) file += IntFileSetting(Settings.LINE_HEIGHT, settings.lineHeight.ordinal)
    if (Settings.TIMING in keys) file += IntFileSetting(Settings.TIMING, settings.timingMs)
    if (Settings.TIMING_BLUETOOTH in keys) {
        file += IntFileSetting(Settings.TIMING_BLUETOOTH, settings.timingBluetoothMs)
    }
    if (Settings.BLUETOOTH_MODE in keys) {
        file += BooleanFileSetting(Settings.BLUETOOTH_MODE, settings.bluetoothMode)
    }
    if (Settings.LESS_MOTION in keys) {
        file += BooleanFileSetting(Settings.LESS_MOTION, settings.lessMotion(false))
    }
    for (key in keys) {
        // speed_up is a global key, not the speed of a song called "up"
        if (key == Settings.SPEED_UP || !key.startsWith(SPEED_PREFIX) || key.length == SPEED_PREFIX.length) continue
        val id = key.substring(SPEED_PREFIX.length)
        file += IntFileSetting(key, settings.speedOf(id).percent)
    }
    return file
}

/** Replaces only the settings present in the file. Unknown songs keep their records in the source file. */
fun restoreFileSettings(settings: Settings, file: List<FileSetting>, knownSongs: Set<String>) {
    for (setting in file) {
        when (setting) {
            is BooleanFileSetting -> when (setting.key) {
                Settings.GROUP_BY_DIFFICULTY -> settings.groupByDifficulty = setting.value
                Settings.SPEED_UP -> settings.speedUp = setting.value
                Settings.HOLD_LONG_NOTES -> settings.holdLongNotes = setting.value
                Settings.BLUETOOTH_MODE -> settings.bluetoothMode = setting.value
                Settings.LESS_MOTION -> settings.setLessMotion(setting.value)
            }
            is IntFileSetting -> when (setting.key) {
                Settings.SONG_SORT -> settings.songSort = SongSort.entries[setting.value]
                Settings.LINE_HEIGHT -> settings.lineHeight = LineHeight.entries[setting.value]
                Settings.SPEED -> settings.speed = SongSpeed.entries.first { it.percent == setting.value }
                Settings.TIMING -> settings.timingMs = setting.value
                Settings.TIMING_BLUETOOTH -> settings.timingBluetoothMs = setting.value
                else -> {
                    if (!setting.key.startsWith(SPEED_PREFIX)) continue
                    val id = setting.key.substring(SPEED_PREFIX.length)
                    if (id in knownSongs) {
                        settings.setSpeedOf(id, SongSpeed.entries.first { it.percent == setting.value })
                    }
                }
            }
        }
    }
}

/** The name Android's save screen suggests for a file made on [date]. */
fun progressFileName(date: LocalDate): String =
    "musikeys-progress-${date.format(DateTimeFormatter.ISO_LOCAL_DATE)}.txt"
