package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object Parametric {
    data class Band(val hz:Double,val db:Double,val q:Double)
    private val pattern=Regex("""(?:Filter\s+\d+:\s*)?(?:ON\s+)?PK\s+Fc\s+([0-9.]+)\s+Hz\s+Gain\s+([-+0-9.]+)\s+dB\s+Q\s+([0-9.]+)""",RegexOption.IGNORE_CASE)
    internal fun preamp(text: String): Double? {
        val lines = text.lines().map { it.trim() }.filter { it.startsWith("Preamp:", true) }
        require(lines.size <= 1)
        val raw = lines.singleOrNull() ?: return null
        val value = raw.substringAfter(':').trim().lowercase()
        require(value.endsWith("db"))
        return value.dropLast(2).trim().toDouble().also { require(it in -30.0..0.0) }
    }
    fun parse(text:String):List<Band> {
        val reserve = preamp(text)
        val bands=text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("Preamp:",true) }.map {
            val m=requireNotNull(pattern.matchEntire(it))
            Band(m.groupValues[1].toDouble(),m.groupValues[2].toDouble(),m.groupValues[3].toDouble()).also { b ->
                require(b.hz in 20.0..20000.0 && b.db in -12.0..12.0 && b.q in 0.1..10.0)
            }
        }
        require(bands.size<=10 && (reserve == null || bands.isNotEmpty()))
        return bands
    }
    private fun key(a:Context)="fx_pk_"+AudioFx.currentOutputDevice(a)
    fun preampDb(a:Context) = runCatching { preamp(a.getSharedPreferences("app",0).getString(key(a),"").orEmpty()) }.getOrNull()
    fun bands(a:Context) = runCatching { parse(a.getSharedPreferences("app",0).getString(key(a),"").orEmpty()) }.getOrDefault(emptyList())
    fun show(a:Activity, refresh:()->Unit) {
        val p=a.getSharedPreferences("app",0)
        val dev=key(a)
        val field=EditText(a).apply {
            setText(p.getString(dev,""))
            hint="Filter 1: ON PK Fc 120 Hz Gain -2 dB Q 1.0"
            textSize=14f
            minLines=4
            maxLines=8
        }
        val dialog=MaterialAlertDialogBuilder(a).setTitle("Параметрический EQ")
            .setMessage(AudioFx.currentOutputDevice(a)+" · до 10 фильтров PK из AutoEq и Preamp от −30 до 0 дБ. Диапазон ±12 дБ, Q от 0.1 до 10. Заменяет графические полосы для этого выхода. Пустое поле возвращает обычный режим.")
            .setView(field).setPositiveButton("Применить",null).setNegativeButton("Отмена",null).show()
        dialog.getButton(-1).setOnClickListener {
            val raw=field.text.toString()
            if (dev!=key(a)) { field.error="Сменилось устройство вывода";return@setOnClickListener }
            val bands=runCatching { parse(raw) }.getOrNull()
            if (bands==null) { field.error="Проверьте формат и число фильтров";return@setOnClickListener }
            p.edit().putString(dev,raw).apply()
            if(bands.isNotEmpty()) {
                AudioFx.setProtectPeaks(a,true)
                AudioFx.setEnabled(a,true)
            }
            AudioFx.apply(a)
            refresh()
            dialog.dismiss()
        }
    }
}
