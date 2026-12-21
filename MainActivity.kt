package run.freefall.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 48, 28, 28)
            setBackgroundColor(0xFF101014.toInt())
        }
        val title = TextView(this).apply {
            text = "FREEFALL"
            textSize = 30f
            setTextColor(0xFFF4F1FA.toInt())
        }
        val subtitle = TextView(this).apply {
            text = "Android Preview · локальный модуль управления"
            textSize = 14f
            setTextColor(0xFFAAA5B5.toInt())
            setPadding(0, 8, 0, 28)
        }
        status = TextView(this).apply {
            text = "Для управления экраном необходимо вручную включить службу специальных возможностей."
            textSize = 16f
            setTextColor(0xFFE7E2EE.toInt())
            setPadding(0, 12, 0, 24)
        }
        val enable = Button(this).apply {
            text = "Открыть настройки Accessibility"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val voice = Button(this).apply {
            text = "Голосовой ввод (тест Android)"
            setOnClickListener {
                val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                    putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Скажи команду")
                }
                runCatching { startActivityForResult(i, 41) }.onFailure { status.text = "Голосовой ввод недоступен на этом устройстве." }
            }
        }
        val note = TextView(this).apply {
            text = "Важно: это стартовый Android-каркас, а не готовый ИИ-агент. Подключение Freefall Brain, передача кадров экрана через MediaProjection и совместимый Android-протокол ещё не реализованы. Ничего не нажимается автоматически."
            textSize = 13f
            setTextColor(0xFFFFD18A.toInt())
            setPadding(0, 28, 0, 0)
        }
        listOf(title, subtitle, status, enable, voice, note).forEach { root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        setContentView(root)
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 41 && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            status.text = spoken?.let { "Распознано: $it\nПока это только тест распознавания речи." } ?: "Речь не распознана."
        }
    }
}
