package com.eduberigo.pista

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.offset
import kotlin.math.abs
import kotlin.math.max

private val decks get() = Pista.engine.decks

fun loopLabel(b: Double): String = when {
    b >= 1 && kotlin.math.abs(b - kotlin.math.round(b)) < 0.05 -> "${kotlin.math.round(b).toInt()}"
    b >= 1 -> "%.1f".format(b)
    else -> "1/${kotlin.math.round(1 / b).toInt()}"
}

@Composable
fun MainScreen(openLib: (Int) -> Unit, openSettings: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var tempoDeck by remember { mutableIntStateOf(-1) }
    var keyDeck by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(Color.Black).padding(top = 4.dp, bottom = 4.dp)) {
                DeckHeader(decks[0], true, Modifier.weight(1f), { openLib(0) }, { keyDeck = 0 })
                DeckHeader(decks[1], false, Modifier.weight(1f), { openLib(1) }, { keyDeck = 1 })
            }
            val zoom = remember { mutableFloatStateOf(Pista.prefs.getFloat("zoom", 8f)) }
            Column(Modifier.fillMaxWidth().height(if (tab == 0) 200.dp else 150.dp)) {
                DeckWaveH(decks[0], zoom, Modifier.weight(1f).fillMaxWidth())
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.Black))
                DeckWaveH(decks[1], zoom, Modifier.weight(1f).fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth().background(C.panel2).padding(horizontal = 4.dp, vertical = 3.dp)) {
                QuickRow(decks[0], Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                QuickRow(decks[1], Modifier.weight(1f))
            }
            TabBar(tab, { tab = it }, openSettings)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> PistaTab()
                    1 -> MixerTab()
                    else -> PadsTab()
                }
            }
            Transport { tempoDeck = it }
        }
        if (tempoDeck >= 0) TempoPanel(decks[tempoDeck]) { tempoDeck = -1 }
        if (keyDeck >= 0) KeyPanel(decks[keyDeck]) { keyDeck = -1 }
    }
}

@Composable
private fun DeckHeader(d: Deck, left: Boolean, modifier: Modifier, onOpen: () -> Unit, onKey: () -> Unit) {
    val t = d.ui.track
    d.ui.edits
    Column(modifier.padding(horizontal = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (left) Box(Modifier.clickable { onOpen() }) { Cover(d.ui.cover, d.index) }
            Column(
                Modifier.weight(1f).padding(horizontal = 6.dp),
                horizontalAlignment = if (left) Alignment.Start else Alignment.End,
            ) {
                Column(
                    Modifier.clickable { onOpen() },
                    horizontalAlignment = if (left) Alignment.Start else Alignment.End,
                ) {
                    Text(
                        t?.artist?.ifBlank { null } ?: "Deck ${d.index + 1}",
                        color = C.dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        t?.name ?: "Toque para escolher",
                        color = C.txt, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                HeaderLive(d, left, onKey)
            }
            if (!left) Box(Modifier.clickable { onOpen() }) { Cover(d.ui.cover, d.index) }
        }
        HeaderStatus(d)
        ProgressStrip(d, Modifier.padding(top = 4.dp).fillMaxWidth().height(10.dp))
    }
}

@Composable
private fun HeaderLive(d: Deck, left: Boolean, onKey: () -> Unit) {
    Tick.frame.longValue
    val l = d.loaded
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (l == null) return@Row
        val rem = (l.frames - d.pos) / SR
        val k = Keys.shifted(l.track.key, d.keyShift)
        val time = @Composable { Text("-" + fmtTime(rem), color = C.txt, fontSize = 18.sp) }
        val key = @Composable {
            // o tom é um botão: abre o painel de tom
            Text(
                (if (k >= 0) Keys.label(k) else "tom ?") + if (d.keyShift != 0) " (%+d)".format(d.keyShift) else "",
                color = if (k >= 0) Color(Keys.color(k)) else C.dim, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp))
                    .background(C.panel2).clickable { onKey() }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (left) { time(); key() } else { key(); time() }
    }
}

@Composable
private fun TabBar(tab: Int, onTab: (Int) -> Unit, openSettings: () -> Unit) {
    val names = listOf("PISTA", "MIXER", "CUES")
    Row(
        Modifier.fillMaxWidth().background(C.panel2).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        names.forEachIndexed { i, n ->
            Pill(n, Modifier.weight(1f), on = tab == i, fontSize = 12) { onTab(i) }
        }
        Pill("⚙", fontSize = 13) { openSettings() }
        Text("v${Pista.version}", color = C.dim, fontSize = 9.sp)
    }
}

// ---------------- TELA PISTA: ondas horizontais coladas + stems ----------------

@Composable
private fun PistaTab() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().background(C.panel2).padding(horizontal = 4.dp, vertical = 3.dp)) {
            LoopRow(decks[0], Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            LoopRow(decks[1], Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StemPanel(decks[0], Modifier.weight(1f))
            StemPanel(decks[1], Modifier.weight(1f))
        }
    }
}

@Composable
private fun LoopRow(d: Deck, modifier: Modifier) {
    Tick.frame.longValue
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("LOOP", color = C.dim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Pill("‹", Modifier.weight(1f), fontSize = 12) { d.loopStep(-1) }
        Pill(loopLabel(d.loopBeats), Modifier.weight(1.3f), on = d.loopOn, color = C.green, fontSize = 12) { d.toggleLoop() }
        Pill("›", Modifier.weight(1f), fontSize = 12) { d.loopStep(1) }
    }
}

/** Stems de um deck: VOZ, BATERIA e HARMONIA grandes (com corte); BAIXO, GUITARRA, PIANO e OUTROS menores. */
@Composable
private fun StemPanel(d: Deck, modifier: Modifier) {
    val ctx = LocalContext.current
    val ready = d.ui.stemsReady
    val mask = d.ui.muteMask
    val t = d.ui.track
    var resetKey by remember { mutableIntStateOf(0) }
    val key = resetKey to t?.id
    val col = C.deck(d.index)
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(C.panel).padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("STEMS ${d.index + 1}", color = col, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (ready) Text("zerar", color = C.dim, fontSize = 10.sp,
                modifier = Modifier.clickable { d.resetStems(); resetKey++ }.padding(horizontal = 4.dp))
        }
        if (!ready && t != null) StemStatus(d, t) { Processor.request(ctx, t) }
        Column(Modifier.alpha(if (ready) 1f else 0.35f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((g, name) in listOf(0 to "VOZ", 1 to "BATERIA", 2 to "HARMONIA")) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        DKnob(name, d.groupKnob[g], { d.groupKnob[g] = it }, key = key, color = col, size = 50.dp)
                        Pill("✕", Modifier.width(46.dp).height(30.dp), on = d.groupMuted(mask, g), color = C.red, fontSize = 11) { d.toggleGroup(g) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((k, name) in listOf(2 to "BAIXO", 3 to "GUIT.", 4 to "PIANO", 5 to "OUTROS")) {
                    DKnob(name, d.stemKnob[k], { d.setStemKnob(k, it) }, key = key, color = col, size = 34.dp)
                }
            }
        }
    }
}

@Composable
private fun StemStatus(d: Deck, t: Track, onSeparate: () -> Unit) {
    Pista.library.version.intValue
    val cur = Processor.currentId
    val p = Processor.progress.floatValue
    val st = Processor.status.value
    val text = when {
        t.stems -> "carregando stems…"
        cur == t.id -> "$st ${(p * 100).toInt()}%"
        Processor.isQueued(t.id) -> "na fila de separação"
        else -> null
    }
    if (text != null) Text(text, color = C.yellow, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    else Pill("SEPARAR AGORA", Modifier.fillMaxWidth(), fontSize = 10) { onSeparate() }
}

// ---------------- TRANSPORTE ----------------

@Composable
private fun Transport(onTempo: (Int) -> Unit) {
    val e = Pista.engine
    Column(
        Modifier.fillMaxWidth().background(C.panel).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SyncPill(decks[0], Modifier.width(70.dp))
            BpmBox(decks[0], Modifier.weight(1f), true) { onTempo(0) }
            QPill()
            BpmBox(decks[1], Modifier.weight(1f), false) { onTempo(1) }
            SyncPill(decks[1], Modifier.width(70.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CuePill(decks[0])
            PlayButton(decks[0])
            var xf by remember { mutableFloatStateOf(e.xfade) }
            HFader(xf, { xf = it; e.xfade = it }, Modifier.weight(1f).height(58.dp))
            PlayButton(decks[1])
            CuePill(decks[1])
        }
    }
}

/** CUE: toque volta ao início marcado; segure para marcar o início aqui. */
@Composable
private fun CuePill(d: Deck) {
    Pill("CUE", Modifier.width(48.dp).height(50.dp), fontSize = 12, instant = true, onLong = { d.setCue() }) { d.gotoCue() }
}

@Composable
private fun BpmBox(d: Deck, modifier: Modifier, left: Boolean, onClick: () -> Unit) {
    Tick.frame.longValue
    val pct = (d.rate - 1.0) * 100
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(C.panel2)
            .pointerInput(d) { detectTapGestures(onTap = { onClick() }) }
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalAlignment = if (left) Alignment.Start else Alignment.End,
    ) {
        Text(fmtBpm(d.effBpm) + " ▾", color = C.txt, fontSize = 20.sp)
        Text(
            (if (abs(pct) < 0.05) "BPM" else "BPM  %+.1f%%".format(pct)) + if (d.keylock) "  🔒" else "",
            color = C.dim, fontSize = 10.sp,
        )
        if (Pista.engine.decks[1 - d.index].sync) {
            Text(
                "MASTER", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(C.deck(d.index)).padding(horizontal = 5.dp),
            )
        }
    }
}

// ---------------- PAINÉIS (andamento e tom) ----------------

@Composable
private fun BottomPanel(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0xAA000000)).pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(C.panel)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun TempoPanel(d: Deck, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var pitch by remember { mutableFloatStateOf(d.pitch.toFloat()) }
    var range by remember { mutableFloatStateOf(d.range.toFloat()) }
    var keylock by remember { mutableStateOf(d.keylock) }
    BottomPanel(onClose) {
        TempoLive(d)
        Text("ANDAMENTO", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Slider(
            value = pitch.coerceIn(-range, range),
            onValueChange = {
                pitch = it
                if (d.sync) d.sync = false
                d.pitch = it.toDouble()
            },
            valueRange = -range..range,
            colors = SliderDefaults.colors(thumbColor = C.deck(d.index), activeTrackColor = C.deck(d.index)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (r in listOf(0.08f, 0.16f, 0.5f)) {
                Pill("±${(r * 100).toInt()}%", Modifier.weight(1f), on = range == r, fontSize = 11) {
                    range = r
                    d.range = r.toDouble()
                    Pista.prefs.edit().putFloat("range", r).apply()
                }
            }
            Pill("KEYLOCK", Modifier.weight(1.3f), on = keylock, color = C.green, fontSize = 11) {
                keylock = !keylock; d.keylock = keylock
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("◀◀ freia", Modifier.weight(1f), fontSize = 11, instant = true) { d.nudge(-0.04) }
            Pill("acelera ▶▶", Modifier.weight(1f), fontSize = 11, instant = true) { d.nudge(0.04) }
            Pill("ANDAMENTO ORIGINAL", Modifier.weight(1.8f), fontSize = 10) { pitch = 0f; d.resetTempo() }
        }
        Text("BPM DA MÚSICA", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TapButton(d, Modifier.weight(2f).height(56.dp))
            Pill("÷2", Modifier.weight(1f).height(56.dp), fontSize = 13) { d.scaleBpm(0.5) }
            Pill("×2", Modifier.weight(1f).height(56.dp), fontSize = 13) { d.scaleBpm(2.0) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("−0,01", Modifier.weight(1f), fontSize = 11) { d.fineBpm(-0.01) }
            Pill("+0,01", Modifier.weight(1f), fontSize = 11) { d.fineBpm(0.01) }
            Pill("AFINAR", Modifier.weight(1f), fontSize = 11) { d.refineBpm() }
            Pill("RESET BPM", Modifier.weight(1.3f), on = true, color = C.yellow, fontSize = 11) { d.restoreGrid(ctx) }
        }
        Text("RESET BPM volta ao BPM e à grade que a análise encontrou (desfaz tap, ÷2/×2 e ajustes).", color = C.dim, fontSize = 10.sp)
        Text("GRADE (O 1 DO COMPASSO)", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("1 ◀ batida", Modifier.weight(1f), fontSize = 11) { d.shiftDownbeat(-1) }
            Pill("1 AQUI", Modifier.weight(1.2f).height(48.dp), on = true, color = C.yellow, fontSize = 14,
                onLong = { d.downbeatHere(exact = true) }) { d.downbeatHere() }
            Pill("batida ▶ 1", Modifier.weight(1f), fontSize = 11) { d.shiftDownbeat(1) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("◀ 10 ms", Modifier.weight(1f), fontSize = 11) { d.nudgeGrid(-10.0) }
            Pill("10 ms ▶", Modifier.weight(1f), fontSize = 11) { d.nudgeGrid(10.0) }
        }
        Text("1 AQUI: toque = batida mais próxima da agulha · segure = posição exata.", color = C.dim, fontSize = 10.sp)
        Pill("FECHAR", Modifier.fillMaxWidth()) { onClose() }
    }
}

/** TAP mostrando o BPM sendo medido enquanto você bate. */
@Composable
private fun TapButton(d: Deck, modifier: Modifier) {
    Tick.frame.longValue
    val info = d.ui.tapInfo
    val label = if (info.isEmpty()) "TAP" else "TAP  " + fmtBpm(d.bpm)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Pill(label, Modifier.fillMaxWidth().weight(1f), on = info.isNotEmpty(), color = C.deck(d.index), fontSize = 15, instant = true) { d.tap() }
        if (info.isNotEmpty()) Text(info, color = C.green, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Tudo de tom num lugar: subir/descer, keylock, casar com o outro deck e corrigir o tom detectado. */
@Composable
private fun KeyPanel(d: Deck, onClose: () -> Unit) {
    var shift by remember { mutableIntStateOf(d.keyShift) }
    var keylock by remember { mutableStateOf(d.keylock) }
    var picking by remember { mutableStateOf(false) }
    d.ui.edits
    val t = d.track
    val o = decks[1 - d.index]
    BottomPanel(onClose) {
        Text("TOM — DECK ${d.index + 1}", color = C.deck(d.index), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (t == null) {
            Text("Carregue uma música.", color = C.dim)
        } else {
            val eff = Keys.shifted(t.key, shift)
            Text(
                if (eff >= 0) Keys.label(eff) else "Tom desconhecido",
                color = if (eff >= 0) Color(Keys.color(eff)) else C.dim, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                "Original da música: ${Keys.name(t.key).ifEmpty { "?" }}" +
                    (if (t.keyManual) " (corrigido à mão)" else " (detectado)") +
                    if (shift != 0) " · tocando %+d semitom(s)".format(shift) else "",
                color = C.dim, fontSize = 12.sp,
            )
            val ot = o.track
            if (ot != null && ot.key >= 0 && eff >= 0) {
                val ok = Keys.shifted(ot.key, o.keyShift)
                val rel = Match.relation(ok, eff)
                Text(
                    "Deck ${o.index + 1}: ${Keys.label(ok)} · " + (rel?.label ?: "não combina direto"),
                    color = if (rel != null) C.green else C.yellow, fontSize = 12.sp,
                )
            }
            Text("SUBIR / DESCER O TOM", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("− 1", Modifier.weight(1f).height(50.dp), fontSize = 15) { shift = (shift - 1).coerceAtLeast(-6); d.keyShift = shift }
                Text("%+d".format(shift), color = C.txt, fontSize = 20.sp, modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
                Pill("+ 1", Modifier.weight(1f).height(50.dp), fontSize = 15) { shift = (shift + 1).coerceAtMost(6); d.keyShift = shift }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("TOM ORIGINAL", Modifier.weight(1f), fontSize = 11) { shift = 0; d.keyShift = 0 }
                Pill("CASAR COM DECK ${o.index + 1}", Modifier.weight(1.3f), enabled = ot != null, fontSize = 11) {
                    val s = Keys.matchShift(t.key, Keys.shifted(ot?.key ?: -1, o.keyShift))
                    if (s != null) { shift = s; d.keyShift = s }
                }
            }
            Pill("KEYLOCK (andamento sem mudar o tom)", Modifier.fillMaxWidth(), on = keylock, color = C.green, fontSize = 11) {
                keylock = !keylock; d.keylock = keylock
            }
            Text("CORRIGIR O TOM DETECTADO", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Pill("ESCOLHER O TOM CERTO (${Keys.name(t.key).ifEmpty { "?" }})", Modifier.fillMaxWidth(), fontSize = 11) { picking = true }
            if (picking) KeyPicker(t, { d.setKey(it); picking = false }, { picking = false })
        }
        Pill("FECHAR", Modifier.fillMaxWidth()) { onClose() }
    }
}

@Composable
private fun HeaderStatus(d: Deck) {
    val t = d.ui.track
    val st = d.ui.status
    val ready = d.ui.stemsReady
    val cur = Processor.currentId
    val p = Processor.progress.floatValue
    val s = Processor.status.value
    val det = Processor.detail.value
    Pista.library.version.intValue
    val text = when {
        st.isNotEmpty() -> st
        t == null || ready || t.stems -> ""
        cur == t.id && s == "Em espera" -> "Faixas em espera: $det"
        cur == t.id -> "$s ${(p * 100).toInt()}%"
        s.startsWith("Baixando") -> "Baixando o modelo ${(p * 100).toInt()}%"
        Processor.isQueued(t.id) -> "Faixas: na fila (${s.lowercase()})"
        else -> ""
    }
    if (text.isNotEmpty()) Text(text, color = C.yellow, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Cover(b: Bitmap?, index: Int) {
    val img = remember(b) { b?.asImageBitmap() }
    Box(
        Modifier.size(50.dp).clip(RoundedCornerShape(6.dp)).background(C.panel2),
        contentAlignment = Alignment.Center,
    ) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("${index + 1}", color = C.deck(index), fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DKnob(
    label: String,
    initial: Float,
    set: (Float) -> Unit,
    min: Float = 0f,
    max: Float = 1f,
    def: Float = 0.5f,
    bipolar: Boolean = true,
    size: Dp = 44.dp,
    color: Color = C.accent,
    key: Any? = null,
) {
    var v by remember(key) { mutableFloatStateOf(initial) }
    Knob(v, { v = it; set(it) }, label, min = min, max = max, default = def, bipolar = bipolar, size = size, color = color)
}

@Composable
private fun MixerTab() {
    val e = Pista.engine
    Row(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 6.dp)) {
        MixColumn(decks[0], true, Modifier.weight(1f))
        Column(
            Modifier.width(70.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Meters(Modifier.weight(1f).width(30.dp).padding(vertical = 8.dp))
            DKnob("MASTER", e.master, { e.master = it }, def = 0.85f, bipolar = false, size = 36.dp)
            DKnob("FONE↔MIX", e.cueMix, { e.cueMix = it }, def = 0f, bipolar = false, size = 36.dp)
        }
        MixColumn(decks[1], false, Modifier.weight(1f))
    }
}

@Composable
private fun MixColumn(d: Deck, left: Boolean, modifier: Modifier) {
    var vol by remember { mutableFloatStateOf(d.vol) }
    var cue by remember { mutableStateOf(d.cueHead) }
    val col = C.deck(d.index)
    val fader: @Composable () -> Unit = {
        VFader(vol, { vol = it; d.vol = it }, Modifier.width(54.dp).fillMaxHeight(), col)
    }
    Row(modifier.fillMaxHeight()) {
        if (left) fader()
        Column(
            Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            DKnob("FILTRO", d.filter, { d.filter = it }, -1f, 1f, 0f, color = col)
            DKnob("AGUDO", d.eqHi, { d.eqHi = it })
            DKnob("MÉDIO", d.eqMid, { d.eqMid = it })
            DKnob("GRAVE", d.eqLow, { d.eqLow = it })
            DKnob("GANHO", d.trim, { d.trim = it }, size = 36.dp)
            GainLabel(d)
            Pill("FONE", on = cue, color = C.yellow, fontSize = 11) { cue = !cue; d.cueHead = cue }
        }
        if (!left) fader()
    }
}

@Composable
private fun Meters(modifier: Modifier) {
    val hold = remember { FloatArray(2) }
    Canvas(modifier) {
        Tick.frame.longValue
        val segs = 26
        val gap = 2f
        val bw = (size.width - gap) / 2
        val sh = (size.height - gap * (segs - 1)) / segs
        for (ch in 0 until 2) {
            val d = decks[ch]
            val v = d.peak * d.vol
            hold[ch] = max(v, hold[ch] * 0.92f)
            val lit = (hold[ch].coerceIn(0f, 1.2f) / 1.0f * segs).toInt()
            for (s in 0 until segs) {
                val y = size.height - (s + 1) * (sh + gap) + gap
                val c = when {
                    s >= segs - 3 -> C.red
                    s >= segs - 8 -> C.yellow
                    else -> C.green
                }
                drawRect(if (s < lit) c else Color(0xFF2A2C31), Offset(ch * (bw + gap), y), Size(bw, sh))
            }
        }
    }
}

@Composable
private fun PadsTab() {
    Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PadColumn(decks[0], Modifier.weight(1f))
        PadColumn(decks[1], Modifier.weight(1f))
    }
}

@Composable
private fun ColumnScope.Section(s: String) {
    Text(s, color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun ColumnScope.LoopPads(d: Deck) {
    Tick.frame.longValue
    Section("LOOP (em batidas · toque de novo para sair)")
    for (row in listOf(listOf(1.0, 2.0, 4.0, 8.0), listOf(12.0, 16.0, 32.0, 64.0))) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (b in row) {
                Pill(loopLabel(b), Modifier.weight(1f), on = d.loopOn && kotlin.math.abs(d.loopBeats - b) < 1e-6, color = C.green, fontSize = 11) { d.setLoop(b) }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Pill("IN", Modifier.weight(1f), on = d.loopInPending >= 0, color = C.yellow, fontSize = 11) { d.loopIn() }
        Pill("OUT", Modifier.weight(1f), fontSize = 11) { d.loopOut() }
        Pill("SAIR", Modifier.weight(1f), enabled = d.loopOn, fontSize = 11) { d.loopOn = false }
    }
}

@Composable
private fun PadColumn(d: Deck, modifier: Modifier) {
    val ctx = LocalContext.current
    d.ui.edits
    val t = d.ui.track
    Column(
        modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("DECK ${d.index + 1}", color = C.deck(d.index), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Section("HOT CUES (segure para apagar)")
        for (r in 0 until 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (c in 0 until 4) {
                    val i = r * 4 + c
                    val set = (t?.hotcues?.get(i) ?: -1.0) >= 0
                    Pill(
                        "${i + 1}", Modifier.weight(1f).height(42.dp), on = set, color = C.hot[i], fontSize = 12,
                        onLong = { d.clearHotCue(i) }, instant = true,
                    ) { d.hotCue(i) }
                }
            }
        }
        LoopPads(d)
        Section("INÍCIO DA MÚSICA (onde ela carrega)")
        Pill("INÍCIO AQUI", Modifier.fillMaxWidth(), fontSize = 11) { d.setCue() }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pill("NA BATERIA", Modifier.weight(1f), enabled = d.ui.stemsReady, fontSize = 10) { d.startAtDrums() }
            Pill("AUTOMÁTICO", Modifier.weight(1f), fontSize = 10) { d.resetCue() }
        }
        Text(
            if (d.ui.stemsReady) "NA BATERIA pula a introdução: vai para o 1º compasso em que a bateria entra."
            else "NA BATERIA fica disponível depois da separação das faixas.",
            color = C.dim, fontSize = 9.sp,
        )
    }
}

@Composable
private fun SyncPill(d: Deck, modifier: Modifier) {
    Tick.frame.longValue
    Pill("SYNC", modifier, on = d.sync, color = C.deck(d.index), fontSize = 12) { Pista.engine.toggleSync(d) }
}

@Composable
private fun QPill() {
    var q by remember { mutableStateOf(Pista.engine.quantize) }
    Pill("Q", on = q, color = C.green, fontSize = 12) {
        q = !q
        Pista.engine.quantize = q
        Pista.prefs.edit().putBoolean("quantize", q).apply()
    }
}

@Composable
private fun TempoLive(d: Deck) {
    Tick.frame.longValue
    val t = d.track
    Row(verticalAlignment = Alignment.Bottom) {
        Text("DECK ${d.index + 1}  ", color = C.deck(d.index), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(fmtBpm(d.effBpm), color = C.txt, fontSize = 30.sp)
        Text(
            "  original ${fmtBpm(d.bpm)}   %+.2f%%".format((d.rate - 1) * 100) + if (d.sync) "   SYNC" else "",
            color = C.dim, fontSize = 12.sp,
        )
    }
    if (t != null && t.key >= 0) {
        val k = Keys.shifted(t.key, d.keyShift)
        Text(
            "Tom: ${Keys.label(k)}" + if (d.keyShift != 0) "   original ${Keys.name(t.key)}" else "",
            color = Color(Keys.color(k)), fontSize = 13.sp,
        )
    }
}

/** Seletor para corrigir o tom: 12 maiores e 12 menores, com o número Camelot. */

@Composable
fun KeyPicker(t: Track, onPick: (Int) -> Unit, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tom de ${t.name}", maxLines = 2) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Atual: ${Keys.label(t.key)}" +
                        if (t.keyManual) " · corrigido à mão; o app tinha detectado ${Keys.name(t.keyAuto).ifEmpty { "—" }}" else " · detectado pelo app",
                    color = C.dim, fontSize = 12.sp,
                )
                for ((title, base) in listOf("MAIOR" to 0, "MENOR" to 12)) {
                    Text(title, color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    for (row in 0 until 3) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (c in 0 until 4) {
                                // ordem do ciclo de quintas, como na roda Camelot
                                val pc = (listOf(0, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10, 5)[row * 4 + c] + if (base == 12) 9 else 0) % 12
                                val k = base + pc
                                Pill(
                                    Keys.label(k), Modifier.weight(1f),
                                    on = t.key == k, color = Color(Keys.color(k)), fontSize = 10,
                                ) { onPick(k) }
                            }
                        }
                    }
                }
                if (t.keyManual) Pill("VOLTAR AO TOM DETECTADO", Modifier.fillMaxWidth(), fontSize = 11) { onPick(-1) }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Fechar") } },
    )
}

@Composable
private fun GainLabel(d: Deck) {
    Tick.frame.longValue
    if (d.track == null) return
    Text(
        (if (Pista.engine.autoGain) "auto " else "") + "%+.1f dB".format(d.gainDb),
        color = C.dim, fontSize = 9.sp,
    )
}


/**
 * Faixa de acesso rápido de cada deck (sempre visível, embaixo das ondas):
 * freia/acelera enquanto segura, e salto de −4, −1, +1, +4 batidas.
 */
@Composable
private fun QuickRow(d: Deck, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        HoldPill("◀◀", Modifier.weight(1f), { d.holdBend = -0.04 }, { d.holdBend = 0.0 })
        HoldPill("▶▶", Modifier.weight(1f), { d.holdBend = 0.04 }, { d.holdBend = 0.0 })
        Spacer(Modifier.width(3.dp))
        Pill("−4", Modifier.weight(1f), fontSize = 11, instant = true) { d.beatJump(-4.0) }
        Pill("−1", Modifier.weight(1f), fontSize = 11, instant = true) { d.beatJump(-1.0) }
        Pill("+1", Modifier.weight(1f), fontSize = 11, instant = true) { d.beatJump(1.0) }
        Pill("+4", Modifier.weight(1f), fontSize = 11, instant = true) { d.beatJump(4.0) }
    }
}

/** Botão que age enquanto está pressionado (freia/acelera). */
@Composable
private fun HoldPill(text: String, modifier: Modifier, onDown: () -> Unit, onUp: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (pressed) C.accent else C.btn)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onDown()
                    waitForUpOrCancellation()
                    pressed = false
                    onUp()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (pressed) Color.Black else C.txt, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
