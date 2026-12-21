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
            gravity = Gravity.CENTER
            setPadding(28, 40, 28, 40)
            setBackgroundColor(0xFF101014.toInt())
        }

        val title = TextView(this).apply {
            text = "FREEFALL"
            textSize = 30f
            setTextColor(0xFFFFFFFF.toInt())
        }

        status = TextView(this).apply {
            text = "Нажми кнопку и скажи команду"
            textSize = 17f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 30, 0, 30)
        }

        val voice = Button(this).apply {
            text = "Сказать команду"
            setOnClickListener { listen() }
        }

        val accessibility = Button(this).apply {
            text = "Настройки Accessibility"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        listOf(title, status, voice, accessibility).forEach {
            root.addView(
                it,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        setContentView(root)
    }

    private fun listen() {
        val intent = Intent(
            android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ).apply {
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE,
                "ru-RU"
            )
            putExtra(
                android.speech.RecognizerIntent.EXTRA_PROMPT,
                "Скажи команду"
            )
        }

        try {
            startActivityForResult(intent, 41)
        } catch (e: Exception) {
            status.text = "Голосовой ввод недоступен"
        }
    }

    @Deprecated("Compatibility")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 41 && resultCode == RESULT_OK) {
            val command = data
                ?.getStringArrayListExtra(
                    android.speech.RecognizerIntent.EXTRA_RESULTS
                )
                ?.firstOrNull()
                ?.lowercase()
                ?: return

            executeCommand(command)
        }
    }

    private fun executeCommand(command: String) {
        status.text = "Команда: $command"

        when {
            command.contains("настройк") -> {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }

            command.contains("тикток") ||
            command.contains("тик ток") -> {
                openApp("com.zhiliaoapp.musically")
            }

            else -> {
                status.text = "Не знаю такую команду: $command"
            }
        }
    }

    private fun openApp(packageName: String) {
        val launchIntent = packageManager
            .getLaunchIntentForPackage(packageName)

        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            status.text = "Приложение не найдено"
        }
    }
}
