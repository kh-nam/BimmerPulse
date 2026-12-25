package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScanProgressRepository
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
import com.bimmerpulse.data.probe.ScannedDid
import com.bimmerpulse.data.probe.confirmed
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Stores scan progress in Preferences DataStore, one string entry per target and range:
 * first line "<nextIndex> <total>", then one line per found DID "<ecu|-> <did> <C|I> <hex bytes|-> [label]".
 * An unreadable file or entry counts as "nothing saved": a scan can always start over.
 *
 * The DIDs that ever answered are also kept in one entry of their own, "<ecu> <did> [label]" per line.
 */
class DataStoreScanProgressRepository(private val dataStore: DataStore<Preferences>) : ScanProgressRepository {

    override suspend fun load(key: String): ScanProgress? =
        read()[progressKey(key)]?.let(::decodeOrNull)

    override suspend fun save(key: String, progress: ScanProgress) = write {
        it.rememberEntry(key) // what is overwritten may be from an earlier app version
        it.remember(progress.confirmed())
        it[progressKey(key)] = encode(progress)
    }

    override suspend fun clear(key: String) = write {
        it.rememberEntry(key)
        it.remove(progressKey(key))
    }

    override suspend fun confirmedDids(): List<DidRequest> {
        val preferences = read()
        val inProgress = preferences.asMap().entries
            .filter { it.key.name.startsWith(PROGRESS_PREFIX) }
            .sortedBy { it.key.name }
            .flatMap { (it.value as? String)?.let(::decodeOrNull)?.confirmed().orEmpty() }
        return (remembered(preferences) + inProgress).distinctBy { it.ecu to it.did }
    }

    private fun remembered(preferences: Preferences): List<DidRequest> =
        preferences[CONFIRMED_KEY].orEmpty().split('\n').mapNotNull { line ->
            val fields = line.split(' ')
            if (fields.size < 2) null else DidRequest(fields[0], fields[1], fields.getOrNull(2)?.let { runCatching { unescape(it) }.getOrNull() })
        }

    private fun MutablePreferences.remember(dids: List<DidRequest>) {
        if (dids.isEmpty()) return
        val all = (remembered(this) + dids).distinctBy { it.ecu to it.did }
        this[CONFIRMED_KEY] = all.joinToString("\n") { d -> "${d.ecu} ${d.did}" + d.label?.let { " ${escape(it)}" }.orEmpty() }
    }

    /** Progress saved by an earlier app version is not in the list of answered DIDs yet. */
    private fun MutablePreferences.rememberEntry(key: String) {
        this[progressKey(key)]?.let { text -> remember(decodeOrNull(text)?.confirmed().orEmpty()) }
    }

    private fun decodeOrNull(text: String): ScanProgress? = runCatching { decode(text) }.getOrNull()

    override suspend fun loadSelection(): ScanSelection? = read()[SELECTION_KEY]?.let { text ->
        runCatching {
            val (target, start, end) = text.split(' ')
            ScanSelection(ScanTarget.valueOf(target), unescape(start), unescape(end))
        }.getOrNull()
    }

    override suspend fun saveSelection(selection: ScanSelection) = write {
        it[SELECTION_KEY] = "${selection.target.name} ${escape(selection.startHex)} ${escape(selection.endHex)}"
    }

    private suspend fun read(): Preferences =
        dataStore.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }.first()

    /** Losing a progress update only means asking a few DIDs again, so a write error must not stop the scan. */
    private suspend fun write(change: (MutablePreferences) -> Unit) {
        try {
            dataStore.edit { change(it) }
        } catch (_: IOException) {
        }
    }

    private fun encode(progress: ScanProgress): String = buildString {
        append(progress.nextIndex).append(' ').append(progress.total)
        for (d in progress.found) {
            append('\n').append(d.ecu ?: NONE).append(' ').append(d.did).append(' ').append(if (d.complete) "C" else "I").append(' ')
            append(if (d.data.isEmpty()) NONE else d.data.joinToString("") { "%02X".format(it) })
            d.label?.let { append(' ').append(escape(it)) }
        }
    }

    private fun decode(text: String): ScanProgress {
        val lines = text.split('\n')
        val (nextIndex, total) = lines.first().split(' ').map { it.toInt() }
        require(nextIndex >= 0 && total >= 0)
        val found = lines.drop(1).map { line ->
            val fields = line.split(' ')
            ScannedDid(
                ecu = fields[0].takeIf { it != NONE },
                did = fields[1],
                complete = fields[2] == "C",
                data = if (fields[3] == NONE) emptyList() else fields[3].chunked(2).map { it.toInt(16) },
                label = fields.getOrNull(4)?.let(::unescape)
            )
        }
        return ScanProgress(nextIndex, total, found)
    }

    private fun escape(text: String) = URLEncoder.encode(text, Charsets.UTF_8.name())
    private fun unescape(text: String) = URLDecoder.decode(text, Charsets.UTF_8.name())

    private companion object {
        const val NONE = "-"
        const val PROGRESS_PREFIX = "scan_progress:"
        val SELECTION_KEY = stringPreferencesKey("scan_selection")
        val CONFIRMED_KEY = stringPreferencesKey("confirmed_dids")
        fun progressKey(key: String) = stringPreferencesKey("$PROGRESS_PREFIX$key")
    }
}
