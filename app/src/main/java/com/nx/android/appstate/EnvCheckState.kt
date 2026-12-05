package com.nx.android.appstate

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nx.android.data.AppLog
import com.nx.android.data.AppLocale
import com.nx.android.data.PrefsStore
import com.nx.android.data.PortRunner
import com.nx.android.data.PhantomFix
import com.nx.android.domain.DoctorOutput
import com.nx.android.domain.EnvCheck
import com.nx.android.domain.PhantomCheck
import com.nx.android.domain.environment.GuestProcessLauncher
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.Env
import com.nx.android.data.KeysStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.io.File
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * The environment's state: the two cheap facts the top bar's chip shows, and the doctor's rows.
 *
 * The facts are read from the filesystem, so they are read again whenever the screen comes back and whenever
 * the player changed one of them (the environment was prepared, the keys were replaced). The doctor runs a
 * python inside the rootfs - seconds, not milliseconds - so it only runs when the player asks for it, and its
 * rows stay until the next run.
 *
 * Android's limit on the app's child processes is a third fact: reading it runs a program, so it is read on
 * a thread of its own and lands here when it is there.
 */
@Singleton
class EnvCheckState @Inject constructor(
    private val env: Env,
    private val guestLauncher: GuestProcessLauncher,
    private val prefs: PrefsStore,
    private val locale: AppLocale,
    private val paths: AppPaths,
    private val keysStore: KeysStore,
    @ApplicationContext private val app: Context,
) {

    /** The environment is prepared (the rootfs, the tool tree and the engine are there) */
    var envReady by mutableStateOf(false); private set

    /** The keys file the app uses (the setup and the settings page write the same one) */
    var keysPath by mutableStateOf(""); private set

    /** The keys file is there */
    var keysOk by mutableStateOf(false); private set

    /** The phone's environment was built with the payload the app carries (a mismatch means a rebuild is due) */
    var stampOk by mutableStateOf(true); private set

    /** The payload's stamp, short form for the screen (empty when the app carries no payload) */
    var stampShort by mutableStateOf(""); private set

    /** The free space where the environment lives (GB) */
    var diskFreeGB by mutableStateOf(0.0); private set

    /** The space the environment needs unpacked (GB, from the payload's manifest; 0 when it carries none) */
    var payloadNeedGB by mutableStateOf(0.0); private set

    /** The facts have been read: before that, the chip says it is checking */
    var known by mutableStateOf(false); private set

    /**
     * The environment is being unpacked again (the app brought a newer rootfs). The old tree keeps
     * working until the new one is whole, but the chip says what is going on.
     */
    var preparing by mutableStateOf(false)

    /**
     * The chip's verdict: the two cheap facts and the child-process limit's state.
     *
     * It is read out of the facts instead of being kept, because the limit's state arrives later than the
     * other two (it is read on a thread of its own): a kept value would go stale and the chip would stay
     * green after the limit was found to be on.
     */
    val chip: EnvCheck.Chip
        get() = if (!known) EnvCheck.Chip.CHECKING
        else EnvCheck.chip(envReady, keysOk, if (phantomKnown) phantom else null, preparing)

    /** The doctor is running */
    var running by mutableStateOf(false); private set

    /** The doctor has run: its rows are below */
    var checked by mutableStateOf(false); private set

    /** The rows the doctor printed */
    var rows by mutableStateOf(listOf<EnvCheck.Row>()); private set

    /** The doctor ran, but nothing came out that could be read */
    var noOutput by mutableStateOf(false); private set

    /** Android's limit on the app's child processes: the porter is one of them */
    var phantom by mutableStateOf(PhantomCheck.Status.UNKNOWN); private set

    /** The limit's state has been read: before that, the row says nothing */
    var phantomKnown by mutableStateOf(false); private set

    /** A read of the limit is running: another one does not start */
    @Volatile private var phantomReading = false

    /** Reads the facts again */
    fun refresh() {
        envReady = env.ready
        // a keys copy the app already holds (the R0-era one included) becomes the setting before it is read
        keysStore.adopt()
        keysPath = prefs.keys
        keysOk = keysPath.isNotBlank() && File(keysPath).isFile()
        // the payload's stamp against the phone's own: a mismatch is a rebuild that is due
        val want = env.payloadStamp
        stampOk = want.isEmpty() || want == env.storedStamp
        stampShort = want.take(12)
        payloadNeedGB = env.payloadBytes / 1e9
        diskFreeGB = try {
            android.os.StatFs(paths.files.absolutePath).availableBytes / 1e9
        } catch (e: Exception) {
            0.0
        }
        known = true
        refreshPhantom()
    }

    /**
     * Reads Android's limit on the app's child processes.
     *
     * Reading it runs `device_config`, so it happens on a thread of its own: the screen shows the row as
     * soon as the answer is there. A read that is already running is left alone - the answer does not
     * change between two reads.
     */
    fun refreshPhantom() {
        if (phantomReading) return
        phantomReading = true
        thread(name = "phantom-check") {
            val s = try {
                PhantomFix.status(app)
            } catch (e: Exception) {
                AppLog.line("[RED] the child-process limit could not be read: ${e.message}")
                PhantomCheck.Status.UNKNOWN
            }
            Handler(Looper.getMainLooper()).post {
                phantom = s
                phantomKnown = true
                phantomReading = false
            }
        }
    }

    /**
     * Runs the doctor's check and puts its rows here.
     *
     * The raw output goes into the buffer and no further: the checklist shows the rows, and a run that
     * cannot be parsed says so instead of pretending. The app's own log keeps to what the app itself
     * has to say.
     */
    fun runDoctor() {
        if (running) return
        running = true
        checked = false
        noOutput = false
        rows = listOf()
        val out = StringBuilder()
        PortRunner(env, guestLauncher, locale::str) { line -> out.appendLine(line) }
            .doctor(keysPath, json = true) {
                running = false
                val parsed = DoctorOutput.rows(out.toString())
                if (parsed == null) {
                    noOutput = true
                } else {
                    rows = EnvCheck.rows(parsed)
                }
                checked = true
            }
    }
}
