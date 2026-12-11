package app.katmobile

import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.gson.JsonParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The app's side of key recovery, as desktop KAT's signal-menu "Recover key" (its `*_bf` jobs): a
 * long search the user starts on one remote's captures, runs in [RecoveryService] so it survives
 * the app going to the background, and ends by saving the key and re-decoding the remote's captures.
 * One search at a time. The key bytes are never shown — a car key is a vehicle secret, and the
 * others are reported only as a type and the remote's serial.
 */
object KeyRecovery {
    /** Which recovery a capture is eligible for, and the frames of the whole remote. */
    data class Candidate(
        val kind: String,
        /** For the button and messages: "HiTag2 key", "KeeLoq key", "JLR car key", "FAAC SLH seed". */
        val label: String,
        /** The remote, for the message: a serial or folded id, hex. */
        val serial: String,
        val captureIds: Set<String>,
        val frames: List<NativeRecover.Frame>,
    )

    /** A running search, for the UI and the service. */
    data class Running(
        val id: Long,
        val kind: String,
        val label: String,
        val serial: String,
        val captureIds: Set<String>,
        val percent: Int = 0,
        val engine: String = "CPU",
        val cpuFrom: Int = 0,
    )

    val running = MutableStateFlow<Running?>(null)
    /** The last finished result's message, for a one-shot notice in the UI. */
    val lastMessage = MutableStateFlow<String?>(null)

    private val HITAG2 = setOf("Fiat V1", "Fiat V2", "Renault V1", "Hitag2")

    /** The remotes recovered this session, not offered again even before their captures are
     * re-decoded. Read from the UI thread ([offer]) and written from the service's coroutine ([drive]). */
    private val recovered = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun field(c: Capture, key: String): String? =
        c.decode.takeIf { it.isNotBlank() }?.let {
            runCatching { JsonParser.parseString(it).asJsonObject[key]?.takeIf { v -> v.isJsonPrimitive }?.asString }.getOrNull()
        }

    /** Whether KAT knows the key of the remote [c] came from, as KAT's core decides it: a HiTag2
     * remote's decode says "encoder-capable" with or without a key, since its encoder can replay it,
     * so the core looks for a key that verifies the frame (one saved by a recovery too, also after
     * a restart). */
    private fun keyKnown(c: Capture): Boolean = NativeTx.actions(c.decode).key_known

    private fun frame(c: Capture): NativeRecover.Frame? {
        val data = field(c, "data") ?: return null
        val bits = c.decode.let { runCatching { JsonParser.parseString(it).asJsonObject["bits"]?.asInt }.getOrNull() } ?: return null
        return NativeRecover.Frame(c.protocol, data, field(c, "extra"), bits)
    }

    private fun kindOf(c: Capture): Pair<String, String>? = when {
        c.protocol == "Ford V1 (JLR)" -> "jlr" to "JLR car key"
        c.protocol == "FAAC SLH" -> "faac" to "FAAC SLH seed"
        c.protocol.startsWith("KeeLoq") -> "keeloq" to "KeeLoq key"
        c.protocol in HITAG2 -> "hitag2" to "HiTag2 key"
        else -> null
    }

    /** How a remote's captures are grouped: by folded id for JLR (the serial is enciphered), else
     * by serial. */
    private fun remoteKey(c: Capture, kind: String): String? = when (kind) {
        "jlr" -> field(c, "data")?.let { runCatching { (it.toULong(16) and 0xFFFFu).toString(16) }.getOrNull() }
        else -> c.serial.takeIf { it.isNotBlank() }
    }

    /** What the signal details offer for [selected]. */
    sealed interface Offer {
        /** Enough presses: the recovery can start. */
        data class Ready(val candidate: Candidate) : Offer
        /** An eligible protocol whose key is unknown, but not enough distinct presses yet. */
        data class NeedMore(val label: String, val have: Int, val need: Int) : Offer
        /** Not a recoverable capture (or its key is already known / was recovered). */
        data object None : Offer
    }

    /** The recovery offered for [selected] given all [captures]. */
    fun offer(selected: Capture, captures: List<Capture>): Offer {
        val (kind, label) = kindOf(selected) ?: return Offer.None
        if (keyKnown(selected)) return Offer.None
        val key = (remoteKey(selected, kind) ?: return Offer.None).lowercase()
        if ("$kind/$key" in recovered) return Offer.None
        val min = if (kind == "faac") 3 else 2
        val group = captures.filter { kindOf(it)?.first == kind && remoteKey(it, kind)?.lowercase() == key && !keyKnown(it) }
        // Distinct presses (different frames) only.
        val frames = group.mapNotNull(::frame).distinctBy { it.data to it.extra }
        return if (frames.size >= min) {
            Offer.Ready(Candidate(kind, label, key.uppercase(), group.map { it.id }.toSet(), frames))
        } else {
            Offer.NeedMore(label, frames.size, min)
        }
    }

    /** What a recovery does and roughly how long, for the button's hint. */
    fun hint(kind: String): String = when (kind) {
        "hitag2" -> "Two presses of the remote recover its HiTag2 key. On the phone's GPU if it has one, else the CPU — this can take a while."
        "keeloq" -> "Two presses recover a magic-serial KeeLoq key (a 2^32 search, GPU or CPU)."
        "jlr" -> "Two presses recover the fob's car key (a 2^32 search). The key is a vehicle secret and is not shown."
        "faac" -> "Three or more presses recover the remote's seed (a 2^32 search)."
        else -> ""
    }

    /** Whether a long search is running (only one at a time). */
    fun busy() = running.value != null

    /** Start [candidate]'s search in the foreground service. Returns an error, or null on success. */
    fun start(context: Context, candidate: Candidate): String? {
        if (busy()) return "A key recovery is already running"
        val dir = java.io.File(context.applicationContext.filesDir, "kat").apply { mkdirs() }.absolutePath
        val learning = if (candidate.kind == "keeloq") "auto" else null
        val started = NativeRecover.start(candidate.kind, candidate.frames, dir, learning, candidate.serial)
        val id = started.id ?: return started.error ?: "The recovery could not start"
        running.value = Running(id, candidate.kind, candidate.label, candidate.serial, candidate.captureIds)
        val intent = Intent(context, RecoveryService::class.java).setAction("START")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.applicationContext.startForegroundService(intent)
        else context.applicationContext.startService(intent)
        Hub.log("${candidate.label} recovery started · remote ${candidate.serial}")
        return null
    }

    /** Ask the running search to stop. */
    fun cancel() {
        running.value?.let { NativeRecover.cancel(it.id) }
    }

    /**
     * Drive the running search to completion (the service calls this): poll progress, and when it is
     * done, re-decode the remote's captures and report. Returns when there is nothing left to run.
     */
    suspend fun drive() {
        while (true) {
            val r = running.value ?: return
            val result = NativeRecover.take(r.id)
            if (result == null) {
                val p = NativeRecover.progress(r.id)
                running.value = r.copy(percent = p.percent, engine = p.engine, cpuFrom = p.cpu_from)
                delay(400)
                continue
            }
            // Don't offer this remote again, even before its captures are re-decoded.
            if (result.status == "found") recovered += "${r.kind}/${r.serial.lowercase()}"
            if (result.redecode) Hub.redecodeCaptures(r.captureIds)
            Hub.log(result.message)
            lastMessage.value = result.message
            running.value = null
            return
        }
    }
}
