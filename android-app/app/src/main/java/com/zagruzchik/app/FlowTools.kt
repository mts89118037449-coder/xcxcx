package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import org.json.JSONArray
import kotlin.concurrent.thread

object FlowTools {
    @Volatile var dimUntil=0L
    private fun prefs(a: Context) = a.getSharedPreferences("flow101",0)
    internal val sections = linkedMapOf("resume" to "Продолжить слушать", "quick" to "Быстрый доступ", "pins" to "Закреплённые плейлисты",
        "mix" to "Подборки дня", "mine" to "Ваши исполнители", "stations" to "Свои волны",
        "recent" to "Недавно слушали", "ru" to "Чарт России", "world" to "Мировой чарт", "albums" to "Альбомы")
    internal fun order(saved: String) = (saved.split(',').filter { it in sections } + sections.keys).distinct()
    fun layout(a:Activity,home:LinearLayout,parts:Map<String,List<View>>,refresh:()->Unit) {
        val p = prefs(a)
        val sequence = order(p.getString("order","").orEmpty())
        val hidden = p.getStringSet("hidden",emptySet()).orEmpty()
        parts.values.flatten().forEach { home.removeView(it) }
        sequence.filterNot { it in hidden }.forEach { k -> parts[k]?.forEach { home.addView(it) } }
        home.addView(android.widget.TextView(a).apply {
            text = "Настроить главную   ›"
            textSize = 16f
            setTextColor(0xFFCCBCFF.toInt())
            gravity = android.view.Gravity.CENTER
            minimumHeight = a.dp(60)
            setOnClickListener {
                showChoiceSheet(a,"Главная",sequence.map { sections.getValue(it) to if(it in hidden) "Скрыто" else "Показывать" } + ("Сбросить" to "Исходный порядок")) { i ->
                    if (i == sequence.size) { p.edit().remove("order").remove("hidden").apply(); refresh() }
                    else {
                        val key = sequence[i]
                        showChoiceSheet(a,sections.getValue(key),listOf(
                            (if(key in hidden) "Показать" else "Скрыть") to "",
                            "В начало" to "", "Выше" to "", "Ниже" to "")) { op ->
                            if (op==0) p.edit().putStringSet("hidden",if(key in hidden) hidden-key else hidden+key).apply()
                            else {
                                val copy = sequence.toMutableList()
                                copy.removeAt(i)
                                copy.add(when(op){1->0;2->maxOf(0,i-1);else->minOf(copy.size,i+1)},key)
                                p.edit().putString("order",copy.joinToString(",")).putStringSet("hidden",hidden-key).apply()
                            }
                            refresh()
                        }
                    }
                }
            }
        })
    }

    fun feedback(a:Activity,t:Track,op:Int) {
        val p=prefs(a)
        val k=Http.sha1(Library.key(t))
        val artist=Http.sha1(Match.norm(Library.mainArtist(t.artist)))
        val e=p.edit()
        when(op) {
            0,1 -> {
                val sign=if(op==0) 1 else -1
                e.putInt("song$k",sign).remove("until$k")
                if(t.artist.isNotBlank()) e.putInt("artist$artist",sign)
            }
            2 -> e.putLong("until$k",java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.DAY_OF_YEAR,1);set(java.util.Calendar.HOUR_OF_DAY,0);set(java.util.Calendar.MINUTE,0);set(java.util.Calendar.SECOND,0);set(java.util.Calendar.MILLISECOND,0)
            }.timeInMillis)
            3 -> e.putLong("until$k",System.currentTimeMillis()+7*86400000L)
            else -> e.remove("song$k").remove("until$k").remove("artist$artist")
        }
        e.apply()
        Recs.invalidate(a)
        a.auraSnack(listOf("Больше похожих песен","Реже в подборках","Скрыто до завтра","Пауза на неделю","Оценка сброшена")[op])
    }
    fun muted(t:Track) = runCatching { prefs(App.instance).getLong("until"+Http.sha1(Library.key(t)),0)>System.currentTimeMillis() }.getOrDefault(false)
    fun vote(t:Track) = runCatching {
        val p=prefs(App.instance)
        3.0*p.getInt("song"+Http.sha1(Library.key(t)),0)+1.5*p.getInt("artist"+Http.sha1(Match.norm(Library.mainArtist(t.artist))),0)
    }.getOrDefault(0.0)

    fun recap(a:Activity) {
        thread {
            val summaries=listOf(1,7,30,365).map { SoundDesk.summary(a,it) }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                fun page(i:Int) {
                    val titles = listOf("Сегодня","Неделя","Месяц","Год")
                    val d = com.google.android.material.bottomsheet.BottomSheetDialog(a)
                    val root=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL;setPadding(a.dp(22),0,a.dp(22),a.dp(24)) }
                    root.addView(glassDragHandle(a))
                    fun line(s:String,size:Float,color:Int,action:(()->Unit)?=null) {
                        root.addView(android.widget.TextView(a).apply {
                            text=s;textSize=size;setTextColor(color)
                            typeface=androidx.core.content.res.ResourcesCompat.getFont(a,R.font.onest_semibold)
                            setPadding(0,a.dp(10),0,a.dp(10))
                            if(action!=null) { minimumHeight=a.dp(48);setOnClickListener { d.dismiss();action() } }
                        })
                    }
                    val accent=0xFFC9B0FF.toInt()
                    line(titles[i]+"   ·   "+(i+1)+"/4",16f,accent)
                    summaries[i].lines().forEachIndexed { n,s -> line(s,if(n==0) 25f else 16f, if(n==0) 0xFF87EDDE.toInt() else -1) }
                    line("Дальше   ·   "+titles[(i+1)%4]+"   ›",17f,accent){page((i+1)%4)}
                    line("Карта вкуса   ›",16f,accent){TasteMapSheet.show(a){a.auraSnack(it)}}
                    line("Поделиться итогами",16f,0xFFFF9ECA.toInt()){
                        val share=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"SoundAura · "+titles[i]+"\n"+summaries[i])
                        a.startActivity(Intent.createChooser(share,"Поделиться"))
                    }
                    val scroll=android.widget.ScrollView(a).apply { addView(root) }
                    d.setContentView(scroll);d.makeGlassSheet(scroll);d.show()
                }
                page(0)
            }
        }
    }
}
