package com.zagruzchik.app

import android.app.Activity
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.ln

internal object AutoEqImport {
    // Приближение кривой GraphicEQ по логарифмической оси частот (5 или 10 полос DSP).
    fun parse(text: String, targetFreqs: FloatArray = AudioFx.FREQS): FloatArray {
        require(text.length<=32768)
        val line=text.lineSequence().first { it.trim().startsWith("GraphicEQ:",true) }
        val points=line.substringAfter(':').split(';').filter { it.isNotBlank() }.map {
            val parts=it.trim().split(Regex("\\s+"))
            require(parts.size==2)
            val hz=parts[0].toDouble()
            val db=parts[1].toDouble()
            require(hz in 1.0..96000.0 && db in -60.0..30.0)
            ln(hz) to db
        }
        require(points.size>=2 && points.zipWithNext().all { it.first.first<it.second.first })
        return targetFreqs.map { hz ->
            val x=ln(hz.toDouble())
            val i=points.indexOfFirst { it.first>=x }
            val db=when {
                i<0 -> points.last().second
                i==0 -> points.first().second
                else -> {
                    val (l,a)=points[i-1]
                    val (r,b)=points[i]
                    a+(b-a)*(x-l)/(r-l)
                }
            }
            db.coerceIn(-12.0,12.0).toFloat()
        }.toFloatArray()
    }
    fun parse10(text: String): FloatArray = parse(text, AudioFx.FREQS_10)
    fun show(a:Activity,refresh:()->Unit) {
        val is10 = AudioFx.bandMode10(a)
        val targetFreqs = if (is10) AudioFx.FREQS_10 else AudioFx.FREQS
        val bandLabel = if (is10) "10 полос" else "5 полос"
        val field=EditText(a).apply { hint="GraphicEQ: 20 -3; 1000 0; 20000 -2"; maxLines=5 }
        val dlg=MaterialAlertDialogBuilder(a).setTitle("Профиль наушников")
            .setMessage("Вставьте строку GraphicEQ из AutoEq. Кривая будет приближена к $bandLabel плеера.")
            .setView(field).setPositiveButton("Проверить",null).setNegativeButton("Отмена",null).show()
        dlg.getButton(-1).setOnClickListener {
            val gains=runCatching { parse(field.text.toString(), targetFreqs) }.getOrNull()
            if(gains==null) { field.error="Нужны пары частота и усиление по возрастанию частоты"; return@setOnClickListener }
            val labels=gains.mapIndexed { i,g -> "${targetFreqs[i].toInt()} Гц    %+.1f дБ".format(g) }
            MaterialAlertDialogBuilder(a).setTitle("AutoEq · $bandLabel")
                .setMessage(labels.joinToString("\n")+"\n\nЗаменить текущую кривую и включить обработку с защитой пиков?")
                .setNegativeButton("Назад",null).setPositiveButton("Применить") { _,_ ->
                    if (is10) AudioFx.setGains10(a, gains, "AutoEq") else AudioFx.setGains(a, gains, "AutoEq")
                    AudioFx.setProtectPeaks(a,true)
                    AudioFx.setBypass(a,false)
                    AudioFx.setEnabled(a,true)
                    AudioFx.apply(a)
                    dlg.dismiss()
                    refresh()
                }.show()
        }
    }
}
