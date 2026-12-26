package com.questhorror

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * Шаблон главного экрана.
 * Antigravity: здесь будет красивый тёмный интерфейс, мастер настройки
 * игроков и точек квартиры, экран игры почти без интерфейса и финал по игрокам.
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Экран не гаснет посреди игры: телефон лежит на видном месте и играет.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val title = TextView(this).apply {
            text = "QUEST HORROR\n\nОна уже слушает."
            setTextColor(Color.rgb(220, 220, 220))
            textSize = 28f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
        }
        setContentView(title)
    }
}
