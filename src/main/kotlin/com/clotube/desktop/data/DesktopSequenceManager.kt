package com.clotube.desktop.data

import androidx.compose.runtime.mutableIntStateOf
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.model.DesktopMediaItem
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class SequenceEntryItem(
    val id: String = UUID.randomUUID().toString(),
    val orderIndex: Int,
    val title: String,
    val normalizedTitle: String,
    val releaseYear: Int = 0,
    val releaseDate: String = "",
    val phaseLabel: String? = null,
    val mediaType: WatchlistMediaType = WatchlistMediaType.MOVIE,
    val driveId: String? = null,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val posterUrl: String? = null
)

data class WatchSequence(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val studioLabel: String = "",
    val presetKey: String? = null,
    val items: List<SequenceEntryItem> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isDeleted: Boolean = false
)

data class WatchSequenceEnvelope(
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val sequences: MutableList<WatchSequence> = mutableListOf()
)

data class SequenceStepProgress(
    val item: SequenceEntryItem,
    val isWatched: Boolean,
    val matchedDriveMedia: DesktopMediaItem?
)

data class SequenceProgressSummary(
    val sequence: WatchSequence,
    val steps: List<SequenceStepProgress>,
    val watchedCount: Int,
    val totalCount: Int,
    val upNextStep: SequenceStepProgress?
)

object DesktopSequenceManager {
    private const val TMDB_TIMEOUT_MS = 4000
    private const val TMDB_FAST_TIMEOUT_MS = 2500
    private const val FALLBACK_TIMEOUT_MS = 4000
    private const val TOMBSTONE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
    private const val SEQUENCES_FILE_NAME = "sequences.json"

    private data class BuiltInEntrySpec(
        val title: String,
        val releaseYear: Int,
        val releaseDate: String,
        val imdbId: String,
        val phaseLabel: String,
        val aliases: List<String> = emptyList()
    )

    private data class BuiltInSlateSpec(
        val presetKey: String,
        val name: String,
        val studioLabel: String,
        val entries: List<BuiltInEntrySpec>,
        val excludedNormalizedTitles: Set<String> = emptySet()
    )

    private class LenientIntAdapter(private val defaultIfNull: Int?) : TypeAdapter<Int?>() {
        override fun write(out: JsonWriter, value: Int?) {
            if (value == null) out.nullValue() else out.value(value)
        }

        override fun read(reader: JsonReader): Int? {
            return when (reader.peek()) {
                JsonToken.NULL -> {
                    reader.nextNull()
                    defaultIfNull
                }
                JsonToken.NUMBER -> {
                    try {
                        reader.nextLong().toInt()
                    } catch (_: NumberFormatException) {
                        reader.nextDouble().toInt()
                    }
                }
                JsonToken.STRING -> {
                    runCatching { reader.nextString() }.getOrNull()?.trim()?.toIntOrNull() ?: defaultIfNull
                }
                else -> {
                    reader.skipValue()
                    defaultIfNull
                }
            }
        }
    }

    private class LenientLongAdapter(private val defaultIfNull: Long?) : TypeAdapter<Long?>() {
        override fun write(out: JsonWriter, value: Long?) {
            if (value == null) out.nullValue() else out.value(value)
        }

        override fun read(reader: JsonReader): Long? {
            return when (reader.peek()) {
                JsonToken.NULL -> {
                    reader.nextNull()
                    defaultIfNull
                }
                JsonToken.NUMBER -> {
                    try {
                        reader.nextLong()
                    } catch (_: NumberFormatException) {
                        reader.nextDouble().toLong()
                    }
                }
                JsonToken.STRING -> {
                    runCatching { reader.nextString() }.getOrNull()?.trim()?.toLongOrNull() ?: defaultIfNull
                }
                else -> {
                    reader.skipValue()
                    defaultIfNull
                }
            }
        }
    }

    private val gson = GsonBuilder()
        .setPrettyPrinting()
        .registerTypeAdapter(Int::class.javaPrimitiveType, LenientIntAdapter(0))
        .registerTypeAdapter(Int::class.javaObjectType, LenientIntAdapter(null))
        .registerTypeAdapter(Long::class.javaPrimitiveType, LenientLongAdapter(0L))
        .registerTypeAdapter(Long::class.javaObjectType, LenientLongAdapter(null))
        .create()

    private fun optInt(obj: JsonObject, key: String, default: Int = 0): Int {
        val el = obj.get(key) ?: return default
        if (el.isJsonNull || !el.isJsonPrimitive) return default
        val prim = el.asJsonPrimitive
        if (prim.isNumber) {
            return runCatching { prim.asLong.toInt() }.getOrElse {
                runCatching { prim.asDouble.toInt() }.getOrDefault(default)
            }
        }
        return if (prim.isString) {
            runCatching { prim.asString }.getOrNull()?.trim()?.toIntOrNull() ?: default
        } else {
            default
        }
    }

    private fun optString(obj: JsonObject, key: String): String {
        val el = obj.get(key) ?: return ""
        if (el.isJsonNull || !el.isJsonPrimitive) return ""
        val prim = el.asJsonPrimitive
        return if (prim.isString || prim.isNumber) {
            runCatching { prim.asString }.getOrNull()?.trim().orEmpty()
        } else {
            ""
        }
    }
    private val memoryCache = ConcurrentHashMap<String, MutableList<WatchSequence>>()
    private val profileLocks = ConcurrentHashMap<String, Any>()
    private val attemptedSequencePosterKeys = ConcurrentHashMap.newKeySet<String>()

    init {
        DesktopTmdbKeyManager.registerCacheInvalidator {
            invalidateTmdbBackedCaches()
        }
    }

    /**
     * Clears TMDB-derived negative/attempt tracking caches so sequence posters
     * and franchise lookups retry immediately after a TMDB credential change.
     */
    fun invalidateTmdbBackedCaches() {
        attemptedSequencePosterKeys.clear()
    }

    val sequenceRevision = mutableIntStateOf(0)

    private fun notifyMutation() {
        sequenceRevision.intValue++
    }

    private fun getProfileLock(email: String): Any =
        profileLocks.computeIfAbsent(DesktopProfileManager.sanitizeEmail(email)) { Any() }

    private fun getFile(email: String): File {
        val dir = DesktopProfileManager.getProfileDir(email)
        return File(dir, SEQUENCES_FILE_NAME)
    }

    private val builtInSlates: List<BuiltInSlateSpec> = listOf(
        BuiltInSlateSpec(
            presetKey = "mcu_release",
            name = "MCU Official Release Order",
            studioLabel = "Marvel Studios",
            excludedNormalizedTitles = setOf(
                "venom",
                "venom let there be carnage",
                "venom the last dance",
                "x men",
                "x2",
                "x men the last stand",
                "x men first class",
                "x men days of future past",
                "x men apocalypse",
                "dark phoenix",
                "logan",
                "deadpool",
                "deadpool 2",
                "morbius",
                "madame web",
                "kraven the hunter",
                "the amazing spider man",
                "the amazing spider man 2"
            ),
            entries = listOf(
                BuiltInEntrySpec("Iron Man", 2008, "2008-05-02", "tt0371746", "Phase 1"),
                BuiltInEntrySpec("The Incredible Hulk", 2008, "2008-06-13", "tt0800080", "Phase 1"),
                BuiltInEntrySpec("Iron Man 2", 2010, "2010-05-07", "tt1228705", "Phase 1"),
                BuiltInEntrySpec("Thor", 2011, "2011-05-06", "tt0800369", "Phase 1"),
                BuiltInEntrySpec("Captain America: The First Avenger", 2011, "2011-07-22", "tt0458339", "Phase 1"),
                BuiltInEntrySpec("The Avengers", 2012, "2012-05-04", "tt0848228", "Phase 1", listOf("Marvel's The Avengers", "Avengers Assemble")),
                BuiltInEntrySpec("Iron Man 3", 2013, "2013-05-03", "tt1300854", "Phase 2"),
                BuiltInEntrySpec("Thor: The Dark World", 2013, "2013-11-08", "tt1981115", "Phase 2"),
                BuiltInEntrySpec("Captain America: The Winter Soldier", 2014, "2014-04-04", "tt1843866", "Phase 2"),
                BuiltInEntrySpec("Guardians of the Galaxy", 2014, "2014-08-01", "tt2015381", "Phase 2"),
                BuiltInEntrySpec("Avengers: Age of Ultron", 2015, "2015-05-01", "tt2395427", "Phase 2"),
                BuiltInEntrySpec("Ant-Man", 2015, "2015-07-17", "tt0478970", "Phase 2"),
                BuiltInEntrySpec("Captain America: Civil War", 2016, "2016-05-06", "tt3498820", "Phase 3"),
                BuiltInEntrySpec("Doctor Strange", 2016, "2016-11-04", "tt1211837", "Phase 3"),
                BuiltInEntrySpec("Guardians of the Galaxy Vol. 2", 2017, "2017-05-05", "tt3896198", "Phase 3", listOf("Guardians of the Galaxy Vol 2")),
                BuiltInEntrySpec("Spider-Man: Homecoming", 2017, "2017-07-07", "tt2250912", "Phase 3"),
                BuiltInEntrySpec("Thor: Ragnarok", 2017, "2017-11-03", "tt3501632", "Phase 3"),
                BuiltInEntrySpec("Black Panther", 2018, "2018-02-16", "tt1825683", "Phase 3"),
                BuiltInEntrySpec("Avengers: Infinity War", 2018, "2018-04-27", "tt4154756", "Phase 3"),
                BuiltInEntrySpec("Ant-Man and the Wasp", 2018, "2018-07-06", "tt5095030", "Phase 3"),
                BuiltInEntrySpec("Captain Marvel", 2019, "2019-03-08", "tt4154664", "Phase 3"),
                BuiltInEntrySpec("Avengers: Endgame", 2019, "2019-04-26", "tt4154796", "Phase 3"),
                BuiltInEntrySpec("Spider-Man: Far From Home", 2019, "2019-07-02", "tt6320628", "Phase 3"),
                BuiltInEntrySpec("Black Widow", 2021, "2021-07-09", "tt3480822", "Phase 4"),
                BuiltInEntrySpec("Shang-Chi and the Legend of the Ten Rings", 2021, "2021-09-03", "tt9376612", "Phase 4"),
                BuiltInEntrySpec("Eternals", 2021, "2021-11-05", "tt9032400", "Phase 4"),
                BuiltInEntrySpec("Spider-Man: No Way Home", 2021, "2021-12-17", "tt10872600", "Phase 4"),
                BuiltInEntrySpec("Doctor Strange in the Multiverse of Madness", 2022, "2022-05-06", "tt9419884", "Phase 4"),
                BuiltInEntrySpec("Thor: Love and Thunder", 2022, "2022-07-08", "tt10648342", "Phase 4"),
                BuiltInEntrySpec("Black Panther: Wakanda Forever", 2022, "2022-11-11", "tt9114286", "Phase 4"),
                BuiltInEntrySpec("Ant-Man and the Wasp: Quantumania", 2023, "2023-02-17", "tt10954600", "Phase 5"),
                BuiltInEntrySpec("Guardians of the Galaxy Vol. 3", 2023, "2023-05-05", "tt6791350", "Phase 5", listOf("Guardians of the Galaxy Vol 3")),
                BuiltInEntrySpec("The Marvels", 2023, "2023-11-10", "tt10676048", "Phase 5"),
                BuiltInEntrySpec("Deadpool & Wolverine", 2024, "2024-07-26", "tt6263850", "Phase 5", listOf("Deadpool and Wolverine")),
                BuiltInEntrySpec("Captain America: Brave New World", 2025, "2025-02-14", "tt14513804", "Phase 5"),
                BuiltInEntrySpec("Thunderbolts*", 2025, "2025-05-02", "tt20969586", "Phase 5", listOf("Thunderbolts", "The New Avengers")),
                BuiltInEntrySpec("The Fantastic Four: First Steps", 2025, "2025-07-25", "tt10676052", "Phase 6", listOf("Fantastic Four: First Steps")),
                BuiltInEntrySpec("Spider-Man: Brand New Day", 2026, "2026-07-31", "tt22084616", "Phase 6"),
                BuiltInEntrySpec("Avengers: Doomsday", 2026, "2026-12-18", "tt21357150", "Phase 6")
            )
        ),
        BuiltInSlateSpec(
            presetKey = "star_wars_release",
            name = "Star Wars Official Release Order",
            studioLabel = "Lucasfilm",
            entries = listOf(
                BuiltInEntrySpec("Star Wars: Episode IV - A New Hope", 1977, "1977-05-25", "tt0076759", "Original Trilogy", listOf("Star Wars", "A New Hope", "Star Wars A New Hope")),
                BuiltInEntrySpec("Star Wars: Episode V - The Empire Strikes Back", 1980, "1980-05-21", "tt0080684", "Original Trilogy", listOf("The Empire Strikes Back", "Star Wars The Empire Strikes Back")),
                BuiltInEntrySpec("Star Wars: Episode VI - Return of the Jedi", 1983, "1983-05-25", "tt0086190", "Original Trilogy", listOf("Return of the Jedi", "Star Wars Return of the Jedi")),
                BuiltInEntrySpec("Star Wars: Episode I - The Phantom Menace", 1999, "1999-05-19", "tt0120915", "Prequel Trilogy", listOf("The Phantom Menace", "Star Wars The Phantom Menace")),
                BuiltInEntrySpec("Star Wars: Episode II - Attack of the Clones", 2002, "2002-05-16", "tt0121765", "Prequel Trilogy", listOf("Attack of the Clones", "Star Wars Attack of the Clones")),
                BuiltInEntrySpec("Star Wars: Episode III - Revenge of the Sith", 2005, "2005-05-19", "tt0121766", "Prequel Trilogy", listOf("Revenge of the Sith", "Star Wars Revenge of the Sith")),
                BuiltInEntrySpec("Star Wars: The Force Awakens", 2015, "2015-12-18", "tt2488496", "Sequel Trilogy", listOf("Star Wars: Episode VII - The Force Awakens", "The Force Awakens")),
                BuiltInEntrySpec("Rogue One: A Star Wars Story", 2016, "2016-12-16", "tt3748528", "Anthology", listOf("Rogue One")),
                BuiltInEntrySpec("Star Wars: The Last Jedi", 2017, "2017-12-15", "tt2527336", "Sequel Trilogy", listOf("Star Wars: Episode VIII - The Last Jedi", "The Last Jedi")),
                BuiltInEntrySpec("Solo: A Star Wars Story", 2018, "2018-05-25", "tt3778644", "Anthology", listOf("Solo")),
                BuiltInEntrySpec("Star Wars: The Rise of Skywalker", 2019, "2019-12-20", "tt2527338", "Sequel Trilogy", listOf("Star Wars: Episode IX - The Rise of Skywalker", "The Rise of Skywalker"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "wizarding_world_release",
            name = "Wizarding World Release Order",
            studioLabel = "Warner Bros.",
            entries = listOf(
                BuiltInEntrySpec("Harry Potter and the Sorcerer's Stone", 2001, "2001-11-16", "tt0241527", "Harry Potter", listOf("Harry Potter and the Philosopher's Stone", "Harry Potter and the Philosophers Stone")),
                BuiltInEntrySpec("Harry Potter and the Chamber of Secrets", 2002, "2002-11-15", "tt0295297", "Harry Potter"),
                BuiltInEntrySpec("Harry Potter and the Prisoner of Azkaban", 2004, "2004-06-04", "tt0304141", "Harry Potter"),
                BuiltInEntrySpec("Harry Potter and the Goblet of Fire", 2005, "2005-11-18", "tt0330373", "Harry Potter"),
                BuiltInEntrySpec("Harry Potter and the Order of the Phoenix", 2007, "2007-07-11", "tt0373889", "Harry Potter"),
                BuiltInEntrySpec("Harry Potter and the Half-Blood Prince", 2009, "2009-07-15", "tt0417741", "Harry Potter"),
                BuiltInEntrySpec("Harry Potter and the Deathly Hallows: Part 1", 2010, "2010-11-19", "tt0926084", "Harry Potter", listOf("Harry Potter and the Deathly Hallows Part 1")),
                BuiltInEntrySpec("Harry Potter and the Deathly Hallows: Part 2", 2011, "2011-07-15", "tt1201607", "Harry Potter", listOf("Harry Potter and the Deathly Hallows Part 2")),
                BuiltInEntrySpec("Fantastic Beasts and Where to Find Them", 2016, "2016-11-18", "tt3183660", "Fantastic Beasts"),
                BuiltInEntrySpec("Fantastic Beasts: The Crimes of Grindelwald", 2018, "2018-11-16", "tt4123430", "Fantastic Beasts"),
                BuiltInEntrySpec("Fantastic Beasts: The Secrets of Dumbledore", 2022, "2022-04-15", "tt4123432", "Fantastic Beasts")
            )
        ),
        BuiltInSlateSpec(
            presetKey = "john_wick_release",
            name = "John Wick Official Release Order",
            studioLabel = "Lionsgate",
            entries = listOf(
                BuiltInEntrySpec("John Wick", 2014, "2014-10-24", "tt2911666", "John Wick"),
                BuiltInEntrySpec("John Wick: Chapter 2", 2017, "2017-02-10", "tt4425200", "John Wick", listOf("John Wick Chapter 2", "John Wick 2")),
                BuiltInEntrySpec("John Wick: Chapter 3 – Parabellum", 2019, "2019-05-17", "tt6146586", "John Wick", listOf("John Wick: Chapter 3 - Parabellum", "John Wick Chapter 3", "John Wick 3")),
                BuiltInEntrySpec("John Wick: Chapter 4", 2023, "2023-03-24", "tt10366206", "John Wick", listOf("John Wick Chapter 4", "John Wick 4")),
                BuiltInEntrySpec("From the World of John Wick: Ballerina", 2025, "2025-06-06", "tt7181546", "Spin-Off", listOf("Ballerina"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "mission_impossible_release",
            name = "Mission: Impossible Official Release Order",
            studioLabel = "Paramount",
            entries = listOf(
                BuiltInEntrySpec("Mission: Impossible", 1996, "1996-05-22", "tt0117060", "Mission: Impossible"),
                BuiltInEntrySpec("Mission: Impossible 2", 2000, "2000-05-24", "tt0120755", "Mission: Impossible", listOf("Mission: Impossible II")),
                BuiltInEntrySpec("Mission: Impossible III", 2006, "2006-05-05", "tt0317919", "Mission: Impossible", listOf("Mission: Impossible 3")),
                BuiltInEntrySpec("Mission: Impossible - Ghost Protocol", 2011, "2011-12-21", "tt1229238", "Mission: Impossible", listOf("Mission: Impossible – Ghost Protocol")),
                BuiltInEntrySpec("Mission: Impossible - Rogue Nation", 2015, "2015-07-31", "tt2381249", "Mission: Impossible", listOf("Mission: Impossible – Rogue Nation")),
                BuiltInEntrySpec("Mission: Impossible - Fallout", 2018, "2018-07-27", "tt4912910", "Mission: Impossible", listOf("Mission: Impossible – Fallout")),
                BuiltInEntrySpec("Mission: Impossible - Dead Reckoning Part One", 2023, "2023-07-12", "tt9603212", "Mission: Impossible", listOf("Mission: Impossible - Dead Reckoning", "Mission: Impossible – Dead Reckoning Part One")),
                BuiltInEntrySpec("Mission: Impossible - The Final Reckoning", 2025, "2025-05-23", "tt9603208", "Mission: Impossible", listOf("Mission: Impossible – The Final Reckoning"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "dark_knight_release",
            name = "The Dark Knight Trilogy Release Order",
            studioLabel = "Warner Bros.",
            entries = listOf(
                BuiltInEntrySpec("Batman Begins", 2005, "2005-06-15", "tt0372784", "The Dark Knight Trilogy"),
                BuiltInEntrySpec("The Dark Knight", 2008, "2008-07-18", "tt0468569", "The Dark Knight Trilogy"),
                BuiltInEntrySpec("The Dark Knight Rises", 2012, "2012-07-20", "tt1345836", "The Dark Knight Trilogy")
            )
        ),
        BuiltInSlateSpec(
            presetKey = "lotr_release",
            name = "The Lord of the Rings Release Order",
            studioLabel = "New Line",
            entries = listOf(
                BuiltInEntrySpec("The Lord of the Rings: The Fellowship of the Ring", 2001, "2001-12-19", "tt0120737", "Middle-earth", listOf("The Fellowship of the Ring")),
                BuiltInEntrySpec("The Lord of the Rings: The Two Towers", 2002, "2002-12-18", "tt0167261", "Middle-earth", listOf("The Two Towers")),
                BuiltInEntrySpec("The Lord of the Rings: The Return of the King", 2003, "2003-12-17", "tt0167260", "Middle-earth", listOf("The Return of the King"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "dhurandhar_release",
            name = "Dhurandhar Official Release Order",
            studioLabel = "Jio Studios",
            excludedNormalizedTitles = setOf(
                "dhurandhar the shooter",
                "dhurandhar bhatawdekar",
                "dhurandhar no1",
                "dhurandhar no 1"
            ),
            entries = listOf(
                BuiltInEntrySpec("Dhurandhar", 2025, "2025-12-05", "", "Dhurandhar"),
                BuiltInEntrySpec(
                    "Dhurandhar: The Revenge",
                    2026,
                    "2026-03-19",
                    "",
                    "Dhurandhar",
                    listOf("Dhurandhar 2", "Dhurandhar Part 2")
                )
            )
        ),
        BuiltInSlateSpec(
            presetKey = "kgf_release",
            name = "K.G.F Official Release Order",
            studioLabel = "Hombale Films",
            entries = listOf(
                BuiltInEntrySpec("K.G.F: Chapter 1", 2018, "2018-12-21", "", "K.G.F", listOf("KGF Chapter 1", "K.G.F Chapter 1", "KGF 1")),
                BuiltInEntrySpec("K.G.F: Chapter 2", 2022, "2022-04-14", "", "K.G.F", listOf("KGF Chapter 2", "K.G.F Chapter 2", "KGF 2"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "baahubali_release",
            name = "Baahubali Official Release Order",
            studioLabel = "Arka Media Works",
            entries = listOf(
                BuiltInEntrySpec("Baahubali: The Beginning", 2015, "2015-07-10", "", "Baahubali", listOf("Bahubali: The Beginning", "Baahubali 1", "Bahubali 1")),
                BuiltInEntrySpec("Baahubali 2: The Conclusion", 2017, "2017-04-28", "", "Baahubali", listOf("Bahubali 2: The Conclusion", "Baahubali 2", "Bahubali 2"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "pushpa_release",
            name = "Pushpa Official Release Order",
            studioLabel = "Mythri Movie Makers",
            entries = listOf(
                BuiltInEntrySpec("Pushpa: The Rise", 2021, "2021-12-17", "", "Pushpa", listOf("Pushpa: The Rise - Part 1", "Pushpa 1", "Pushpa")),
                BuiltInEntrySpec("Pushpa 2: The Rule", 2024, "2024-12-05", "", "Pushpa", listOf("Pushpa: The Rule - Part 2", "Pushpa 2"))
            )
        ),
        BuiltInSlateSpec(
            presetKey = "drishyam_release",
            name = "Drishyam Official Release Order",
            studioLabel = "Panorama Studios",
            entries = listOf(
                BuiltInEntrySpec("Drishyam", 2015, "2015-07-31", "", "Drishyam"),
                BuiltInEntrySpec("Drishyam 2", 2022, "2022-11-18", "", "Drishyam")
            )
        ),
        BuiltInSlateSpec(
            presetKey = "stree_release",
            name = "Stree Official Release Order",
            studioLabel = "Maddock Films",
            entries = listOf(
                BuiltInEntrySpec("Stree", 2018, "2018-08-31", "", "Stree"),
                BuiltInEntrySpec("Stree 2", 2024, "2024-08-15", "", "Stree", listOf("Stree 2: Sarkate Ka Aatank"))
            )
        )
    )

    private fun slateToWatchSequence(spec: BuiltInSlateSpec, freshIds: Boolean = false): WatchSequence {
        val entries = spec.entries.mapIndexed { idx, entry ->
            SequenceEntryItem(
                id = if (freshIds) UUID.randomUUID().toString() else "${spec.presetKey}_${idx + 1}",
                orderIndex = idx + 1,
                title = entry.title,
                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(entry.title)
                    .ifBlank { DesktopWatchlistManager.normalizeTitle(entry.title) },
                releaseYear = entry.releaseYear,
                releaseDate = entry.releaseDate,
                phaseLabel = entry.phaseLabel,
                mediaType = WatchlistMediaType.MOVIE,
                imdbId = entry.imdbId
            )
        }
        return WatchSequence(
            id = if (freshIds) UUID.randomUUID().toString() else spec.presetKey,
            name = spec.name,
            studioLabel = spec.studioLabel,
            presetKey = spec.presetKey,
            items = entries
        )
    }

    /**
     * Tier 1: Returns all built-in official production-house release-order slates.
     */
    fun getBuiltInPresets(): List<WatchSequence> = builtInSlates.map { slateToWatchSequence(it, freshIds = false) }

    private fun entryMatchesBuiltInSpec(item: SequenceEntryItem, spec: BuiltInEntrySpec): Boolean {
        val itemImdb = item.imdbId?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (itemImdb != null && spec.imdbId.isNotBlank() && itemImdb == spec.imdbId.lowercase()) {
            return true
        }
        val itemCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(item.title)
            .ifBlank { item.normalizedTitle }
            .ifBlank { DesktopWatchlistManager.normalizeTitle(item.title) }
        if (itemCatalogNorm.isBlank()) return false

        val specNames = listOf(spec.title) + spec.aliases
        val specNormalizedSet = specNames.mapNotNull { candidate ->
            DesktopDriveCatalogMatcher.normalizeTitle(candidate)
                .ifBlank { DesktopWatchlistManager.normalizeTitle(candidate) }
                .takeIf { it.isNotBlank() }
        }.toSet()
        if (itemCatalogNorm !in specNormalizedSet) return false

        return item.releaseYear <= 0 || abs(item.releaseYear - spec.releaseYear) <= 1
    }

    /**
     * Tier 1: Detects if a single title/IMDb ID matches an official built-in studio release slate.
     * Matches by IMDb ID first, then exact entry/alias match, then normalized franchise root title.
     */
    fun findMatchingStudioSlate(
        title: String,
        imdbId: String? = null
    ): WatchSequence? {
        val cleanImdb = imdbId?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (cleanImdb != null) {
            builtInSlates.firstOrNull { spec ->
                spec.entries.any { it.imdbId.equals(cleanImdb, ignoreCase = true) }
            }?.let { return slateToWatchSequence(it, freshIds = false) }
        }

        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return null

        val probe = SequenceEntryItem(
            orderIndex = 1,
            title = cleanTitle,
            normalizedTitle = normalizeEntryTitle(cleanTitle),
            imdbId = cleanImdb
        )
        for (spec in builtInSlates) {
            val norm = DesktopDriveCatalogMatcher.normalizeTitle(cleanTitle).ifBlank { probe.normalizedTitle }
            if (norm in spec.excludedNormalizedTitles) continue
            if (spec.entries.any { entryMatchesBuiltInSpec(probe, it) }) {
                return slateToWatchSequence(spec, freshIds = false)
            }
        }

        val normTitle = DesktopDriveCatalogMatcher.normalizeTitle(cleanTitle).ifBlank { normalizeEntryTitle(cleanTitle) }
        val rootNorm = DesktopDriveCatalogMatcher.normalizeTitle(extractBaseFranchiseName(cleanTitle))
        val franchisePrefixes = mapOf(
            "john wick" to "john_wick_release",
            "mission impossible" to "mission_impossible_release",
            "lord of the rings" to "lotr_release",
            "the lord of the rings" to "lotr_release",
            "harry potter" to "wizarding_world_release",
            "fantastic beasts" to "wizarding_world_release",
            "star wars" to "star_wars_release"
        )
        val matchedPresetKey = franchisePrefixes.entries.firstOrNull { (prefix, _) ->
            normTitle == prefix || normTitle.startsWith("$prefix ") ||
                rootNorm == prefix || rootNorm.startsWith("$prefix ")
        }?.value
        if (matchedPresetKey != null) {
            builtInSlates.firstOrNull { it.presetKey == matchedPresetKey }?.let {
                return slateToWatchSequence(it, freshIds = false)
            }
        }
        return null
    }

    /**
     * Tier 1: Detects if a list of items (or optional sequence/studio hints) matches an official built-in studio slate.
     */
    fun findMatchingStudioSlate(
        items: List<SequenceEntryItem>,
        hintName: String = "",
        hintStudio: String = ""
    ): WatchSequence? {
        val combinedHint = "$hintName $hintStudio".trim().lowercase()
        val matchingSpec = findMatchingSlateSpec(items, combinedHint) ?: return null
        return slateToWatchSequence(matchingSpec, freshIds = false)
    }

    private fun findMatchingSlateSpec(items: List<SequenceEntryItem>, combinedHint: String): BuiltInSlateSpec? {
        if (items.isEmpty() && combinedHint.isBlank()) return null

        var bestSpec: BuiltInSlateSpec? = null
        var bestScore = 0

        for (spec in builtInSlates) {
            val hasExcludedItem = items.any { item ->
                val norm = DesktopDriveCatalogMatcher.normalizeTitle(item.title)
                    .ifBlank { item.normalizedTitle }
                norm in spec.excludedNormalizedTitles
            }
            val matchCount = items.count { item -> spec.entries.any { entryMatchesBuiltInSpec(item, it) } }
            if (hasExcludedItem && matchCount < 2) {
                continue
            }

            val hintBoost = when (spec.presetKey) {
                "mcu_release" -> if ("mcu" in combinedHint || "marvel" in combinedHint || "avengers" in combinedHint) 2 else 0
                "star_wars_release" -> if ("star wars" in combinedHint || "lucasfilm" in combinedHint || "skywalker" in combinedHint) 2 else 0
                "wizarding_world_release" -> if ("wizarding" in combinedHint || "harry potter" in combinedHint || "fantastic beasts" in combinedHint) 2 else 0
                "john_wick_release" -> if ("john wick" in combinedHint || "lionsgate" in combinedHint) 2 else 0
                "mission_impossible_release" -> if ("mission impossible" in combinedHint || "paramount" in combinedHint) 2 else 0
                "dark_knight_release" -> if ("dark knight" in combinedHint || "batman" in combinedHint) 2 else 0
                "lotr_release" -> if ("lord of the rings" in combinedHint || "middle earth" in combinedHint) 2 else 0
                "dhurandhar_release" -> if ("dhurandhar" in combinedHint) 2 else 0
                "kgf_release" -> if ("kgf" in combinedHint || "k g f" in combinedHint) 2 else 0
                "baahubali_release" -> if ("baahubali" in combinedHint || "bahubali" in combinedHint) 2 else 0
                "pushpa_release" -> if ("pushpa" in combinedHint) 2 else 0
                "drishyam_release" -> if ("drishyam" in combinedHint) 2 else 0
                "stree_release" -> if ("stree" in combinedHint) 2 else 0
                else -> 0
            }

            val qualified = when {
                items.isEmpty() -> hintBoost > 0
                items.size == 1 -> matchCount == 1
                else -> matchCount >= 2 && (matchCount * 2 >= items.size || hintBoost > 0)
            }
            if (qualified) {
                val score = matchCount * 10 + hintBoost
                if (score > bestScore) {
                    bestScore = score
                    bestSpec = spec
                }
            }
        }
        return bestSpec
    }

    /**
     * Tier 2: Fetches a TMDB collection in official theatrical release order (`release_date` ascending).
     */
    suspend fun fetchTmdbCollectionSequence(
        tmdbMovieId: Int,
        collectionId: Int? = null,
        timeoutMs: Int = TMDB_TIMEOUT_MS
    ): WatchSequence? = withContext(Dispatchers.IO) {
        if (tmdbMovieId <= 0 && (collectionId == null || collectionId <= 0)) return@withContext null

        val resolvedCollectionId = collectionId?.takeIf { it > 0 } ?: run {
            val movieJson = DesktopTmdbKeyManager.executeTmdbGet(
                "/3/movie/$tmdbMovieId",
                readTimeoutMs = timeoutMs.toLong()
            ) ?: return@withContext null
            val movieObj = runCatching { JsonParser.parseString(movieJson).asJsonObject }.getOrNull()
                ?: return@withContext null
            val collectionElem = movieObj.get("belongs_to_collection")
            if (collectionElem == null || collectionElem.isJsonNull || !collectionElem.isJsonObject) {
                return@withContext null
            }
            optInt(collectionElem.asJsonObject, "id", 0).takeIf { it > 0 } ?: return@withContext null
        }

        val collectionJson = DesktopTmdbKeyManager.executeTmdbGet(
            "/3/collection/$resolvedCollectionId",
            readTimeoutMs = timeoutMs.toLong()
        ) ?: return@withContext null
        val collectionObj = runCatching { JsonParser.parseString(collectionJson).asJsonObject }.getOrNull()
            ?: return@withContext null

        val collectionName = optString(collectionObj, "name")
            .ifBlank { "Official Film Collection" }
        val partsArray = collectionObj.getAsJsonArray("parts") ?: return@withContext null

        data class TmdbPart(
            val originalIndex: Int,
            val tmdbId: Int,
            val title: String,
            val releaseDate: String,
            val releaseYear: Int,
            val posterUrl: String?
        )

        val parts = partsArray.mapIndexedNotNull { idx, elem ->
            if (!elem.isJsonObject) return@mapIndexedNotNull null
            val obj = elem.asJsonObject
            val id = optInt(obj, "id", 0).takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val title = optString(obj, "title").ifBlank { optString(obj, "original_title") }
            if (title.isBlank()) return@mapIndexedNotNull null
            val releaseDate = optString(obj, "release_date")
            val releaseYear = parseReleaseYear(releaseDate)
            val posterPath = optString(obj, "poster_path")
            val posterUrl = posterPath.takeIf { it.isNotBlank() }?.let { path ->
                val cleanPath = if (path.startsWith("/")) path else "/$path"
                "https://image.tmdb.org/t/p/w500$cleanPath"
            }
            TmdbPart(
                originalIndex = idx,
                tmdbId = id,
                title = title,
                releaseDate = releaseDate,
                releaseYear = releaseYear,
                posterUrl = posterUrl
            )
        }

        if (parts.isEmpty()) return@withContext null

        val sortedParts = parts.sortedWith(
            compareBy<TmdbPart>(
                { it.releaseDate.isBlank() },
                { it.releaseDate.ifBlank { "9999-99-99" } },
                { it.originalIndex }
            )
        )

        val entries = sortedParts.mapIndexed { idx, part ->
            SequenceEntryItem(
                orderIndex = idx + 1,
                title = part.title,
                normalizedTitle = normalizeEntryTitle(part.title),
                releaseYear = part.releaseYear,
                releaseDate = part.releaseDate,
                mediaType = WatchlistMediaType.MOVIE,
                tmdbId = part.tmdbId,
                posterUrl = part.posterUrl
            )
        }

        WatchSequence(
            name = collectionName,
            studioLabel = "TMDB Official Collection",
            presetKey = "tmdb_collection_$resolvedCollectionId",
            items = entries
        )
    }

    /**
     * Unified 3-Tier Franchise Release-Order Resolver:
     * Step A: Built-in official studio slates (0ms).
     * Step B: TMDB /find + /movie + /collection (fast 2.5s timeout, fails over silently if ISP-blocked).
     * Step C: Concurrent ISP-resilient fallback via Cinemeta + IMDb Suggestion + Apple iTunes (4s timeout).
     * Links owned Google Drive movies, persists atomically, and returns the created/updated WatchSequence.
     */
    suspend fun resolveAndCreateFranchiseSequence(
        email: String,
        title: String,
        year: String = "",
        imdbId: String? = null,
        tmdbId: Int? = null,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList(),
        anchorCastAndDirectors: List<String> = emptyList()
    ): WatchSequence? = withContext(Dispatchers.IO) {
        if (email.isBlank() || title.isBlank()) return@withContext null
        val cleanTitle = title.trim()
        val cleanImdb = imdbId?.trim()?.takeIf { it.startsWith("tt", ignoreCase = true) }
        val anchorYear = parseReleaseYear(year)

        // Step A: Built-In Studio Slate (0ms)
        val builtInSlate = findMatchingStudioSlate(cleanTitle, cleanImdb)
        if (builtInSlate?.presetKey != null) {
            val linkedItems = linkItemsToDriveCatalog(builtInSlate.items, driveMovies, driveSeries)
            val toSave = builtInSlate.copy(
                id = UUID.randomUUID().toString(),
                items = linkedItems,
                updatedAt = System.currentTimeMillis(),
                isDeleted = false
            )
            return@withContext upsertSequenceByNameOrPreset(email, toSave)
        }

        // Step B: TMDB Collection (fast 2.5s timeout; silent failover on ISP block / timeout)
        val tmdbSequence = runCatching {
            val resolvedMovieId = tmdbId?.takeIf { it > 0 }
                ?: cleanImdb?.let { id ->
                    resolveTmdbMovieIdByImdbId(id, timeoutMs = TMDB_FAST_TIMEOUT_MS)
                }
                ?: resolveTmdbMovieIdBySearch(
                    title = cleanTitle,
                    year = anchorYear.takeIf { it > 0 },
                    timeoutMs = TMDB_FAST_TIMEOUT_MS
                )
            if (resolvedMovieId != null && resolvedMovieId > 0) {
                fetchTmdbCollectionSequence(
                    tmdbMovieId = resolvedMovieId,
                    collectionId = null,
                    timeoutMs = TMDB_FAST_TIMEOUT_MS
                )
            } else {
                null
            }
        }.getOrNull()

        if (tmdbSequence != null && tmdbSequence.items.size >= 2) {
            val linkedItems = linkItemsToDriveCatalog(tmdbSequence.items, driveMovies, driveSeries)
            val toSave = tmdbSequence.copy(
                id = UUID.randomUUID().toString(),
                items = linkedItems,
                updatedAt = System.currentTimeMillis(),
                isDeleted = false
            )
            return@withContext upsertSequenceByNameOrPreset(email, toSave)
        }

        // Step C: ISP-Resilient Fallback (Cinemeta + IMDb Suggestion + Apple iTunes + Drive) with strict continuity gates
        val baseFranchise = extractBaseFranchiseName(cleanTitle).ifBlank { cleanTitle }
        val fallbackItems = resolveFranchiseViaResilientSources(
            anchorTitle = cleanTitle,
            anchorYear = anchorYear,
            anchorImdbId = cleanImdb,
            baseFranchise = baseFranchise,
            anchorCastAndDirectors = anchorCastAndDirectors,
            driveMovies = driveMovies
        )
        if (fallbackItems.size < 2) return@withContext null

        val linkedFallback = linkItemsToDriveCatalog(fallbackItems, driveMovies, driveSeries)
        val franchiseName = if (baseFranchise.endsWith("Collection", ignoreCase = true)) {
            baseFranchise
        } else {
            "$baseFranchise Collection"
        }
        val slugKey = "franchise_${DesktopDriveCatalogMatcher.normalizeTitle(baseFranchise).replace(' ', '_')}"
        val sequenceToSave = WatchSequence(
            id = UUID.randomUUID().toString(),
            name = franchiseName,
            studioLabel = "Official Release Order",
            presetKey = slugKey,
            items = linkedFallback,
            updatedAt = System.currentTimeMillis(),
            isDeleted = false
        )
        return@withContext upsertSequenceByNameOrPreset(email, sequenceToSave)
    }

    private fun upsertSequenceByNameOrPreset(email: String, incoming: WatchSequence): WatchSequence? {
        val local = loadLocalSync(email)
        val incomingNormName = normalizeEntryTitle(incoming.name)
        return synchronized(getProfileLock(email)) {
            val candidateList = local.toMutableList()
            val idx = candidateList.indexOfFirst { existing ->
                !existing.isDeleted && (
                    existing.id == incoming.id ||
                        (!incoming.presetKey.isNullOrBlank() && existing.presetKey == incoming.presetKey) ||
                        (incomingNormName.isNotBlank() && normalizeEntryTitle(existing.name) == incomingNormName)
                    )
            }
            val finalSequence = if (idx >= 0) {
                val existing = candidateList[idx]
                existing.copy(
                    name = incoming.name,
                    studioLabel = incoming.studioLabel,
                    presetKey = incoming.presetKey ?: existing.presetKey,
                    items = incoming.items,
                    updatedAt = maxOf(System.currentTimeMillis(), existing.updatedAt + 1L),
                    isDeleted = false
                ).also { candidateList[idx] = it }
            } else {
                incoming.copy(isDeleted = false).also { candidateList.add(it) }
            }
            if (commitCandidateListLocked(email, local, candidateList)) finalSequence else null
        }
    }

    private fun resolveTmdbMovieIdByImdbId(imdbId: String, timeoutMs: Int): Int? {
        val json = DesktopTmdbKeyManager.executeTmdbGet(
            "/3/find/$imdbId?external_source=imdb_id",
            readTimeoutMs = timeoutMs.toLong()
        ) ?: return null
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        val movieResults = root.getAsJsonArray("movie_results") ?: return null
        val first = movieResults.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return optInt(first, "id", 0).takeIf { it > 0 }
    }

    private fun resolveTmdbMovieIdBySearch(title: String, year: Int?, timeoutMs: Int): Int? {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return null
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
        val yearParam = if (year != null && year in 1800..2199) "&year=$year" else ""
        val json = DesktopTmdbKeyManager.executeTmdbGet(
            "/3/search/movie?query=$encoded$yearParam",
            readTimeoutMs = timeoutMs.toLong()
        ) ?: return null
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        val results = root.getAsJsonArray("results") ?: return null
        val targetNorm = DesktopDriveCatalogMatcher.normalizeTitle(cleanTitle).ifBlank { normalizeEntryTitle(cleanTitle) }
        for (elem in results) {
            if (!elem.isJsonObject) continue
            val obj = elem.asJsonObject
            val id = optInt(obj, "id", 0).takeIf { it > 0 } ?: continue
            val candTitle = optString(obj, "title").ifBlank { optString(obj, "original_title") }
            val candNorm = DesktopDriveCatalogMatcher.normalizeTitle(candTitle).ifBlank { normalizeEntryTitle(candTitle) }
            if (candNorm != targetNorm) continue
            val candYear = parseReleaseYear(optString(obj, "release_date").ifBlank { null })
            if (year == null || year <= 0 || candYear <= 0 || abs(candYear - year) <= 1) {
                return id
            }
        }
        return null
    }

    internal fun extractBaseFranchiseName(rawTitle: String): String {
        var text = rawTitle
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (text.isBlank()) return ""

        // Strip explicit sequel/chapter/part suffix after colon (e.g., "John Wick: Chapter 2", "Dune: Part Two")
        text = text.replace(
            Regex("""(?i)\s*:\s*(?:chapter|part|episode|vol\.?|volume|book)\b.*$"""),
            ""
        ).trim()

        // Strip subtitle after dash separator ("John Wick: Chapter 3 - Parabellum", "Mission: Impossible - Fallout")
        text = text.replace(Regex("""\s+[-–—]\s+.*$"""), "").trim()

        // Strip trailing colon subtitle when the left prefix is multi-word or long enough not to be a generic prefix like "Mission:"
        val colonIdx = text.indexOf(':')
        if (colonIdx > 0) {
            val prefix = text.substring(0, colonIdx).trim()
            val prefixWords = prefix.split(Regex("""\s+""")).filter { it.isNotBlank() }
            if (prefixWords.size >= 2 || prefix.length >= 9) {
                text = prefix
            }
        }

        // Strip trailing sequel markers: "Part 2", "Chapter III", Roman numerals, or trailing digits (preserving standalone year/number titles)
        val strippedSequel = text
            .replace(Regex("""(?i)\s+(?:part|chapter|vol\.?|volume)\s+(?:\d+|one|two|three|four|five|six|i|ii|iii|iv|v|vi)$"""), "")
            .replace(Regex("""(?i)\s+(?:ii|iii|iv|v|vi|vii|viii|ix|x)$"""), "")
            .replace(Regex("""\s+\d{1,2}$"""), "")
            .trim()
        if (strippedSequel.isNotBlank()) {
            text = strippedSequel
        }
        return text.trim()
    }

    private data class FranchiseCandidate(
        val title: String,
        val normalizedTitle: String,
        val releaseYear: Int,
        val releaseDate: String,
        val imdbId: String?,
        val posterUrl: String?,
        val sourcePriority: Int,
        val castAndCrew: Set<String> = emptySet()
    )

    private fun isExplicitSequelRemainder(remainder: String): Boolean {
        if (remainder.isEmpty()) return true
        val exactPatterns = setOf(
            "2", "3", "4", "5", "6",
            "ii", "iii", "iv", "v",
            "part 2", "part two", "part ii", "part 3", "part three", "part iii",
            "chapter 2", "chapter two", "chapter 3", "chapter three",
            "vol 2", "volume 2", "vol 3", "volume 3",
            "returns", "reloaded", "revolutions", "resurrections",
            "the revenge", "revenge", "forever", "final", "endgame",
            "infinity war", "legacy", "origins", "beginnings",
            "reborn", "awakens", "2049", "2099"
        )
        if (remainder in exactPatterns) return true

        val prefixPatterns = listOf(
            "2 ", "3 ", "4 ", "5 ", "6 ",
            "ii ", "iii ", "iv ", "v ",
            "part 2 ", "part two ", "part ii ",
            "chapter 2 ", "chapter two ",
            "vol 2 ", "volume 2 ",
            "rise of ", "dawn of ", "war for "
        )
        return prefixPatterns.any { remainder.startsWith(it) }
    }

    private suspend fun resolveFranchiseViaResilientSources(
        anchorTitle: String,
        anchorYear: Int,
        anchorImdbId: String?,
        baseFranchise: String,
        anchorCastAndDirectors: List<String>,
        driveMovies: List<DesktopMediaItem>
    ): List<SequenceEntryItem> = coroutineScope {
        val baseNorm = DesktopDriveCatalogMatcher.normalizeTitle(baseFranchise)
            .ifBlank { normalizeEntryTitle(baseFranchise) }
        val anchorNorm = DesktopDriveCatalogMatcher.normalizeTitle(anchorTitle)
            .ifBlank { normalizeEntryTitle(anchorTitle) }
        if (baseNorm.isBlank()) return@coroutineScope emptyList()

        val anchorPeople = anchorCastAndDirectors
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

        val encoded = URLEncoder.encode(baseFranchise, "UTF-8")
        val imdbSlug = baseFranchise.lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
        val imdbFirstChar = imdbSlug.firstOrNull()?.takeIf { it.isLetterOrDigit() } ?: 'a'

        val cinemetaDeferred = async(Dispatchers.IO) {
            fetchCinemetaFranchiseCandidates("https://v3-cinemeta.strem.io/catalog/movie/top/search=$encoded.json")
        }
        val imdbDeferred = async(Dispatchers.IO) {
            if (imdbSlug.isBlank()) emptyList()
            else fetchImdbSuggestionCandidates("https://v3.sg.media-imdb.com/suggestion/$imdbFirstChar/$imdbSlug.json")
        }
        val itunesDeferred = async(Dispatchers.IO) {
            fetchItunesFranchiseCandidates("https://itunes.apple.com/search?term=$encoded&entity=movie&limit=20")
        }

        val driveCandidates = driveMovies.mapNotNull { media ->
            if (media.isSeries || media.title.isBlank()) return@mapNotNull null
            val mediaYear = parseReleaseYear(media.releaseYear).takeIf { it > 0 }
                ?: DesktopWatchlistManager.extractYear(media.title)
                ?: 0
            FranchiseCandidate(
                title = media.title.trim(),
                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(media.title)
                    .ifBlank { normalizeEntryTitle(media.title) },
                releaseYear = mediaYear,
                releaseDate = if (mediaYear > 0) "$mediaYear" else "",
                imdbId = null,
                posterUrl = media.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: media.fallbackThumbnailUrl?.takeIf { it.isNotBlank() },
                sourcePriority = 4
            )
        }

        val allCandidates = cinemetaDeferred.await() + imdbDeferred.await() + itunesDeferred.await() + driveCandidates
        val excludedKeywords = listOf(
            "making of",
            "documentary",
            "behind the scenes",
            "featurette",
            "special",
            "recap",
            "bonus",
            "tribute",
            "parody",
            "spoof",
            "soundtrack"
        )
        val nonSequelKnockoffs = setOf(
            "no1",
            "no 1",
            "the shooter",
            "bhatawdekar",
            "making of",
            "documentary",
            "parody",
            "spoof"
        )

        val filtered = allCandidates.filter { cand ->
            val lowerTitle = cand.title.lowercase()
            if (excludedKeywords.any { it in lowerTitle }) return@filter false

            val candNorm = cand.normalizedTitle
            if (candNorm.isBlank()) return@filter false

            // Gate 1: Exact Base-Title Prefix Match
            if (candNorm != baseNorm && !candNorm.startsWith("$baseNorm ")) return@filter false

            // Gate 2: Explicit Sequel Suffix OR Shared Lead Cast/Director (excluding knockoffs)
            val remainder = if (candNorm == baseNorm) "" else candNorm.removePrefix("$baseNorm ").trim()
            if (remainder.isNotEmpty() && nonSequelKnockoffs.any { knockoff ->
                    remainder == knockoff ||
                        remainder.startsWith("$knockoff ") ||
                        remainder.endsWith(" $knockoff") ||
                        " $knockoff " in remainder
                }
            ) {
                return@filter false
            }

            val hasSharedCastOrDirector = anchorPeople.isNotEmpty() &&
                cand.castAndCrew.any { person -> person in anchorPeople }
            if (!isExplicitSequelRemainder(remainder) && !hasSharedCastOrDirector) {
                return@filter false
            }

            // Gate 3: Release-Era Sanity Check (±12 years from anchor release year)
            if (anchorYear > 0 && cand.releaseYear > 0 && abs(cand.releaseYear - anchorYear) > 12) {
                return@filter false
            }

            true
        }

        // Deduplicate by IMDb ID or (normalizedTitle, releaseYear)
        val merged = mutableListOf<FranchiseCandidate>()
        for (cand in filtered) {
            val matchIdx = merged.indexOfFirst { existing ->
                val sameImdb = !existing.imdbId.isNullOrBlank() &&
                    !cand.imdbId.isNullOrBlank() &&
                    existing.imdbId.equals(cand.imdbId, ignoreCase = true)
                val sameTitleYear = existing.normalizedTitle == cand.normalizedTitle &&
                    (existing.releaseYear == cand.releaseYear || existing.releaseYear == 0 || cand.releaseYear == 0)
                sameImdb || sameTitleYear
            }
            if (matchIdx < 0) {
                merged.add(cand)
            } else {
                val existing = merged[matchIdx]
                val bestTitle = if (existing.sourcePriority <= cand.sourcePriority) existing.title else cand.title
                val bestDate = when {
                    existing.releaseDate.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) -> existing.releaseDate
                    cand.releaseDate.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) -> cand.releaseDate
                    else -> existing.releaseDate.ifBlank { cand.releaseDate }
                }
                val bestYear = existing.releaseYear.takeIf { it > 0 } ?: cand.releaseYear
                val bestImdb = existing.imdbId ?: cand.imdbId
                val bestPoster = existing.posterUrl ?: cand.posterUrl
                merged[matchIdx] = existing.copy(
                    title = bestTitle,
                    releaseYear = bestYear,
                    releaseDate = bestDate,
                    imdbId = bestImdb,
                    posterUrl = bestPoster,
                    sourcePriority = minOf(existing.sourcePriority, cand.sourcePriority),
                    castAndCrew = existing.castAndCrew + cand.castAndCrew
                )
            }
        }

        val sorted = merged
            .filter { it.releaseYear > 0 || it.releaseDate.isNotBlank() }
            .sortedWith(
                compareBy<FranchiseCandidate>(
                    { it.releaseDate.isBlank() && it.releaseYear <= 0 },
                    {
                        when {
                            it.releaseDate.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) -> it.releaseDate
                            it.releaseYear in 1800..2199 -> "%04d-99-99".format(it.releaseYear)
                            else -> "9999-99-99"
                        }
                    },
                    { it.title }
                )
            )

        val containsAnchor = sorted.any { cand ->
            (!anchorImdbId.isNullOrBlank() && cand.imdbId.equals(anchorImdbId, ignoreCase = true)) ||
                (cand.normalizedTitle == anchorNorm &&
                    (anchorYear <= 0 || cand.releaseYear <= 0 || abs(cand.releaseYear - anchorYear) <= 1))
        }
        if (sorted.size < 2 || !containsAnchor) {
            return@coroutineScope emptyList()
        }

        sorted.mapIndexed { idx, cand ->
            SequenceEntryItem(
                orderIndex = idx + 1,
                title = cand.title,
                normalizedTitle = cand.normalizedTitle,
                releaseYear = cand.releaseYear,
                releaseDate = cand.releaseDate,
                mediaType = WatchlistMediaType.MOVIE,
                imdbId = cand.imdbId,
                posterUrl = cand.posterUrl
            )
        }
    }

    private fun fetchCinemetaFranchiseCandidates(url: String): List<FranchiseCandidate> {
        val json = fetchHttpJson(url, timeoutMs = FALLBACK_TIMEOUT_MS) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return emptyList()
        val metas = root.getAsJsonArray("metas") ?: return emptyList()
        return metas.mapNotNull { elem ->
            if (!elem.isJsonObject) return@mapNotNull null
            val obj = elem.asJsonObject
            val title = obj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val id = (obj.get("imdb_id") ?: obj.get("id"))
                ?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?.takeIf { it.startsWith("tt", ignoreCase = true) }
            val releaseInfo = obj.get("releaseInfo")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val year = parseReleaseYear(releaseInfo)
            val poster = obj.get("poster")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }
            val people = buildSet {
                obj.get("cast")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { p ->
                    p.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let(::add)
                }
                obj.get("director")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { p ->
                    p.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            FranchiseCandidate(
                title = title,
                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(title).ifBlank { normalizeEntryTitle(title) },
                releaseYear = year,
                releaseDate = if (year > 0) "$year" else "",
                imdbId = id,
                posterUrl = poster,
                sourcePriority = 1,
                castAndCrew = people
            )
        }
    }

    private fun fetchImdbSuggestionCandidates(url: String): List<FranchiseCandidate> {
        val json = fetchHttpJson(url, timeoutMs = FALLBACK_TIMEOUT_MS) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return emptyList()
        val items = root.getAsJsonArray("d") ?: return emptyList()
        return items.mapNotNull { elem ->
            if (!elem.isJsonObject) return@mapNotNull null
            val obj = elem.asJsonObject
            val qid = optString(obj, "qid")
            if (!qid.equals("movie", ignoreCase = true)) return@mapNotNull null
            val title = optString(obj, "l")
            if (title.isBlank()) return@mapNotNull null
            val id = optString(obj, "id").takeIf { it.startsWith("tt", ignoreCase = true) }
            val year = optInt(obj, "y", 0)
            val poster = obj.get("i")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.let { optString(it, "imageUrl").takeIf { url -> url.isNotBlank() } }
            val people = optString(obj, "s")
                .takeIf { it.isNotBlank() }
                ?.split(",")
                ?.mapNotNull { it.trim().lowercase().takeIf { name -> name.isNotBlank() } }
                ?.toSet()
                ?: emptySet()
            FranchiseCandidate(
                title = title,
                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(title).ifBlank { normalizeEntryTitle(title) },
                releaseYear = year,
                releaseDate = if (year > 0) "$year" else "",
                imdbId = id,
                posterUrl = poster,
                sourcePriority = 2,
                castAndCrew = people
            )
        }
    }

    private fun fetchItunesFranchiseCandidates(url: String): List<FranchiseCandidate> {
        val json = fetchHttpJson(url, timeoutMs = FALLBACK_TIMEOUT_MS) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return emptyList()
        val results = root.getAsJsonArray("results") ?: return emptyList()
        return results.mapNotNull { elem ->
            if (!elem.isJsonObject) return@mapNotNull null
            val obj = elem.asJsonObject
            val title = obj.get("trackName")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val rawDate = obj.get("releaseDate")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val cleanDate = rawDate.substringBefore('T').takeIf { it.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }.orEmpty()
            val year = parseReleaseYear(cleanDate.ifBlank { rawDate })
            val rawArt = obj.get("artworkUrl100")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val poster = rawArt.takeIf { it.isNotBlank() }?.replace("100x100bb", "600x900bb")
            val artist = obj.get("artistName")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            FranchiseCandidate(
                title = title,
                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(title).ifBlank { normalizeEntryTitle(title) },
                releaseYear = year,
                releaseDate = cleanDate,
                imdbId = null,
                posterUrl = poster,
                sourcePriority = 3,
                castAndCrew = if (artist != null) setOf(artist) else emptySet()
            )
        }
    }

    /**
     * Tier 3: Auto-arranges entries strictly by official studio release order (Tier 1 match)
     * or by ascending production release date / year (resolving missing years via DesktopOnlineMetadataResolver).
     */
    suspend fun autoArrangeByReleaseOrder(
        items: List<SequenceEntryItem>
    ): List<SequenceEntryItem> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyList()

        val matchedSpec = findMatchingSlateSpec(items, combinedHint = "")
        if (matchedSpec != null) {
            val matchedWithIndex = mutableListOf<Pair<Int, SequenceEntryItem>>()
            val unmatched = mutableListOf<Pair<Int, SequenceEntryItem>>()

            items.forEachIndexed { origIdx, item ->
                val specIdx = matchedSpec.entries.indexOfFirst { entryMatchesBuiltInSpec(item, it) }
                if (specIdx >= 0) {
                    val specEntry = matchedSpec.entries[specIdx]
                    val enriched = item.copy(
                        normalizedTitle = item.normalizedTitle.ifBlank { normalizeEntryTitle(item.title) },
                        releaseYear = if (item.releaseYear > 0) item.releaseYear else specEntry.releaseYear,
                        releaseDate = item.releaseDate.ifBlank { specEntry.releaseDate },
                        phaseLabel = item.phaseLabel ?: specEntry.phaseLabel,
                        imdbId = item.imdbId?.takeIf { it.isNotBlank() } ?: specEntry.imdbId
                    )
                    matchedWithIndex.add(specIdx to enriched)
                } else {
                    unmatched.add(origIdx to item)
                }
            }

            val sortedMatched = matchedWithIndex
                .sortedWith(compareBy<Pair<Int, SequenceEntryItem>>({ it.first }, { it.second.orderIndex }))
                .map { it.second }

            val sortedUnmatched = sortByReleaseMetadata(unmatched.map { it.second })
            return@withContext (sortedMatched + sortedUnmatched).mapIndexed { idx, entry ->
                entry.copy(
                    orderIndex = idx + 1,
                    normalizedTitle = entry.normalizedTitle.ifBlank { normalizeEntryTitle(entry.title) }
                )
            }
        }

        val enriched = items.map { item ->
            if (item.releaseDate.isNotBlank() || item.releaseYear > 0) {
                item.copy(normalizedTitle = item.normalizedTitle.ifBlank { normalizeEntryTitle(item.title) })
            } else {
                val meta = runCatching { DesktopOnlineMetadataResolver.resolveMovie(item.title) }.getOrNull()
                val resolvedYear = DesktopWatchlistManager.extractYear(meta?.releaseYear) ?: 0
                item.copy(
                    normalizedTitle = item.normalizedTitle.ifBlank { normalizeEntryTitle(item.title) },
                    releaseYear = if (resolvedYear > 0) resolvedYear else item.releaseYear,
                    imdbId = item.imdbId?.takeIf { it.isNotBlank() } ?: meta?.imdbId?.takeIf { it.isNotBlank() },
                    posterUrl = item.posterUrl?.takeIf { it.isNotBlank() } ?: meta?.posterUrl?.takeIf { it.isNotBlank() }
                )
            }
        }

        return@withContext sortByReleaseMetadata(enriched).mapIndexed { idx, entry ->
            entry.copy(orderIndex = idx + 1)
        }
    }

    private fun sortByReleaseMetadata(items: List<SequenceEntryItem>): List<SequenceEntryItem> {
        return items
            .mapIndexed { origIdx, item -> origIdx to item }
            .sortedWith(
                compareBy<Pair<Int, SequenceEntryItem>>(
                    { (_, item) -> item.releaseDate.isBlank() && item.releaseYear <= 0 },
                    { (_, item) -> buildReleaseSortKey(item) },
                    { (origIdx, _) -> origIdx }
                )
            )
            .map { it.second }
    }

    private fun buildReleaseSortKey(item: SequenceEntryItem): String {
        val date = (item.releaseDate as String?)?.trim().orEmpty()
        if (date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) return date
        if (item.releaseYear in 1800..2199) return "%04d-99-99".format(item.releaseYear)
        val parsedYear = parseReleaseYear(date)
        if (parsedYear in 1800..2199) return "%04d-99-99".format(parsedYear)
        return "9999-99-99"
    }

    private fun parseReleaseYear(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val trimmed = raw.trim()
        Regex("^((?:18|19|20|21)\\d{2})").find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        return DesktopWatchlistManager.extractYear(trimmed) ?: 0
    }

    private fun fetchHttpJson(urlString: String, timeoutMs: Int = TMDB_TIMEOUT_MS): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URI.create(urlString).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ClotubeDesktop/2.2")
            }
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun normalizeEntryTitle(title: String): String {
        return DesktopWatchlistManager.normalizeTitle(title)
            .ifBlank { DesktopDriveCatalogMatcher.normalizeTitle(title) }
    }

    fun loadLocalSync(email: String): MutableList<WatchSequence> {
        if (email.isBlank()) return mutableListOf()
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        memoryCache[sanitized]?.let { return it }

        synchronized(getProfileLock(email)) {
            memoryCache[sanitized]?.let { return it }
            val file = getFile(email)
            val loaded = mutableListOf<WatchSequence>()
            if (file.exists() && file.length() > 0L) {
                try {
                    val json = file.readText(Charsets.UTF_8)
                    val parsed = parseSequencesFromJson(json)
                    val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
                    loaded.addAll(parsed.filter { !it.isDeleted || it.updatedAt > cutoff })
                } catch (e: Exception) {
                    System.err.println("[DesktopSequenceManager] Failed to read $SEQUENCES_FILE_NAME: ${e.message}")
                }
            }
            memoryCache[sanitized] = loaded
            return loaded
        }
    }

    private fun serializePayloadJson(sequences: List<WatchSequence>): String {
        val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
        val pruned = sequences.filter { !it.isDeleted || it.updatedAt > cutoff }
        val maxUpdatedAt = pruned.maxOfOrNull { it.updatedAt } ?: System.currentTimeMillis()
        val envelope = WatchSequenceEnvelope(
            version = 1,
            updatedAt = maxUpdatedAt,
            sequences = pruned.toMutableList()
        )
        return gson.toJson(envelope)
    }

    @Suppress("USELESS_ELVIS", "UNNECESSARY_SAFE_CALL")
    private fun sanitizeSequence(raw: WatchSequence): WatchSequence? {
        val cleanId = (raw.id as String?)?.trim().orEmpty().ifBlank { UUID.randomUUID().toString() }
        val cleanName = (raw.name as String?)?.trim().orEmpty()
        if (cleanName.isBlank() && !raw.isDeleted) return null
        val sanitizedItems = raw.items.orEmpty()
            .filter { !(it.title as String?).isNullOrBlank() }
            .sortedBy { it.orderIndex }
            .mapIndexed { idx, item ->
                val cleanTitle = (item.title as String?)?.trim().orEmpty()
                item.copy(
                    id = (item.id as String?)?.trim().orEmpty().ifBlank { UUID.randomUUID().toString() },
                    orderIndex = idx + 1,
                    title = cleanTitle,
                    normalizedTitle = (item.normalizedTitle as String?)?.trim().orEmpty().ifBlank { normalizeEntryTitle(cleanTitle) },
                    releaseDate = (item.releaseDate as String?)?.trim().orEmpty(),
                    phaseLabel = item.phaseLabel?.trim()?.takeIf { it.isNotBlank() },
                    driveId = item.driveId?.trim()?.takeIf { it.isNotBlank() },
                    imdbId = item.imdbId?.trim()?.takeIf { it.isNotBlank() },
                    posterUrl = item.posterUrl?.trim()?.takeIf { it.isNotBlank() },
                    mediaType = (item.mediaType as WatchlistMediaType?) ?: WatchlistMediaType.MOVIE
                )
            }
        return raw.copy(
            id = cleanId,
            name = cleanName,
            studioLabel = (raw.studioLabel as String?)?.trim().orEmpty(),
            presetKey = raw.presetKey?.trim()?.takeIf { it.isNotBlank() },
            items = sanitizedItems
        )
    }

    private fun parseSequencesFromJson(json: String): List<WatchSequence> {
        if (json.isBlank()) return emptyList()
        return try {
            val root = JsonParser.parseString(json)
            val parsedList: List<WatchSequence> = when {
                root.isJsonObject -> {
                    val env = gson.fromJson(root, WatchSequenceEnvelope::class.java)
                    env?.sequences.orEmpty()
                }
                root.isJsonArray -> {
                    root.asJsonArray.mapNotNull { elem ->
                        runCatching { gson.fromJson(elem, WatchSequence::class.java) }.getOrNull()
                    }
                }
                else -> emptyList()
            }
            parsedList.mapNotNull { sanitizeSequence(it) }
        } catch (e: Exception) {
            System.err.println("[DesktopSequenceManager] Failed to parse sequence payload (${e.javaClass.simpleName}): ${e.message}")
            emptyList()
        }
    }

    private fun writeLocalAtomically(email: String, sequences: List<WatchSequence>): Boolean {
        if (email.isBlank()) return false
        val liveFile = getFile(email)
        val parentDir = liveFile.parentFile
        var tempFile: File? = null
        return try {
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs()
            }
            val payload = serializePayloadJson(sequences)
            tempFile = File(parentDir, "${liveFile.name}.tmp.${UUID.randomUUID()}")
            tempFile.writeText(payload, Charsets.UTF_8)
            try {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: IOException) {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } catch (e: Exception) {
            System.err.println("[DesktopSequenceManager] Failed to save $SEQUENCES_FILE_NAME: ${e.message}")
            false
        } finally {
            if (tempFile != null && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun commitCandidateListLocked(
        email: String,
        list: MutableList<WatchSequence>,
        candidateList: List<WatchSequence>
    ): Boolean {
        val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
        val pruned = candidateList.filter { !it.isDeleted || it.updatedAt > cutoff }
        if (!writeLocalAtomically(email, pruned)) return false
        list.clear()
        list.addAll(pruned)
        notifyMutation()
        return true
    }

    fun getLocalPayloadJson(email: String): String {
        if (email.isBlank()) return serializePayloadJson(emptyList())
        val list = loadLocalSync(email)
        val snapshot = synchronized(getProfileLock(email)) { list.toList() }
        return serializePayloadJson(snapshot)
    }

    fun mergeRemotePayload(email: String, remoteJson: String): Boolean {
        if (email.isBlank() || remoteJson.isBlank()) return false
        val remoteSequences = parseSequencesFromJson(remoteJson)
        if (remoteSequences.isEmpty()) return false

        val local = loadLocalSync(email)
        synchronized(getProfileLock(email)) {
            val candidateList = local.toMutableList()
            var candidateChanged = false

            for (remoteSeq in remoteSequences) {
                val matchIdx = candidateList.indexOfFirst { it.id == remoteSeq.id }
                if (matchIdx < 0) {
                    candidateList.add(remoteSeq)
                    candidateChanged = true
                } else {
                    val localSeq = candidateList[matchIdx]
                    if (remoteSeq.updatedAt > localSeq.updatedAt) {
                        candidateList[matchIdx] = remoteSeq
                        candidateChanged = true
                    }
                }
            }

            return if (candidateChanged) {
                commitCandidateListLocked(email, local, candidateList)
            } else {
                false
            }
        }
    }

    fun getVisibleSequences(email: String): List<WatchSequence> {
        if (email.isBlank()) return emptyList()
        val list = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            list.filter { !it.isDeleted }
                .sortedByDescending { it.updatedAt }
        }
    }

    fun createFromPreset(
        email: String,
        presetKey: String,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ): WatchSequence? {
        if (email.isBlank() || presetKey.isBlank()) return null
        val spec = builtInSlates.firstOrNull { it.presetKey == presetKey.trim() } ?: return null
        val base = slateToWatchSequence(spec, freshIds = true)
        val linkedItems = linkItemsToDriveCatalog(base.items, driveMovies, driveSeries)
        val now = System.currentTimeMillis()
        val created = base.copy(items = linkedItems, updatedAt = now, isDeleted = false)

        val local = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            val candidateList = local.toMutableList()
            candidateList.add(created)
            if (commitCandidateListLocked(email, local, candidateList)) created else null
        }
    }

    suspend fun createCustomSequence(
        email: String,
        name: String,
        studioLabel: String = "",
        rawItems: List<SequenceEntryItem>,
        autoSortByReleaseOrder: Boolean = true,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ): WatchSequence? {
        if (email.isBlank() || name.isBlank()) return null
        val prepared = rawItems
            .filter { it.title.isNotBlank() }
            .mapIndexed { idx, item ->
                val cleanTitle = item.title.trim()
                val extractedYear = if (item.releaseYear > 0) {
                    item.releaseYear
                } else {
                    parseReleaseYear(item.releaseDate).takeIf { it > 0 }
                        ?: DesktopWatchlistManager.extractYear(cleanTitle)
                        ?: 0
                }
                item.copy(
                    id = item.id.trim().ifBlank { UUID.randomUUID().toString() },
                    orderIndex = idx + 1,
                    title = cleanTitle,
                    normalizedTitle = item.normalizedTitle.trim().ifBlank { normalizeEntryTitle(cleanTitle) },
                    releaseYear = extractedYear
                )
            }

        val ordered = if (autoSortByReleaseOrder) {
            autoArrangeByReleaseOrder(prepared)
        } else {
            prepared.mapIndexed { idx, item -> item.copy(orderIndex = idx + 1) }
        }
        val linkedItems = linkItemsToDriveCatalog(ordered, driveMovies, driveSeries)
        val created = WatchSequence(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            studioLabel = studioLabel.trim(),
            presetKey = null,
            items = linkedItems,
            updatedAt = System.currentTimeMillis(),
            isDeleted = false
        )

        val local = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            val candidateList = local.toMutableList()
            candidateList.add(created)
            if (commitCandidateListLocked(email, local, candidateList)) created else null
        }
    }

    fun reorderSequenceItems(
        email: String,
        sequenceId: String,
        reorderedItems: List<SequenceEntryItem>
    ): WatchSequence? {
        if (email.isBlank() || sequenceId.isBlank()) return null
        val local = loadLocalSync(email)
        synchronized(getProfileLock(email)) {
            val idx = local.indexOfFirst { it.id == sequenceId && !it.isDeleted }
            if (idx < 0) return null
            val existing = local[idx]
            val normalizedItems = reorderedItems
                .filter { it.title.isNotBlank() }
                .mapIndexed { index, item ->
                    item.copy(
                        orderIndex = index + 1,
                        normalizedTitle = item.normalizedTitle.ifBlank { normalizeEntryTitle(item.title) }
                    )
                }
            val updated = existing.copy(
                items = normalizedItems,
                updatedAt = maxOf(System.currentTimeMillis(), existing.updatedAt + 1L)
            )
            val candidateList = local.toMutableList()
            candidateList[idx] = updated
            return if (commitCandidateListLocked(email, local, candidateList)) updated else null
        }
    }

    suspend fun autoArrangeSequence(
        email: String,
        sequenceId: String
    ): WatchSequence? {
        if (email.isBlank() || sequenceId.isBlank()) return null
        val existing = synchronized(getProfileLock(email)) {
            loadLocalSync(email).firstOrNull { it.id == sequenceId && !it.isDeleted }
        } ?: return null

        val arranged = autoArrangeByReleaseOrder(existing.items)
        val local = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            val idx = local.indexOfFirst { it.id == sequenceId && !it.isDeleted }
            if (idx < 0) return@synchronized null
            val current = local[idx]
            val updated = current.copy(
                items = arranged,
                updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1L)
            )
            val candidateList = local.toMutableList()
            candidateList[idx] = updated
            if (commitCandidateListLocked(email, local, candidateList)) updated else null
        }
    }

    fun deleteSequence(email: String, sequenceId: String): Boolean {
        if (email.isBlank() || sequenceId.isBlank()) return false
        val local = loadLocalSync(email)
        synchronized(getProfileLock(email)) {
            val idx = local.indexOfFirst { it.id == sequenceId }
            if (idx < 0) return false
            val existing = local[idx]
            if (existing.isDeleted) return true
            val candidateList = local.toMutableList()
            candidateList[idx] = existing.copy(
                isDeleted = true,
                updatedAt = maxOf(System.currentTimeMillis(), existing.updatedAt + 1L)
            )
            return commitCandidateListLocked(email, local, candidateList)
        }
    }

    suspend fun markAllUpToStepWatched(
        email: String,
        sequenceId: String,
        targetOrderIndex: Int,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ): Int {
        if (email.isBlank() || sequenceId.isBlank() || targetOrderIndex <= 0) return 0
        val sequence = synchronized(getProfileLock(email)) {
            loadLocalSync(email).firstOrNull { it.id == sequenceId && !it.isDeleted }
        } ?: return 0

        val targetSteps = sequence.items
            .sortedBy { it.orderIndex }
            .filter { it.orderIndex in 1..targetOrderIndex }

        var markedCount = 0
        for (step in targetSteps) {
            val matchedDrive = matchDriveMediaItem(step, driveMovies, driveSeries)
            val resolvedDriveId = matchedDrive?.id?.takeIf { it.isNotBlank() } ?: step.driveId
            val resolvedExternalId = step.imdbId?.takeIf { it.isNotBlank() }
                ?: step.tmdbId?.takeIf { it > 0 }?.let { "tmdb_$it" }
            val resolvedPoster = matchedDrive?.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: matchedDrive?.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
                ?: step.posterUrl
            val resolvedYear = step.releaseYear.takeIf { it > 0 }?.toString()
                ?: matchedDrive?.releaseYear?.takeIf { it.isNotBlank() }
                ?: ""

            DesktopWatchlistManager.upsertEntry(
                email = email,
                title = step.title,
                mediaType = step.mediaType,
                status = WatchlistStatus.WATCHED,
                driveId = resolvedDriveId,
                posterUrl = resolvedPoster,
                year = resolvedYear,
                externalId = resolvedExternalId
            )
            markedCount++
        }
        return markedCount
    }

    fun computeProgress(
        email: String,
        sequence: WatchSequence,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ): SequenceProgressSummary {
        val orderedItems = sequence.items.sortedBy { it.orderIndex }
        val steps = orderedItems.map { item ->
            val matchedDrive = matchDriveMediaItem(item, driveMovies, driveSeries)
            val effectiveDriveId = matchedDrive?.id?.takeIf { it.isNotBlank() } ?: item.driveId
            val effectiveYear = item.releaseYear.takeIf { it > 0 }?.toString()
                ?: matchedDrive?.releaseYear?.takeIf { it.isNotBlank() }
            val effectiveExternalId = item.imdbId?.takeIf { it.isNotBlank() }
                ?: item.tmdbId?.takeIf { it > 0 }?.let { "tmdb_$it" }

            val status = if (email.isBlank()) {
                null
            } else {
                DesktopWatchlistManager.getStatusForMedia(
                    email = email,
                    title = item.title,
                    driveId = effectiveDriveId,
                    year = effectiveYear,
                    externalId = effectiveExternalId
                )
            }
            SequenceStepProgress(
                item = item,
                isWatched = status == WatchlistStatus.WATCHED,
                matchedDriveMedia = matchedDrive
            )
        }

        val watchedCount = steps.count { it.isWatched }
        val upNext = steps.firstOrNull { !it.isWatched }
        return SequenceProgressSummary(
            sequence = sequence,
            steps = steps,
            watchedCount = watchedCount,
            totalCount = steps.size,
            upNextStep = upNext
        )
    }

    suspend fun resolveMissingSequencePosters(
        email: String,
        sequenceId: String,
        driveMovies: List<DesktopMediaItem>,
        driveSeries: List<DesktopMediaItem>
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank() || sequenceId.isBlank()) return@withContext false

        val targetSequence = synchronized(getProfileLock(email)) {
            loadLocalSync(email).firstOrNull { it.id == sequenceId && !it.isDeleted }
        } ?: return@withContext false

        if (targetSequence.items.none { it.posterUrl.isNullOrBlank() }) {
            return@withContext false
        }

        val drivePosterMap = HashMap<String, String>()
        (driveMovies.asSequence() + driveSeries.asSequence()).forEach { media ->
            val url = media.thumbnailUrl?.trim().orEmpty()
            if (url.isNotBlank() && DesktopCanonicalImageCache.classifyProvenance(url) == ArtworkProvenance.OFFICIAL_CATALOG) {
                val norm = DesktopDriveCatalogMatcher.normalizeTitle(media.title)
                if (norm.isNotBlank()) {
                    drivePosterMap.putIfAbsent(norm, url)
                }
            }
        }

        val watchlistPosterMap = HashMap<String, String>()
        DesktopWatchlistManager.getVisibleEntries(email).forEach { entry ->
            val url = entry.posterUrl?.trim().orEmpty()
            if (url.isNotBlank()) {
                if (entry.normalizedTitle.isNotBlank()) {
                    watchlistPosterMap.putIfAbsent(entry.normalizedTitle, url)
                }
                val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(entry.title)
                if (catalogNorm.isNotBlank()) {
                    watchlistPosterMap.putIfAbsent(catalogNorm, url)
                }
            }
        }

        val resolvedByItemId = ConcurrentHashMap<String, String>()
        val itemsToFetch = mutableListOf<SequenceEntryItem>()

        for (item in targetSequence.items) {
            if (!item.posterUrl.isNullOrBlank()) continue
            val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(item.title)
            val localPoster = drivePosterMap[catalogNorm]
                ?: drivePosterMap[item.normalizedTitle]
                ?: watchlistPosterMap[item.normalizedTitle]
                ?: watchlistPosterMap[catalogNorm]
            if (!localPoster.isNullOrBlank()) {
                resolvedByItemId[item.id] = localPoster
                DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                    canonicalKey = "sequence_poster_${item.id}",
                    officialUrl = localPoster,
                    linkedMediaId = item.driveId
                )
            } else if (attemptedSequencePosterKeys.add("${sequenceId}_${item.id}")) {
                itemsToFetch.add(item)
            }
        }

        if (itemsToFetch.isNotEmpty()) {
            val semaphore = Semaphore(4)
            coroutineScope {
                itemsToFetch.map { item ->
                    async {
                        semaphore.withPermit {
                            val resolvedUrl = runCatching {
                                val query = if (item.releaseYear > 0) "${item.title} (${item.releaseYear})" else item.title
                                if (item.mediaType == WatchlistMediaType.SERIES) {
                                    DesktopOnlineMetadataResolver.resolveSeries(query).posterUrl
                                } else {
                                    DesktopOnlineMetadataResolver.resolveMovie(query).posterUrl
                                }.trim()
                            }.getOrNull().orEmpty()

                            if (resolvedUrl.isNotBlank()) {
                                resolvedByItemId[item.id] = resolvedUrl
                                DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                                    canonicalKey = "sequence_poster_${item.id}",
                                    officialUrl = resolvedUrl,
                                    linkedMediaId = item.driveId
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        if (resolvedByItemId.isEmpty()) return@withContext false

        synchronized(getProfileLock(email)) {
            val local = loadLocalSync(email)
            val idx = local.indexOfFirst { it.id == sequenceId && !it.isDeleted }
            if (idx < 0) return@withContext false
            val current = local[idx]
            var anyUpdated = false
            val updatedItems = current.items.map { item ->
                if (!item.posterUrl.isNullOrBlank()) {
                    item
                } else {
                    val resolved = resolvedByItemId[item.id]
                    if (!resolved.isNullOrBlank()) {
                        anyUpdated = true
                        item.copy(posterUrl = resolved)
                    } else {
                        item
                    }
                }
            }
            if (!anyUpdated) return@withContext false

            val now = System.currentTimeMillis()
            val updatedSequence = current.copy(
                items = updatedItems,
                updatedAt = if (now > current.updatedAt) now else current.updatedAt + 1L
            )
            val candidate = local.toMutableList().apply {
                this[idx] = updatedSequence
            }
            commitCandidateListLocked(email, local, candidate)
        }
    }

    fun findNextInAnySequence(
        email: String,
        completedTitle: String,
        completedDriveId: String? = null,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ): SequenceStepProgress? {
        if (email.isBlank() || (completedTitle.isBlank() && completedDriveId.isNullOrBlank())) {
            return null
        }
        val cleanDriveId = completedDriveId?.trim()?.takeIf { it.isNotBlank() }
        val queryCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(completedTitle)
        val queryWatchlistNorm = DesktopWatchlistManager.normalizeTitle(completedTitle)
        val queryYear = DesktopWatchlistManager.extractYear(completedTitle)

        for (sequence in getVisibleSequences(email)) {
            val progress = computeProgress(email, sequence, driveMovies, driveSeries)
            val matchedIdx = progress.steps.indexOfFirst { step ->
                val item = step.item
                val driveMatch = cleanDriveId != null && (
                    item.driveId == cleanDriveId ||
                        step.matchedDriveMedia?.id == cleanDriveId
                    )
                if (driveMatch) return@indexOfFirst true

                val itemCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(item.title)
                val itemWatchlistNorm = item.normalizedTitle.ifBlank { DesktopWatchlistManager.normalizeTitle(item.title) }
                val titleMatch = (queryCatalogNorm.isNotBlank() && itemCatalogNorm == queryCatalogNorm) ||
                    (queryWatchlistNorm.isNotBlank() && itemWatchlistNorm == queryWatchlistNorm)
                if (!titleMatch) return@indexOfFirst false

                queryYear == null || item.releaseYear <= 0 || abs(item.releaseYear - queryYear) <= 1
            }

            if (matchedIdx >= 0) {
                val nextUnwatched = progress.steps
                    .drop(matchedIdx + 1)
                    .firstOrNull { !it.isWatched }
                if (nextUnwatched != null) return nextUnwatched
            }
        }
        return null
    }

    private fun linkItemsToDriveCatalog(
        items: List<SequenceEntryItem>,
        driveMovies: List<DesktopMediaItem>,
        driveSeries: List<DesktopMediaItem>
    ): List<SequenceEntryItem> {
        if (driveMovies.isEmpty() && driveSeries.isEmpty()) return items
        return items.map { item ->
            val matched = matchDriveMediaItem(item, driveMovies, driveSeries) ?: return@map item
            item.copy(
                driveId = matched.id.takeIf { it.isNotBlank() } ?: item.driveId,
                posterUrl = item.posterUrl?.takeIf { it.isNotBlank() }
                    ?: matched.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: matched.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
            )
        }
    }

    private fun matchDriveMediaItem(
        item: SequenceEntryItem,
        driveMovies: List<DesktopMediaItem>,
        driveSeries: List<DesktopMediaItem>
    ): DesktopMediaItem? {
        val pool = when (item.mediaType) {
            WatchlistMediaType.SERIES -> driveSeries
            WatchlistMediaType.MOVIE -> driveMovies
        }.ifEmpty { driveMovies + driveSeries }

        if (pool.isEmpty()) return null

        val cleanDriveId = item.driveId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanDriveId != null) {
            pool.firstOrNull { it.id == cleanDriveId }?.let { return it }
        }

        val itemCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(item.title)
            .ifBlank { item.normalizedTitle }
        val itemWatchlistNorm = DesktopWatchlistManager.normalizeTitle(item.title)
        if (itemCatalogNorm.isBlank() && itemWatchlistNorm.isBlank()) return null

        return pool.firstOrNull { candidate ->
            if (candidate.isSeries != (item.mediaType == WatchlistMediaType.SERIES)) {
                return@firstOrNull false
            }
            val candidateCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(candidate.title)
            val candidateWatchlistNorm = DesktopWatchlistManager.normalizeTitle(candidate.title)
            val titleMatches = (itemCatalogNorm.isNotBlank() && candidateCatalogNorm == itemCatalogNorm) ||
                (itemWatchlistNorm.isNotBlank() && candidateWatchlistNorm == itemWatchlistNorm)
            if (!titleMatches) return@firstOrNull false

            val candidateYear = DesktopWatchlistManager.extractYear(candidate.releaseYear)
                ?: DesktopWatchlistManager.extractYear(candidate.title)
            if (item.releaseYear > 0 && candidateYear != null && abs(item.releaseYear - candidateYear) > 1) {
                return@firstOrNull false
            }
            true
        }
    }
}
