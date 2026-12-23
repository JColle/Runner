package com.jcolle.runner.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Keeps runs as files in [dir]. The summary has its own small file, so the run list doesn't have
 * to read every track.
 *
 * While a run is being recorded, each point is also added to a journal. If the app is killed
 * mid-run, [recoverUnfinished] turns what the journal holds into a saved run.
 */
class RunStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val pointsSerializer = ListSerializer(TrackPoint.serializer())
    private val journal = File(dir, "recording.jsonl")

    init {
        dir.mkdirs()
    }

    private fun summaryFile(id: String) = File(dir, "$id.summary.json")
    private fun pointsFile(id: String) = File(dir, "$id.points.json")

    @Synchronized
    fun list(): List<RunSummary> =
        dir.listFiles { file -> file.name.endsWith(".summary.json") }.orEmpty()
            .mapNotNull { file ->
                runCatching { json.decodeFromString(RunSummary.serializer(), file.readText()) }.getOrNull()
            }
            .sortedByDescending { it.startMs }

    fun contains(id: String) = summaryFile(id).exists()

    @Synchronized
    fun load(id: String): Run? {
        if (!contains(id)) return null
        return Run(
            json.decodeFromString(RunSummary.serializer(), summaryFile(id).readText()),
            json.decodeFromString(pointsSerializer, pointsFile(id).readText()),
        )
    }

    /** The summary goes last, so a run shows up in the list only once its track is on disk. */
    @Synchronized
    fun save(run: Run) {
        writeAtomically(pointsFile(run.summary.id), json.encodeToString(pointsSerializer, run.points))
        writeAtomically(summaryFile(run.summary.id), json.encodeToString(RunSummary.serializer(), run.summary))
    }

    @Synchronized
    fun delete(id: String) {
        summaryFile(id).delete()
        pointsFile(id).delete()
    }

    @Synchronized
    fun appendToJournal(point: TrackPoint) {
        journal.appendText(json.encodeToString(TrackPoint.serializer(), point) + "\n")
    }

    @Synchronized
    fun clearJournal() {
        journal.delete()
    }

    /** Call only when nothing is recording. Returns the recovered run, if there was one. */
    @Synchronized
    fun recoverUnfinished(): Run? {
        if (!journal.exists()) return null
        // The app can die halfway through a line, so skip any line that doesn't parse.
        val points = journal.readLines().mapNotNull { line ->
            runCatching { json.decodeFromString(TrackPoint.serializer(), line) }.getOrNull()
        }
        val run = if (points.size < 2) {
            null
        } else {
            Run.from(points, RunSource.GPS, Run.defaultTitle(points.first().timeMs) + " (recovered)")
        }
        if (run != null && !contains(run.summary.id)) save(run)
        clearJournal()
        return run
    }

    private fun writeAtomically(target: File, text: String) {
        val temp = File(dir, target.name + ".tmp")
        temp.writeText(text)
        if (!temp.renameTo(target)) throw IOException("Could not save ${target.name}")
    }
}
