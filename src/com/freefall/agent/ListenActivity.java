package com.freefall.agent;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/** Russian push-to-talk using the Android speech recognition service. */
public class ListenActivity extends Activity {
    private static final int REQ_SPEECH = 41;
    TextView status, mic;
    boolean launched;
    boolean done;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        KeepAlive.installCrashLogger(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.BOTTOM);
        outer.setBackgroundColor(0x66000000);
        outer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 28)));
        card.setPadding(Ui.dp(this, 24), Ui.dp(this, 28), Ui.dp(this, 24), Ui.dp(this, 36));
        card.setClickable(true);

        mic = Ui.text(this, "🎤", 54, 0xFFFFFFFF);
        mic.setGravity(Gravity.CENTER);
        mic.setBackground(Ui.round(Ui.ACCENT, Ui.dp(this, 70)));
        card.addView(mic, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 140)));
        mic.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startRussianRecognition(); }
        });

        status = Ui.text(this, "Нажмите на микрофон и скажите команду", 18, Ui.TEXT);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 20), 0, 0);
        card.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.leftMargin = clp.rightMargin = Ui.dp(this, 10);
        clp.bottomMargin = Ui.dp(this, 10);
        outer.addView(card, clp);
        setContentView(outer);
        startRussianRecognition();
    }

    private void startRussianRecognition() {
        if (launched || done) return;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите команду для FreeFall");
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        try {
            launched = true;
            status.setText("Слушаю по-русски…");
            startActivityForResult(intent, REQ_SPEECH);
        } catch (ActivityNotFoundException e) {
            launched = false;
            status.setText("На телефоне нет службы распознавания речи");
            Toast.makeText(this, "Установите или включите системное распознавание речи Android", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            launched = false;
            status.setText("Не удалось запустить распознавание: " + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SPEECH) return;
        launched = false;
        if (resultCode != RESULT_OK || data == null) {
            status.setText("Речь не распознана. Нажмите микрофон и попробуйте ещё раз.");
            return;
        }
        ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        String text = results == null || results.isEmpty() ? "" : results.get(0).trim();
        if (text.length() == 0) {
            status.setText("Не удалось распознать речь. Попробуйте ещё раз.");
            return;
        }
        status.setText("Команда: " + text);
        submit(text);
        status.postDelayed(new Runnable() {
            @Override public void run() { finish(); }
        }, 800);
    }

    private void submit(String text) {
        if (done) return;
        done = true;
        Bus.post(Bus.USER, "🎤 " + text);
        if (!Agent.running()) {
            if (!Prefs.configured(this)) {
                Bus.post(Bus.ERROR, "Сначала выберите ИИ-модель в настройках.");
                return;
            }
            if (AgentService.instance == null) {
                Bus.post(Bus.ERROR, "Сначала включите управление телефоном в настройках специальных возможностей Android.");
                return;
            }
        }
        Agent.submitVoice(getApplicationContext(), text);
    }
}
