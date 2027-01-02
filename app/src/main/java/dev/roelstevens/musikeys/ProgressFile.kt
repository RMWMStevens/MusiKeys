package dev.roelstevens.musikeys

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.StringWriter
import java.io.Writer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

internal const val MAX_PROGRESS_FILE_BYTES = 20 * 1024 * 1024

/** Reads at most 20 MB; null means that the file is too large to be a progress file. */
internal fun readProgressText(stream: InputStream): String? {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = stream.read(buffer)
        if (count < 0) break
        if (bytes.size() + count > MAX_PROGRESS_FILE_BYTES) return null
        bytes.write(buffer, 0, count)
    }
    return bytes.toString(Charsets.UTF_8.name())
}

/** The contents of the plain-text progress file. */
data class ProgressFile(
    val best: Map<String, Int> = emptyMap(),
    val rounds: Map<String, BestRound> = emptyMap(),
    val opened: Set<String> = emptySet(),
    val plays: List<Play> = emptyList(),
    val settings: Map<String, Any> = emptyMap(),
) {
    companion object {
        const val HEADER = "MusiKeys progress 1"

        /** Twice Normal speed is the fastest round the app can play. */
        private const val MAX_FILE_SPEED = 200

        /** The file as text. Records stand sorted, except plays, which keep their order. */
        fun serialize(file: ProgressFile): String {
            val text = StringWriter()
            writeTo(file, text)
            return text.toString()
        }

        /** Writes the same records as UTF-8, without retaining the complete file. */
        fun writeTo(file: ProgressFile, output: OutputStream) {
            val writer = OutputStreamWriter(output, Charsets.UTF_8)
            writeTo(file, writer)
            writer.flush()
        }

        private fun writeTo(file: ProgressFile, writer: Writer) {
            fun line(vararg parts: String) {
                for ((index, part) in parts.withIndex()) {
                    if (index > 0) writer.write("\t")
                    writer.write(part)
                }
                writer.write("\n")
            }

            line(HEADER)
            for ((song, percent) in file.best.entries.sortedBy { it.key }) {
                line("best", song, percent.toString())
            }
            for ((song, round) in file.rounds.entries.sortedBy { it.key }) {
                line("round", song, round.round.toString(), round.speed?.toString() ?: "-")
            }
            for (id in file.opened.sorted()) line("opened", id)
            for ((key, value) in file.settings.entries.sortedBy { it.key }) {
                line("setting", key, value.toString())
            }
            for (play in file.plays) {
                line(
                    "play", play.at, play.song, play.speed.toString(), play.round.toString(),
                    play.hits.toString(), play.total.toString(), play.ms.toString(), play.reason.name,
                )
            }
            line("end")
        }

        /** Parses and checks the whole file. Null means that nothing may be restored from it. */
        fun parse(text: String): ProgressFile? {
            val lines = text.split('\n').let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }
            if (lines.size < 2 || lines.first() != HEADER || lines.last() != "end") return null
            if (lines.any { it.isEmpty() }) return null

            val best = mutableMapOf<String, Int>()
            val rounds = mutableMapOf<String, BestRound>()
            val opened = mutableSetOf<String>()
            val settings = mutableMapOf<String, Any>()
            val plays = mutableListOf<Play>()
            for (line in lines.subList(1, lines.lastIndex)) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "best" -> {
                        if (parts.size != 3 || parts[1].isEmpty() || parts[1] in best) return null
                        val percent = parts[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
                        best[parts[1]] = percent
                    }
                    "round" -> {
                        if (parts.size != 4 || parts[1].isEmpty() || parts[1] in rounds) return null
                        val round = parts[2].toIntOrNull()?.takeIf { it >= 1 } ?: return null
                        val speed = if (parts[3] == "-") null else {
                            parts[3].toIntOrNull()?.takeIf { it in 1..MAX_FILE_SPEED } ?: return null
                        }
                        rounds[parts[1]] = BestRound(round, speed)
                    }
                    "opened" -> {
                        if (parts.size != 2 || parts[1].isEmpty()) return null
                        opened += parts[1]
                    }
                    "setting" -> {
                        if (parts.size != 3 || parts[1] in settings) return null
                        settings[parts[1]] = parseSetting(parts[1], parts[2]) ?: return null
                    }
                    "play" -> {
                        if (parts.size != 9) return null
                        val play = Play.of(parts.drop(1).joinToString("\t")) ?: return null
                        if (play.speed !in 1..MAX_FILE_SPEED || !validTime(play.at)) return null
                        plays += play
                    }
                    else -> return null
                }
            }
            return ProgressFile(
                best = best,
                rounds = rounds,
                opened = opened,
                plays = plays,
                settings = settings,
            )
        }

        private fun validTime(value: String) = try {
            OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            true
        } catch (_: DateTimeParseException) {
            false
        }

        private fun parseSetting(key: String, value: String): Any? {
            SETTING_RULES[key]?.let { return it.parse(value) }
            if (SongSpeedRule.id(key) == null) return null
            return SongSpeedRule.parse(value)
        }
    }
}

/**
 * Keeps the better of phone and file. Songs this version does not know keep their plays, but no best result,
 * unlock or per-song setting is applied to them. Exact plays already on the phone are not added again.
 */
fun mergeProgress(current: ProgressFile, file: ProgressFile, knownSongs: Set<String>): ProgressFile {
    val best = current.best.toMutableMap()
    for ((song, percent) in file.best) {
        if (song !in knownSongs) continue
        best[song] = maxOf(best[song] ?: 0, percent)
    }

    val rounds = current.rounds.toMutableMap()
    for ((song, record) in file.rounds) {
        if (song !in knownSongs) continue
        val stored = rounds[song] ?: BestRound(1, null)
        rounds[song] = if (record.speed != null) {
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
    return ProgressFile(
        best = best,
        rounds = rounds,
        opened = current.opened + file.opened.filter { it in knownSongs },
        plays = current.plays + missing,
        settings = current.settings,
    )
}

/** Reads the preference keys into one progress snapshot. */
fun readProgressFile(results: Map<String, *>, opened: Map<String, *>, plays: List<Play>): ProgressFile {
    val best = mutableMapOf<String, Int>()
    val numbers = mutableMapOf<String, Int>()
    val speeds = mutableMapOf<String, Int>()
    for ((key, value) in results) {
        when {
            key.startsWith("round_speed_") -> speeds[key.removePrefix("round_speed_")] = value as Int
            key.startsWith("round_") -> numbers[key.removePrefix("round_")] = value as Int
            else -> best[key] = value as Int
        }
    }
    val rounds = (numbers.keys + speeds.keys).associateWith { id ->
        BestRound(numbers[id] ?: 1, speeds[id]?.takeIf { it > 0 })
    }
    return ProgressFile(
        best = best,
        rounds = rounds,
        opened = opened.filterValues { it == true }.keys,
        plays = plays,
    )
}

/** The stored result values that changed; a null speed removes its old key. */
fun changedResultValues(before: ProgressFile, after: ProgressFile): Map<String, Int?> {
    val changes = mutableMapOf<String, Int?>()
    for ((id, percent) in after.best) {
        if (before.best[id] != percent) changes[id] = percent
    }
    for ((id, round) in after.rounds) {
        val stored = before.rounds[id]
        if (stored?.round != round.round) changes["round_$id"] = round.round
        if (stored?.speed != round.speed) changes["round_speed_$id"] = round.speed
    }
    return changes
}

private data class SettingRule(
    val parse: (String) -> Any?,
    val export: (Settings) -> Any,
    val restore: (Settings, Any) -> Unit,
)

private fun booleanRule(
    export: (Settings) -> Boolean,
    restore: (Settings, Boolean) -> Unit,
) = SettingRule(
    parse = String::toBooleanStrictOrNull,
    export = export,
    restore = { settings, value -> restore(settings, value as Boolean) },
)

private fun intRule(
    parse: (String) -> Int?,
    export: (Settings) -> Int,
    restore: (Settings, Int) -> Unit,
) = SettingRule(
    parse = parse,
    export = export,
    restore = { settings, value -> restore(settings, value as Int) },
)

private fun parseSpeed(value: String) = value.toIntOrNull()?.takeIf { number ->
    SongSpeed.entries.any { it.percent == number }
}

private fun speedOfValue(value: Int) = SongSpeed.entries.first { it.percent == value }

private fun parseTiming(value: String) = value.toIntOrNull()?.takeIf { it in Settings.TIMING_RANGE }

private val SETTING_RULES = mapOf(
    Settings.SONG_SORT to intRule(
        parse = { it.toIntOrNull()?.takeIf { value -> value in SongSort.entries.indices } },
        export = { it.songSort.ordinal },
        restore = { settings, value -> settings.songSort = SongSort.entries[value] },
    ),
    Settings.GROUP_BY_DIFFICULTY to booleanRule(
        export = { it.groupByDifficulty },
        restore = { settings, value -> settings.groupByDifficulty = value },
    ),
    Settings.SPEED_UP to booleanRule(
        export = { it.speedUp },
        restore = { settings, value -> settings.speedUp = value },
    ),
    Settings.HOLD_LONG_NOTES to booleanRule(
        export = { it.holdLongNotes },
        restore = { settings, value -> settings.holdLongNotes = value },
    ),
    Settings.SPEED to intRule(
        parse = ::parseSpeed,
        export = { it.speed.percent },
        restore = { settings, value -> settings.speed = speedOfValue(value) },
    ),
    Settings.LINE_HEIGHT to intRule(
        parse = { it.toIntOrNull()?.takeIf { value -> value in LineHeight.entries.indices } },
        export = { it.lineHeight.ordinal },
        restore = { settings, value -> settings.lineHeight = LineHeight.entries[value] },
    ),
    Settings.TIMING to intRule(
        parse = ::parseTiming,
        export = { it.timingMs },
        restore = { settings, value -> settings.timingMs = value },
    ),
    Settings.TIMING_BLUETOOTH to intRule(
        parse = ::parseTiming,
        export = { it.timingBluetoothMs },
        restore = { settings, value -> settings.timingBluetoothMs = value },
    ),
    Settings.BLUETOOTH_MODE to booleanRule(
        export = { it.bluetoothMode },
        restore = { settings, value -> settings.bluetoothMode = value },
    ),
    Settings.LESS_MOTION to booleanRule(
        export = { it.lessMotion(false) },
        restore = { settings, value -> settings.setLessMotion(value) },
    ),
)

private const val SPEED_PREFIX = "speed_"

/** The one rule for speed_{id}: a canonical choice, read and written for that song. */
private object SongSpeedRule {
    fun id(key: String): String? {
        // speed_up is a global key, not the speed of a song called "up"
        if (key == Settings.SPEED_UP || !key.startsWith(SPEED_PREFIX)) return null
        return key.substring(SPEED_PREFIX.length).takeIf { it.isNotEmpty() }
    }

    fun parse(value: String) = parseSpeed(value)

    fun export(settings: Settings, id: String) = settings.speedOf(id).percent

    fun restore(settings: Settings, id: String, value: Any) {
        settings.setSpeedOf(id, speedOfValue(value as Int))
    }
}

/** The settings the player chose, as canonical file values. [keys] is the preference store's key set. */
fun fileSettings(settings: Settings, keys: Set<String>): Map<String, Any> {
    val file = mutableMapOf<String, Any>()
    for ((key, rule) in SETTING_RULES) {
        if (key in keys) file[key] = rule.export(settings)
    }
    for (key in keys) {
        val id = SongSpeedRule.id(key) ?: continue
        file[key] = SongSpeedRule.export(settings, id)
    }
    return file
}

/** Replaces only the settings present in the file. Unknown songs keep their records in the source file. */
fun restoreFileSettings(settings: Settings, file: Map<String, Any>, knownSongs: Set<String>) {
    for ((key, value) in file) {
        val rule = SETTING_RULES[key]
        if (rule != null) {
            rule.restore(settings, value)
            continue
        }
        val id = SongSpeedRule.id(key) ?: continue
        if (id in knownSongs) SongSpeedRule.restore(settings, id, value)
    }
}

/** The name Android's save screen suggests for a file made on [date]. */
fun progressFileName(date: LocalDate): String =
    "musikeys-progress-${date.format(DateTimeFormatter.ISO_LOCAL_DATE)}.txt"
