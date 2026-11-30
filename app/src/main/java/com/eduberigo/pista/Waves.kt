package com.eduberigo.pista

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Barra fina de progresso da música (no lugar da onda pequena do topo).
 * Toque ou arraste para pular; a borda esquerda vai exatamente para o começo.
 */
@Composable
fun ProgressStrip(d: Deck, modifier: Modifier = Modifier) {
    val edits = d.ui.edits
    Canvas(
        modifier.pointerInput(d) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                fun go(x: Float) {
                    val l = d.loaded ?: return
                    val f = (x / size.width).coerceIn(0f, 1f)
                    d.seek(if (f < 0.03f) 0.0 else (f * l.frames).toDouble())
                }
                go(down.position.x)
                down.consume()
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    if (c.position.x != c.previousPosition.x) go(c.position.x)
                    c.consume()
                }
            }
        },
    ) {
        Tick.frame.longValue
        edits.hashCode()
        val h = size.height
        val bar = h * 0.5f
        val y = (h - bar) / 2
        drawRect(Color(0xFF2A2C31), Offset(0f, y), Size(size.width, bar))
        val l = d.loaded ?: return@Canvas
        val f = (d.pos / l.frames).toFloat().coerceIn(0f, 1f)
        drawRect(C.deck(d.index), Offset(0f, y), Size(size.width * f, bar))
        // marcas a cada minuto
        val mins = (l.frames / SR / 60).toInt()
        for (m in 1..mins) {
            val x = (m * 60.0 * SR / l.frames * size.width).toFloat()
            drawLine(Color.Black.copy(alpha = 0.5f), Offset(x, y), Offset(x, y + bar), 1f)
        }
        val t = l.track
        val cx = (t.startCue * SR / l.frames * size.width).toFloat()
        drawLine(C.yellow, Offset(cx, 0f), Offset(cx, h), 2f)
        val px = size.width * f
        drawLine(Color.White, Offset(px, 0f), Offset(px, h), 3f)
    }
}

/**
 * Onda horizontal com zoom (o futuro vem da direita; a agulha vermelha fica no meio).
 * - 1 dedo: segura a música sob o dedo; arrastar = scratch; soltar = volta a tocar na hora.
 * - 2 dedos: pinça muda o zoom (o mesmo zoom vale para as duas ondas).
 */
@Composable
fun DeckWaveH(d: Deck, zoom: MutableFloatState, modifier: Modifier = Modifier) {
    val wave = d.ui.wave
    val edits = d.ui.edits
    val tm = rememberTextMeasurer()
    val labelStyle = TextStyle(color = C.dim, fontSize = 10.sp)
    val deckStyle = TextStyle(color = C.deck(d.index), fontSize = 12.sp)
    Canvas(
        modifier.pointerInput(d) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var mode = 0 // 0 = scratch, 2 = zoom
                val startX = down.position.x
                d.scratchBegin()
                val base = d.scratchTarget
                var startDist = 0f
                var startZoom = zoom.floatValue
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        val a = pressed[0].position
                        val b = pressed[1].position
                        val dist = hypot(a.x - b.x, a.y - b.y)
                        if (mode != 2) {
                            // virou pinça: solta a música e passa a mexer no zoom
                            mode = 2
                            d.scratchEnd()
                            startDist = max(1f, dist)
                            startZoom = zoom.floatValue
                        } else if (dist > 10f) {
                            zoom.floatValue = (startZoom * startDist / dist).coerceIn(1.5f, 40f)
                        }
                    } else if (mode == 0) {
                        val c = pressed[0]
                        val secPerPx = zoom.floatValue / size.width
                        d.scratchTo(base - (c.position.x - startX) * secPerPx * SR)
                    }
                    ev.changes.forEach { it.consume() }
                }
                if (mode == 0) d.scratchEnd() else Pista.prefs.edit().putFloat("zoom", zoom.floatValue).apply()
            }
        },
    ) {
        Tick.frame.longValue
        edits.hashCode()
        val w = size.width
        val h = size.height
        drawRect(Color(0xFF2B2D33))
        val l = d.loaded
        if (l == null) {
            safeText(tm, "${d.index + 1}", 6f, 4f, deckStyle)
            return@Canvas
        }
        val pos = d.pos / SR
        val secPerPx = zoom.floatValue / w
        val cy = h / 2
        val px0 = w / 2
        // laço
        if (d.loopOn) {
            val x0 = (px0 + (d.loopStart / SR - pos) / secPerPx).toFloat()
            val x1 = (px0 + (d.loopEnd / SR - pos) / secPerPx).toFloat()
            drawRect(C.green.copy(alpha = 0.18f), Offset(x0, 0f), Size(x1 - x0, h))
        }
        // forma de onda
        if (wave != null) {
            val rate = Analyzer.WAVE_RATE
            var x = 0
            while (x < w) {
                val t0 = pos + (x - px0) * secPerPx
                val t1 = t0 + 2 * secPerPx
                val b0 = (t0 * rate).toInt()
                val b1 = max(b0 + 1, (t1 * rate).toInt())
                var a = 0f
                var col = 0
                var b = max(0, b0)
                while (b < min(b1, wave.bins)) {
                    if (wave.amp[b] >= a) { a = wave.amp[b]; col = wave.col[b] }
                    b++
                }
                if (a > 0f) {
                    val half = a * (cy - 3f)
                    drawLine(Color(col), Offset(x.toFloat(), cy - half), Offset(x.toFloat(), cy + half), 2f)
                }
                x += 2
            }
        }
        // grade de batidas (amarelo = o 1 do compasso)
        val t = l.track
        if (t.bpm > 0) {
            val per = t.period
            val tL = pos - px0 * secPerPx
            val tR = pos + px0 * secPerPx
            var k = ceil((tL - t.anchor) / per).toLong()
            val kEnd = floor((tR - t.anchor) / per).toLong()
            // em zoom muito aberto, só mostra os compassos
            val onlyBars = per / secPerPx < 6
            while (k <= kEnd) {
                val down = Math.floorMod(k, 4L) == 0L
                if (down || !onlyBars) {
                    val x = (px0 + (t.anchor + k * per - pos) / secPerPx).toFloat()
                    if (down) {
                        drawLine(C.yellow.copy(alpha = 0.9f), Offset(x, 0f), Offset(x, h), 2.5f)
                        safeText(tm, "${Math.floorDiv(k, 4L) + 1}", x + 3f, 2f, labelStyle)
                    } else {
                        drawLine(Color.White.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, h), 1f)
                    }
                }
                k++
            }
        }
        // início (cue) e hot cues
        val cx = (px0 + (t.startCue - pos) / secPerPx).toFloat()
        drawLine(C.yellow, Offset(cx, h * 0.8f), Offset(cx, h), 5f)
        for (i in 0 until 8) {
            val hc = t.hotcues[i]
            if (hc >= 0) {
                val x = (px0 + (hc - pos) / secPerPx).toFloat()
                if (x in 0f..w) drawLine(C.hot[i], Offset(x, h * 0.85f), Offset(x, h), 5f)
            }
        }
        // agulha e número do deck
        drawLine(C.red, Offset(px0, 0f), Offset(px0, h), 2.dp.toPx())
        safeText(tm, "${d.index + 1}", 6f, h - 34f, deckStyle)
    }
}

/** drawText quebra o app se o texto começar fora da área; aqui só desenha o que cabe, com tamanho fixo. */
private fun DrawScope.safeText(tm: TextMeasurer, text: String, x: Float, y: Float, style: TextStyle) {
    val w = 40f
    val h = 34f
    if (x < 0f || y < 0f || x + w > size.width || y + h > size.height) return
    drawText(tm, text, Offset(x, y), style, size = Size(w, h))
}
