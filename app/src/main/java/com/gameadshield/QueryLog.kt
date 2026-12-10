package com.gameadshield

import android.content.Context
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app-wide domain log. Wraps one [DomainLog] and keeps it in a file inside the app's private
 * storage ("querylog.tsv"), so the checked/unchecked tags survive restarts and reboots.
 * The service and the log screen run in the same process and share this object.
 */
object QueryLog {
    private val log = DomainLog()
    private var file: File? = null
    private var lastFlush = 0L

    private const val FLUSH_EVERY_MS = 5000L

    /** Domains the person has ticked. The DNS filter blocks these in addition to the built-in list. */
    val confirmed: Set<String> get() = log.confirmed

    /** Loads the saved log once; later calls do nothing. */
    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.filesDir, "querylog.tsv")
        file = f
        try {
            if (f.exists()) log.load(f.readText())
        } catch (_: IOException) {
            // Unreadable file: start with an empty log.
        }
    }

    fun record(domain: String, game: String?) = log.record(domain, game, System.currentTimeMillis())

    fun setChecked(domain: String, checked: Boolean) {
        log.setChecked(domain, checked)
        flush() // a tick is a decision the person made: save it right away
    }

    fun entries(checked: Boolean?): List<DomainLog.Entry> = log.entries(checked)
    fun countChecked(): Int = log.countChecked()
    fun countUnchecked(): Int = log.countUnchecked()

    fun clearUnchecked() {
        log.clearUnchecked()
        flush()
    }

    fun exportText(kind: DomainLog.ExportKind = DomainLog.ExportKind.CHECKED): String =
        log.exportText(today(), kind)

    /** Suggested file name for an export, e.g. "adieu-checked-2026-12-10.txt". */
    fun exportFileName(kind: DomainLog.ExportKind): String {
        val what = when (kind) {
            DomainLog.ExportKind.CHECKED -> "checked"
            DomainLog.ExportKind.UNCHECKED -> "unchecked"
            DomainLog.ExportKind.BOTH -> "domains"
        }
        return "adieu-$what-${today()}.txt"
    }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Cheap to call often: writes at most every few seconds, and only if something changed. */
    fun flushIfDirty() {
        if (log.isDirty() && System.currentTimeMillis() - lastFlush >= FLUSH_EVERY_MS) flush()
    }

    /** Writes the log to disk now (via a temp file, so a crash mid-write can't corrupt it). */
    @Synchronized
    fun flush() {
        val f = file ?: return
        if (!log.takeDirty()) return
        lastFlush = System.currentTimeMillis()
        try {
            val tmp = File(f.path + ".tmp")
            tmp.writeText(log.serialize())
            if (!tmp.renameTo(f)) throw IOException("rename failed")
        } catch (_: IOException) {
            log.markDirty() // try again on the next flush
        }
    }
}
