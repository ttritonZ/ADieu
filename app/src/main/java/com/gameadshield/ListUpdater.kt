package com.gameadshield

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads and loads the HaGeZi lists for the chosen protection level.
 *
 * Lists are plain text files in the app's private storage, one folder, one file per list. A download is
 * written to a temporary file, checked for a sensible size, and only then swapped in, so a failed or
 * partial download never damages the copy that is working. ADieu's own traffic is not inside its VPN,
 * so downloads go out normally.
 */
object ListUpdater {
    private const val TAG = "ListUpdater"
    private const val MAX_BYTES = 25L * 1024 * 1024
    const val STALE_MS = 24L * 60 * 60 * 1000

    private val running = AtomicBoolean(false)

    @Volatile
    private var progress = ""

    @Volatile
    private var lastError = ""

    val busy: Boolean get() = running.get()

    private fun dir(ctx: Context): File = File(ctx.filesDir, "lists").also { it.mkdirs() }

    private fun fileFor(ctx: Context, l: HageziList) = File(dir(ctx), "${l.id}.txt")

    /** The lists the current settings call for. */
    fun wanted(ctx: Context): List<HageziList> = Level.listsFor(Prefs.level(ctx), Prefs.popupFake(ctx), Prefs.nsfw(ctx))

    fun isStale(ctx: Context): Boolean {
        if (wanted(ctx).any { !fileFor(ctx, it).exists() }) return true
        return System.currentTimeMillis() - Prefs.listsUpdatedAt(ctx) > STALE_MS
    }

    /** A line for the settings screen. */
    fun describe(ctx: Context): String {
        if (running.get()) return progress.ifEmpty { "Downloading lists..." }
        val have = wanted(ctx).all { fileFor(ctx, it).exists() }
        val at = Prefs.listsUpdatedAt(ctx)
        return when {
            have && at > 0 -> "Lists updated ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))} \u00b7 ${"%,d".format(Prefs.listsCount(ctx))} domains"
            lastError.isNotEmpty() -> lastError
            else -> "Lists not downloaded yet. Your built-in list is protecting you meanwhile."
        }
    }

    /** Starts a download in the background; does nothing if one is already running. [onDone] runs on the download thread. */
    fun update(ctx: Context, onDone: (ok: Boolean) -> Unit = {}) {
        if (!running.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread({
            var ok = false
            try {
                ok = run(app)
                // The person may have changed the level while this ran: do one more pass for the new settings.
                if (ok && isStale(app)) ok = run(app)
            } catch (t: Throwable) {
                Log.e(TAG, "update failed", t)
                lastError = "Couldn't update the lists. Using the last copy."
            } finally {
                running.set(false)
            }
            try {
                onDone(ok)
            } catch (_: Throwable) {
            }
        }, "list-update").start()
    }

    private fun run(ctx: Context): Boolean {
        val wanted = wanted(ctx)
        var allOk = true
        for (l in wanted) {
            progress = "Downloading ${l.label}..."
            if (!download(ctx, l)) {
                allOk = false
                lastError = "Couldn't download the ${l.label} list. Check your connection; the last copy stays in use."
            }
        }
        if (!allOk) return false
        // Tidy up: lists the current settings no longer need.
        for (l in HageziList.entries) if (l !in wanted) fileFor(ctx, l).delete()
        lastError = ""
        progress = "Loading lists..."
        val count = load(ctx).size
        Prefs.setListsUpdated(ctx, System.currentTimeMillis(), count)
        return true
    }

    private fun download(ctx: Context, l: HageziList): Boolean {
        val target = fileFor(ctx, l)
        val tmp = File(target.path + ".part")
        for (url in l.urls()) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "ADieu")
                if (conn.responseCode != 200) {
                    conn.disconnect()
                    continue
                }
                var entries = 0
                var bytes = 0L
                conn.inputStream.bufferedReader().use { reader ->
                    tmp.bufferedWriter().use { out ->
                        for (line in reader.lineSequence()) {
                            bytes += line.length + 1
                            if (bytes > MAX_BYTES) throw java.io.IOException("list too large")
                            out.write(line)
                            out.write('\n'.code)
                            val t = line.trim()
                            if (t.isNotEmpty() && !t.startsWith("#")) entries++
                        }
                    }
                }
                conn.disconnect()
                if (entries < l.minEntries) { // an error page or a broken file, not a real list
                    tmp.delete()
                    continue
                }
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) continue
                }
                return true
            } catch (e: Exception) {
                Log.w(TAG, "download failed: $url", e)
                tmp.delete()
            }
        }
        return false
    }

    /**
     * Reads the downloaded lists into one compact set. If the chosen level has not been downloaded yet
     * (for example right after switching level), the previously downloaded level is used until it arrives.
     */
    fun load(ctx: Context): DomainHashSet {
        val files = ArrayList<File>()
        val level = Prefs.level(ctx)
        val levelFile = fileFor(ctx, level.list)
        if (levelFile.exists()) {
            files.add(levelFile)
        } else {
            Level.entries.map { fileFor(ctx, it.list) }.firstOrNull { it.exists() }?.let { files.add(it) }
        }
        // The optional lists: only the ones that are switched on and already downloaded.
        for (l in wanted(ctx)) {
            if (l.id == level.list.id) continue
            fileFor(ctx, l).takeIf { it.exists() }?.let { files.add(it) }
        }
        val b = DomainHashSet.Builder()
        for (f in files) {
            try {
                f.bufferedReader().use { r -> for (line in r.lineSequence()) b.addLine(line) }
            } catch (e: Exception) {
                Log.w(TAG, "could not read ${f.name}", e)
            }
        }
        return b.build()
    }
}
