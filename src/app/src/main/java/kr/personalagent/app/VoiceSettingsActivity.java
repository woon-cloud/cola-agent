package kr.personalagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class VoiceSettingsActivity extends Activity {
    private SharedPreferences prefs;
    private TextView status;
    private TextToSpeech tts;
    private MediaRecorder recorder;
    private MediaPlayer player;
    private boolean recording;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("owner", MODE_PRIVATE);
        tts = new TextToSpeech(this, result -> {
            if (result == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.KOREAN);
                applyVoiceSettings();
            }
        });
        buildUi();
    }

    private File sampleFile() {
        return new File(getFilesDir(), "voice_sample.m4a");
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(120));
        root.setBackgroundColor(Color.rgb(16, 17, 20));

        TextView title = new TextView(this);
        title.setText("콜라 목소리");
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        TextView guide = new TextView(this);
        guide.setText("답변을 목소리로 읽어줄 수 있어요. 내 목소리 샘플도 저장할 수 있지만, "
                + "실제 음성 복제는 아직 넣지 않았어요. 샘플은 콜라 안에만 보관해요.\n\n"
                + "다른 사람 목소리는 본인 동의 없이 복제하거나 사용하지 마세요.");
        guide.setTextColor(Color.rgb(180, 186, 196));
        guide.setPadding(0, dp(8), 0, dp(12));
        root.addView(guide);

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setPadding(dp(12), dp(12), dp(12), dp(12));
        status.setBackgroundColor(Color.rgb(32, 34, 40));
        root.addView(status);

        addButton(root, prefs.getBoolean("tts_enabled", false)
                ? "답변 읽어주기 끄기" : "답변 읽어주기 켜기", v -> {
            boolean enabled = !prefs.getBoolean("tts_enabled", false);
            prefs.edit().putBoolean("tts_enabled", enabled).apply();
            buildUi();
            if (enabled) speak("안녕하세요. 콜라예요. 이제 답변을 읽어드릴게요.");
        });
        addButton(root, "목소리 속도: " + rateLabel(), v -> {
            float[] rates = {0.8f, 1.0f, 1.2f, 1.45f};
            float current = prefs.getFloat("tts_rate", 1.0f);
            float next = rates[0];
            for (int i = 0; i < rates.length; i++) {
                if (Math.abs(current - rates[i]) < 0.01f) next = rates[(i + 1) % rates.length];
            }
            prefs.edit().putFloat("tts_rate", next).apply();
            buildUi();
            speak("이 속도로 읽어드릴게요.");
        });
        addButton(root, "목소리 톤: " + pitchLabel(), v -> {
            float[] pitches = {0.75f, 1.0f, 1.25f, 1.5f};
            float current = prefs.getFloat("tts_pitch", 1.0f);
            float next = pitches[0];
            for (int i = 0; i < pitches.length; i++) {
                if (Math.abs(current - pitches[i]) < 0.01f) next = pitches[(i + 1) % pitches.length];
            }
            prefs.edit().putFloat("tts_pitch", next).apply();
            buildUi();
            speak("이 톤으로 읽어드릴게요.");
        });
        addButton(root, "시스템 목소리 고르기", v -> showVoicePicker());
        addButton(root, "목소리 들어보기", v -> speak("안녕하세요. 콜라예요. 무엇을 도와드릴까요?"));

        TextView sampleTitle = new TextView(this);
        sampleTitle.setText("\n내 목소리 샘플");
        sampleTitle.setTextSize(20);
        sampleTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sampleTitle.setTextColor(Color.WHITE);
        root.addView(sampleTitle);

        TextView sampleGuide = new TextView(this);
        sampleGuide.setText("조용한 곳에서 20~30초 정도 자연스럽게 읽어주세요. 예: 안녕하세요, 콜라예요. 오늘도 잘 부탁해요.");
        sampleGuide.setTextColor(Color.rgb(180, 186, 196));
        sampleGuide.setPadding(0, dp(6), 0, dp(8));
        root.addView(sampleGuide);

        addButton(root, recording ? "녹음 멈추고 저장" : "내 목소리 녹음하기", v -> toggleRecording());
        addButton(root, "저장한 샘플 들어보기", v -> playSample());
        addButton(root, prefs.getBoolean("voice_sample_backup", false)
                ? "백업에 목소리 샘플 포함 중 ✓ (끄기)" : "백업에 목소리 샘플 포함하기", v -> {
            boolean include = !prefs.getBoolean("voice_sample_backup", false);
            prefs.edit().putBoolean("voice_sample_backup", include).apply();
            buildUi();
        });
        addButton(root, "목소리 샘플 지우기", v -> {
            if (sampleFile().delete()) Toast.makeText(this, "샘플을 지웠어요.", Toast.LENGTH_SHORT).show();
            buildUi();
        });

        UiInsets.applyScroll(scroll);
        scroll.addView(root);
        setContentView(scroll);
        refreshStatus();
    }

    private String rateLabel() {
        float rate = prefs.getFloat("tts_rate", 1.0f);
        if (rate < 0.9f) return "느리게";
        if (rate > 1.3f) return "빠르게";
        if (rate > 1.1f) return "조금 빠르게";
        return "보통";
    }

    private String pitchLabel() {
        float pitch = prefs.getFloat("tts_pitch", 1.0f);
        if (pitch < 0.9f) return "낮게";
        if (pitch > 1.35f) return "높게";
        if (pitch > 1.1f) return "조금 높게";
        return "보통";
    }

    private void refreshStatus() {
        if (status == null) return;
        String voice = prefs.getString("tts_voice", "");
        status.setText("읽어주기  " + (prefs.getBoolean("tts_enabled", false) ? "켜짐" : "꺼짐") + "\n"
                + "속도  " + rateLabel() + " · 톤  " + pitchLabel() + "\n"
                + "시스템 목소리  " + (voice.isEmpty() ? "기본" : voice) + "\n"
                + "내 샘플  " + (sampleFile().exists()
                ? Math.max(1, sampleFile().length() / 1024) + "KB 저장됨" : "없음") + "\n"
                + "백업 포함  " + (prefs.getBoolean("voice_sample_backup", false) ? "예" : "아니요"));
    }

    private void applyVoiceSettings() {
        if (tts == null) return;
        tts.setSpeechRate(prefs.getFloat("tts_rate", 1.0f));
        tts.setPitch(prefs.getFloat("tts_pitch", 1.0f));
        String saved = prefs.getString("tts_voice", "");
        if (!saved.isEmpty() && tts.getVoices() != null) {
            for (Voice voice : tts.getVoices()) {
                if (saved.equals(voice.getName())) {
                    tts.setVoice(voice);
                    break;
                }
            }
        }
    }

    private void speak(String text) {
        if (tts == null) return;
        applyVoiceSettings();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cola-voice-preview");
    }

    private void showVoicePicker() {
        if (tts == null || tts.getVoices() == null || tts.getVoices().isEmpty()) {
            Toast.makeText(this, "고를 수 있는 시스템 목소리가 없어요.", Toast.LENGTH_LONG).show();
            return;
        }
        List<Voice> voices = new ArrayList<>(tts.getVoices());
        voices.sort((a, b) -> {
            boolean ak = a.getLocale() != null && "ko".equals(a.getLocale().getLanguage());
            boolean bk = b.getLocale() != null && "ko".equals(b.getLocale().getLanguage());
            if (ak != bk) return ak ? -1 : 1;
            return a.getName().compareTo(b.getName());
        });
        String[] labels = new String[voices.size()];
        for (int i = 0; i < voices.size(); i++) {
            Voice voice = voices.get(i);
            labels[i] = voice.getName() + " · "
                    + (voice.getLocale() == null ? "" : voice.getLocale().toLanguageTag());
        }
        new AlertDialog.Builder(this)
                .setTitle("시스템 목소리 고르기")
                .setItems(labels, (dialog, which) -> {
                    prefs.edit().putString("tts_voice", voices.get(which).getName()).apply();
                    buildUi();
                    speak("이 목소리로 읽어드릴게요.");
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void toggleRecording() {
        if (recording) {
            try {
                recorder.stop();
            } catch (Exception ignored) {}
            recorder.release();
            recorder = null;
            recording = false;
            Toast.makeText(this, "목소리 샘플을 저장했어요.", Toast.LENGTH_LONG).show();
            buildUi();
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 77);
            return;
        }
        try {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(128000);
            recorder.setOutputFile(sampleFile().getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            buildUi();
            Toast.makeText(this, "녹음 중이에요. 끝나면 다시 눌러주세요.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "녹음을 시작하지 못했어요: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void playSample() {
        if (!sampleFile().exists()) {
            Toast.makeText(this, "먼저 목소리 샘플을 녹음해 주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (player != null) player.release();
            player = new MediaPlayer();
            player.setDataSource(sampleFile().getAbsolutePath());
            player.prepare();
            player.start();
        } catch (Exception e) {
            Toast.makeText(this, "샘플을 재생하지 못했어요.", Toast.LENGTH_SHORT).show();
        }
    }

    private Button addButton(LinearLayout root, String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(8), 0, 0);
        button.setLayoutParams(params);
        root.addView(button);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            recorder.release();
        }
        if (player != null) player.release();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}
