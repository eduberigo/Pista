package com.eduberigo.pista

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import androidx.compose.runtime.mutableStateOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.tanh

/**
 * Mixer: dois decks, crossfader, master e fone.
 * Saídas: 0 = estéreo; 1 = dividida (mix no lado esquerdo, fone no direito, com cabo divisor);
 * 2 = interface USB de 4 canais (1-2 mix, 3-4 fone).
 */
class Engine {
    val decks = arrayOf(Deck(0), Deck(1))
    @Volatile var xfade = 0.5f
    @Volatile var master = 0.85f
    @Volatile var cueMix = 0.0f
    @Volatile var quantize = true
    /** Normaliza o volume das músicas (auto gain pela análise). */
    @Volatile var autoGain = true
        set(v) { field = v; for (d in decks) d.autoGain = v }
    @Volatile var curve = 0
    @Volatile var outMode = 0
    @Volatile var leader = 0
    @Volatile var peakL = 0f
    @Volatile var peakR = 0f
    @Volatile var latencyMs = 0
    val outStatus = mutableStateOf("")

    @Volatile private var running = false
    private var sx = 0.5f
    private var sv0 = 1f
    private var sv1 = 1f
    @Volatile private var restart = false

    val isPlaying: Boolean get() = decks[0].playing || decks[1].playing

    fun loadPrefs() {
        val p = Pista.prefs
        outMode = p.getInt("outMode", 0)
        curve = p.getInt("curve", 0)
        quantize = p.getBoolean("quantize", true)
        autoGain = p.getBoolean("autoGain", true)
        val r = p.getFloat("range", 0.08f).toDouble()
        for (d in decks) d.range = r
    }

    fun changeOutMode(m: Int) {
        outMode = m
        Pista.prefs.edit().putInt("outMode", m).apply()
        restart = true
    }

    fun start() {
        if (running) return
        running = true
        Thread({ loop() }, "pista-audio").start()
    }

    // ---------- comandos ----------

    /** Latência de saída medida (s) e compensação do toque na tela (ms, ajustável). */
    @Volatile var outLatSec = 0.0
    var touchMs: Int
        get() = Pista.prefs.getInt("touchMs", 35)
        set(v) { Pista.prefs.edit().putInt("touchMs", v).apply() }

    /**
     * Play. Com Q ligado e o outro deck tocando, a entrada cai exatamente na batida que você ouviu:
     * - tocou logo depois da batida (o normal, por causa do tempo de reação/latência): entra já, adiantado
     *   o tanto que passou, como se tivesse entrado em cima da batida;
     * - tocou um pouco antes: fica armado e entra no ponto exato da batida.
     */
    fun togglePlay(d: Deck) {
        val dl = d.loaded ?: return
        if (d.playing) { d.playing = false; return }
        if (!d.armAt.isNaN()) { d.armAt = Double.NaN; return }
        // chegou ao fim: o play recomeça do início da música
        var startPos = d.pos
        if (d.pos >= dl.frames - SR * 0.5) startPos = dl.track.startCue * SR
        val m = decks[1 - d.index]
        val ml = m.loaded
        if ((quantize || d.sync) && ml != null && m.playing && ml.track.bpm > 0 && dl.track.bpm > 0) {
            val perM = ml.track.period * SR
            val ancM = ml.track.anchor * SR
            val perD = dl.track.period * SR
            val ancD = dl.track.anchor * SR
            // o que você ouviu do outro deck (desconta latência de saída + toque)
            val heard = m.pos - (outLatSec + touchMs / 1000.0) * SR * m.rate
            // com SYNC: casa os compassos (downbeat com downbeat); só Q: casa a batida
            val mod = if (d.sync) 4.0 else 1.0
            var dPh = ((startPos - ancD) / perD) % mod
            if (dPh < 0) dPh += mod
            val mb = (heard - ancM) / perM
            val k = kotlin.math.round((mb - dPh) / mod)
            d.armPos = startPos
            d.armAt = ancM + (k * mod + dPh) * perM
            return
        }
        if (startPos != d.pos) d.seek(startPos)
        d.playing = true
    }

    /**
     * SYNC: só um deck fica aceso por vez — o que está seguindo. O outro é o MASTER (manda no andamento).
     * Ligar o SYNC do outro lado inverte os papéis.
     */
    fun toggleSync(d: Deck) {
        if (d.sync) {
            d.pitch = (d.rate - 1.0).coerceIn(-0.5, 0.5)
            d.sync = false
            return
        }
        val o = decks[1 - d.index]
        if (o.sync) {
            // o outro deixa de seguir e passa a mandar, no andamento em que já estava
            o.pitch = (o.rate - 1.0).coerceIn(-0.5, 0.5)
            o.sync = false
        }
        leader = o.index
        d.sync = true
        // SYNC sempre tenta juntar os downbeats dos dois decks
        if (o.loaded != null && o.bpm > 0 && o.playing) align(d, bar = true)
    }

    /** Quantas batidas do líder cabem numa batida deste deck (0,5, 1 ou 2…). */
    private fun syncRatio(d: Deck): Pair<Double, Double>? {
        val m = decks[leader]
        if (m === d) return null
        val db = d.bpm
        val mb = m.bpm
        if (db <= 0 || mb <= 0 || m.loaded == null) return null
        val mEff = mb * (1.0 + m.pitch)
        var r = mEff / db
        var mult = 1.0
        while (r > 1.5) { r /= 2; mult *= 2 }
        while (r < 0.75) { r *= 2; mult /= 2 }
        return r to mult
    }

    /** Encaixa a fase deste deck no líder: na batida, ou no compasso inteiro. */
    fun align(d: Deck, bar: Boolean) {
        val m = decks[1 - d.index]
        val dl = d.loaded ?: return
        val ml = m.loaded ?: return
        if (dl.track.bpm <= 0 || ml.track.bpm <= 0) return
        val dp = dl.track.period * SR
        val mp = ml.track.period * SR
        var mult = 1.0
        val r0 = (ml.track.bpm * m.rate) / (dl.track.bpm * d.rate)
        var r = r0
        while (r > 1.5) { r /= 2; mult *= 2 }
        while (r < 0.75) { r *= 2; mult /= 2 }
        val mBeats = (m.pos - ml.track.anchor * SR) / mp
        val target = mBeats / mult
        val dBeats = (d.pos - dl.track.anchor * SR) / dp
        val mod = if (bar) 4.0 else 1.0
        var diff = (target - dBeats) % mod
        if (diff < 0) diff += mod
        if (diff > mod / 2) diff -= mod
        d.seek(d.pos + diff * dp)
    }

    // ---------- áudio ----------

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (running) {
            try {
                runTrack()
            } catch (e: Throwable) {
                Pista.main.post { outStatus.value = "Erro de áudio: ${e.message}" }
                Thread.sleep(500)
            }
        }
    }

    private fun findUsb(am: AudioManager): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            (it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET) &&
                (it.channelCounts.isEmpty() || it.channelCounts.any { c -> c >= 4 })
        }

    private fun build(rate: Int, ch: Int): AudioTrack {
        val fmtB = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
        if (ch == 4) fmtB.setChannelIndexMask(0xF) else fmtB.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
        val minBuf = AudioTrack.getMinBufferSize(
            rate,
            if (ch == 4) AudioFormat.CHANNEL_OUT_QUAD else AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(fmtB.build())
            .setBufferSizeInBytes(max(minBuf * 2, BLOCK * ch * 4 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    private fun runTrack() {
        restart = false
        val am = Pista.app.getSystemService(AudioManager::class.java)!!
        val rate = (am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000)
            .takeIf { it in 8000..192000 } ?: 48000
        var mode = outMode
        var ch = 2
        var at: AudioTrack? = null
        if (mode == 2) {
            val usb = findUsb(am)
            if (usb != null) {
                try {
                    val t = build(rate, 4)
                    t.setPreferredDevice(usb)
                    at = t
                    ch = 4
                    Pista.main.post { outStatus.value = "USB 4 canais: ${usb.productName}" }
                } catch (e: Exception) {
                    at = null
                }
            }
            if (at == null) {
                mode = 1
                Pista.main.post { outStatus.value = "Interface USB de 4 canais não encontrada; usando saída dividida" }
            }
        } else {
            Pista.main.post { outStatus.value = "" }
        }
        val track = at ?: build(rate, 2)
        // latência baixa: começa com um buffer pequeno e só aumenta se houver falhas (underrun)
        var bufFrames = BLOCK * 2
        runCatching { track.setBufferSizeInFrames(bufFrames) }
        var lastUnder = track.underrunCount
        var written = 0L
        var quiet = 0
        val ts = android.media.AudioTimestamp()
        var checkAt = System.nanoTime() + 500_000_000L
        track.play()
        val n = BLOCK
        val out = FloatArray(n * ch)
        val aL = FloatArray(n); val aR = FloatArray(n)
        val bL = FloatArray(n); val bR = FloatArray(n)
        var pv0 = 0f
        var pv1 = 0f
        var pm = master
        try {
            while (running && !restart) {
                val now = System.nanoTime()
                for (d in decks) {
                    if (d.bend != 0.0 && now - d.bendTime > 90_000_000L) d.bend = 0.0
                    var base = 1.0 + d.pitch
                    if (d.sync) {
                        val sr = syncRatio(d)
                        if (sr != null) { base = sr.first; d.pitch = base - 1.0 }
                    }
                    d.rate = base * (1.0 + d.bend + d.holdBend)
                }
                applyArms(n, rate)
                decks[0].render(aL, aR, n, rate)
                decks[1].render(bL, bR, n, rate)
                val blockSec = n.toFloat() / rate
                // crossfader e volumes: só tira o "degrau" entre toques (~8 ms), sem atraso perceptível
                val ax = 1f - kotlin.math.exp(-blockSec / 0.008f)
                sx += (xfade - sx) * ax
                sv0 += (decks[0].vol - sv0) * ax
                sv1 += (decks[1].vol - sv1) * ax
                val x = sx
                val g0: Float
                val g1: Float
                when (curve) {
                    3 -> {
                        g0 = if (x < 0.94f) 1f else ((1f - x) / 0.06f).coerceIn(0f, 1f)
                        g1 = if (x > 0.06f) 1f else (x / 0.06f).coerceIn(0f, 1f)
                    }
                    2 -> {
                        g0 = if (x <= 0.5f) 1f else cos((x - 0.5f) * PI).toFloat()
                        g1 = if (x >= 0.5f) 1f else cos((0.5f - x) * PI).toFloat()
                    }
                    1 -> {
                        // potência constante: volume total igual no curso inteiro (a entrada é rápida no começo)
                        g0 = cos(x * PI / 2).toFloat()
                        g1 = kotlin.math.sin(x * PI / 2).toFloat()
                    }
                    else -> {
                        // suave: a música que entra sobe devagar no começo do curso (−20 dB a 20%, −6 dB no meio)
                        val c = cos(x * PI / 2).toFloat()
                        val sn = kotlin.math.sin(x * PI / 2).toFloat()
                        g0 = c * c
                        g1 = sn * sn
                    }
                }
                val v0 = sv0 * g0
                val v1 = sv1 * g1
                val mv = master
                val c0 = decks[0].cueHead
                val c1 = decks[1].cueHead
                val cm = cueMix
                var pkL = 0f
                var pkR = 0f
                for (i in 0 until n) {
                    val t = (i + 1f) / n
                    val va = pv0 + (v0 - pv0) * t
                    val vb = pv1 + (v1 - pv1) * t
                    val mm = pm + (mv - pm) * t
                    val mL = clip((aL[i] * va + bL[i] * vb) * mm)
                    val mR = clip((aR[i] * va + bR[i] * vb) * mm)
                    if (abs(mL) > pkL) pkL = abs(mL)
                    if (abs(mR) > pkR) pkR = abs(mR)
                    var cL = 0f
                    var cR = 0f
                    if (c0) { cL += aL[i]; cR += aR[i] }
                    if (c1) { cL += bL[i]; cR += bR[i] }
                    if (!c0 && !c1) { cL = mL; cR = mR }
                    cL = cL * (1 - cm) + mL * cm
                    cR = cR * (1 - cm) + mR * cm
                    when {
                        ch == 4 -> {
                            out[i * 4] = mL; out[i * 4 + 1] = mR
                            out[i * 4 + 2] = clip(cL); out[i * 4 + 3] = clip(cR)
                        }
                        mode == 1 -> {
                            out[i * 2] = (mL + mR) * 0.5f
                            out[i * 2 + 1] = clip((cL + cR) * 0.5f)
                        }
                        else -> {
                            out[i * 2] = mL; out[i * 2 + 1] = mR
                        }
                    }
                }
                pv0 = v0; pv1 = v1; pm = mv
                peakL = pkL; peakR = pkR
                val w = track.write(out, 0, n * ch, AudioTrack.WRITE_BLOCKING)
                if (w < 0) break
                written += n
                if (now > checkAt) {
                    checkAt = now + 500_000_000L
                    // latência real até o alto-falante/fone (inclui Bluetooth quando o aparelho informa)
                    if (track.getTimestamp(ts)) {
                        val t = System.nanoTime()
                        val presented = ts.framePosition + (t - ts.nanoTime) * rate / 1e9
                        val lat = (written - presented) / rate
                        if (lat in 0.0..0.6) outLatSec = lat
                    }
                    val u = track.underrunCount
                    if (u > lastUnder && bufFrames < track.bufferCapacityInFrames) {
                        bufFrames = minOf(track.bufferCapacityInFrames, bufFrames + BLOCK)
                        runCatching { track.setBufferSizeInFrames(bufFrames) }
                        quiet = 0
                    } else if (u == lastUnder) {
                        // 8 s sem falhas: tenta voltar a um buffer menor (menos latência)
                        if (++quiet >= 16 && bufFrames > BLOCK * 2) {
                            bufFrames -= BLOCK
                            runCatching { track.setBufferSizeInFrames(bufFrames) }
                            quiet = 0
                        }
                    }
                    lastUnder = u
                    latencyMs = bufFrames * 1000 / rate
                }
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    /** Entradas armadas (play com Q): começa o deck na amostra exata da batida do outro deck. */
    fun applyArms(n: Int, rate: Int) {
    for (d in decks) {
        val a = d.armAt
        if (!a.isNaN()) {
            val m = decks[1 - d.index]
            if (!m.playing) {
                d.armAt = Double.NaN
            } else {
                val advM = SR.toDouble() / rate * m.rate
                val k = (a - m.pos) / advM
                if (k < n) {
                    // k = amostra deste bloco em que cai a batida (negativo = já passou: entra adiantado)
                    val kk = k
                    d.armAt = Double.NaN
                    val base = if (d.armPos.isNaN()) d.pos else d.armPos
                    d.armPos = Double.NaN
                    d.startNow(base - kk * (SR.toDouble() / rate * d.rate))
                }
            }
        }
    }
    }

    private fun clip(x: Float): Float {
        val a = abs(x)
        if (a <= 0.9f) return x
        val y = 0.9f + 0.1f * tanh((a - 0.9f) / 0.1f)
        return if (x < 0) -y else y
    }

    companion object {
        const val BLOCK = 256
    }
}
