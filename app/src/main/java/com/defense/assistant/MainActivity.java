package com.defense.assistant;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.media.projection.MediaProjectionManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Android-first MVP for rehearsal/accessible defense support.
 * It intentionally uses Android's microphone recognizer instead of pretending a
 * third-party recorder (such as vivo's 小V帮记) exposes a public transcript API.
 */
public class MainActivity extends Activity {
    private static final int AUDIO_REQUEST = 42;
    private static final int FILE_REQUEST = 43;
    private static final int SYSTEM_AUDIO_REQUEST = 44;
    private static final int NOTIFICATION_REQUEST = 45;
    private static final String PREFS = "defense_assistant";
    private static final String KNOWLEDGE_FILE = "knowledge.txt";
    private static final String TRANSCRIPT_FILE = "transcript.txt";
    private static final int MAX_KNOWLEDGE_CHARS = 500_000;
    private static final int MAX_TRANSCRIPT_CHARS = 120_000;
    private static final int MAX_IMPORTED_BYTES = 20 * 1024 * 1024;
    private static final int MAX_STREAM_UI_REFRESH_MS = 60;
    private static final long EMPTY_RECOGNITION_RETRY_GRACE_MS = 1400L;
    private static final String GITHUB_REPO = "Aigooz/defense-assistant";
    private static final String GITHUB_RELEASES_URL = "https://github.com/" + GITHUB_REPO + "/releases";
    private static final String GITHUB_LATEST_API = "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";
    private static final String UPDATE_WORK_NAME = "github-release-update-check";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService storageExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService audioTranscriptionExecutor = Executors.newSingleThreadExecutor();
    private final Set<String> audioChunksInFlight = Collections.synchronizedSet(new HashSet<>());
    private SpeechRecognizer recognizer;
    private Intent recognizerIntent;
    private boolean listening = false;
    private boolean systemAudioListening = false;
    private boolean waitingForNotificationPermission = false;
    private boolean requestingUpdateNotificationPermission = false;
    private String activeSpeaker = "考官";
    private String lastQuestion = "";
    private final StringBuilder transcript = new StringBuilder();
    private String knowledge = "";
    private String knowledgeName = "";
    private TextView status;
    private TextView liveText;
    private TextView knowledgeText;
    private TextView answerText;
    private TextView answerContextText;
    private TextView speakerText;
    private Button listeningButton;
    private Button systemAudioButton;
    private Button importButton;
    private ScrollView mainScroll;
    private EditText questionInput;
    private EditText endpointInput;
    private EditText apiKeyInput;
    private EditText modelInput;
    private EditText audioEndpointInput;
    private EditText audioModelInput;
    private SharedPreferences prefs;
    private Button generateButton;
    private Button updateButton;
    private Button localAnswerButton;
    private Button stopAnswerButton;
    private CheckBox autoAnswerToggle;
    private CheckBox streamingToggle;
    private CheckBox englishRecognitionToggle;
    private AnswerRequest activeAnswerRequest;
    private AnswerDraft activeAnswerDraft;
    private String pendingAnswerQuestion = "";
    private String pendingAnswerTask = "answer";
    private String displayedAnswerQuestion = "";
    private String lastAutoAnsweredQuestionKey = "";
    private final AnswerEpoch answerEpoch = new AnswerEpoch();
    private boolean recognitionRestartPending = false;
    private int recognitionFailureCount = 0;
    private String pendingExaminerText = "";
    private boolean pendingCandidateCanAutoAnswer = false;
    private boolean updatingQuestionProgrammatically = false;
    private boolean partialAnswerInvalidated = false;
    private boolean currentAnswerHasContent = false;
    private long lastExaminerSegmentAt = 0L;
    private long recognitionSegmentStartedAt = 0L;
    private boolean recognizedThisSegment = false;
    private volatile long importGeneration = 0L;
    private String currentPartialText = "";
    private String currentPartialSpeaker = "";
    private String currentUtteranceSpeaker = "";
    private String lastFinalSpeaker = "";
    private String lastFinalText = "";
    private final BroadcastReceiver systemAudioReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (SystemAudioCaptureService.ACTION_STATUS.equals(action)) {
                String message = intent.getStringExtra(SystemAudioCaptureService.EXTRA_STATUS);
                setStatus(message == null ? "系统音频状态已更新" : message);
                if (systemAudioButton != null && message != null
                        && (message.contains("无法") || message.contains("中断")
                        || message.contains("撤销") || message.contains("拒绝")
                        || message.contains("已停止"))) {
                    systemAudioListening = false;
                    systemAudioButton.setText("开启系统音频");
                }
            } else if (SystemAudioCaptureService.ACTION_CHUNK.equals(action)) {
                String file = intent.getStringExtra(SystemAudioCaptureService.EXTRA_FILE);
                if (file != null) transcribeSystemAudioChunk(new File(file));
            }
        }
    };
    private final Runnable saveTranscriptRunnable = () -> {
        String snapshot = transcript.toString();
        saveInternalTextAsync(TRANSCRIPT_FILE, snapshot);
    };
    private final Runnable saveQuestionRunnable = () -> {
        String value = questionInput == null ? "" : questionInput.getText().toString().trim();
        prefs.edit().putString("question", value).apply();
    };
    private final Runnable autoAnswerRunnable = () -> {
        String candidate = pendingExaminerText.trim();
        pendingExaminerText = "";
        if (!candidate.isEmpty() && questionInput != null && !candidate.equals(questionInput.getText().toString().trim())) {
            setQuestionText(candidate);
        }
        String questionKey = TranscriptParser.questionKey(candidate);
        if (pendingCandidateCanAutoAnswer && autoAnswerToggle != null && autoAnswerToggle.isChecked()
                && "考官".equals(activeSpeaker) && looksLikeQuestion(questionInput.getText().toString())) {
            if (!questionKey.isEmpty() && questionKey.equals(lastAutoAnsweredQuestionKey)) {
                setStatus("同一考官问题已自动回答过 · 保留现有回答，必要时点“生成回答”重答");
                pendingCandidateCanAutoAnswer = false;
                return;
            }
            generateAnswer(true);
        }
        pendingCandidateCanAutoAnswer = false;
    };

    private static final class AnswerRequest {
        private volatile boolean cancelled;
        private HttpURLConnection connection;
        private final AnswerEpoch.Token token;

        AnswerRequest(AnswerEpoch.Token token) {
            this.token = token;
        }

        synchronized boolean attach(HttpURLConnection value) {
            if (cancelled) {
                value.disconnect();
                return false;
            }
            connection = value;
            return true;
        }

        synchronized void cancel() {
            cancelled = true;
            if (connection != null) connection.disconnect();
        }
    }

    private static final class ImportedDocument {
        final String text;
        final boolean truncated;

        ImportedDocument(String text, boolean truncated) {
            this.text = text;
            this.truncated = truncated;
        }
    }

    private interface AnswerChunkListener {
        void onChunk(String chunk);
    }

    private final Runnable recognitionRestartRunnable = () -> {
        recognitionRestartPending = false;
        if (!listening || recognizer == null) return;
        try {
            recognizer.startListening(recognizerIntent);
        } catch (Exception ignored) {
            scheduleRecognitionRestart(nextRecognitionRetryDelay());
            setStatus("语音识别暂时无法恢复 · 正在继续重试");
        }
    };

    private void scheduleRecognitionRestart(long delayMs) {
        if (!listening || recognitionRestartPending) return;
        recognitionRestartPending = true;
        handler.postDelayed(recognitionRestartRunnable, delayMs);
    }

    private long nextRecognitionRetryDelay() {
        recognitionFailureCount = Math.min(5, recognitionFailureCount + 1);
        return Math.min(15_000L, 800L << Math.max(0, recognitionFailureCount - 1));
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        IntentFilter systemAudioFilter = new IntentFilter();
        systemAudioFilter.addAction(SystemAudioCaptureService.ACTION_STATUS);
        systemAudioFilter.addAction(SystemAudioCaptureService.ACTION_CHUNK);
        ContextCompat.registerReceiver(this, systemAudioReceiver, systemAudioFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        prefs.edit().remove("apiKey").apply();
        activeSpeaker = normalizeSpeaker(prefs.getString("speaker", "考官"));
        migrateLegacyText();
        knowledge = readInternalText(KNOWLEDGE_FILE, MAX_KNOWLEDGE_CHARS);
        knowledgeName = prefs.getString("knowledgeName", "");
        transcript.append(readInternalText(TRANSCRIPT_FILE, MAX_TRANSCRIPT_CHARS));
        String restoredQuestion = TranscriptParser.parse(transcript.toString()).candidateQuestion;
        buildUi();
        handler.postDelayed(this::requestUpdateNotificationPermission, 1200L);
        if (!knowledge.isEmpty()) knowledgeText.setText(knowledgeSummary("已载入本机资料"));
        if (transcript.length() > 0) refreshLiveText("");
        String savedQuestion = prefs.getString("question", "").trim();
        String questionToRestore = savedQuestion.isEmpty() ? restoredQuestion : savedQuestion;
        if (!questionToRestore.isEmpty() && questionInput != null) {
            lastQuestion = questionToRestore;
            setQuestionText(questionToRestore);
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("系统没有可用的语音识别服务，请先启用系统语音输入");
        }
        acceptSharedTranscript(getIntent());
        scheduleBackgroundUpdateChecks();
        if (getIntent() != null && getIntent().getBooleanExtra(UpdateWorker.EXTRA_CHECK_UPDATES, false)) {
            handler.postDelayed(() -> {
                if (updateButton != null) checkGithubUpdate(updateButton);
            }, 500L);
        }
    }

    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + .5f); }
    private void setQuestionText(String value) {
        if (questionInput == null) return;
        String normalized = value == null ? "" : value.trim();
        if (normalized.contentEquals(questionInput.getText())) return;
        updatingQuestionProgrammatically = true;
        try {
            questionInput.setText(normalized);
            questionInput.setSelection(questionInput.length());
        } finally {
            updatingQuestionProgrammatically = false;
        }
        if (normalized.isEmpty()) {
            handler.removeCallbacks(saveQuestionRunnable);
            prefs.edit().remove("question").apply();
        }
    }

    private void saveQuestionNow() {
        handler.removeCallbacks(saveQuestionRunnable);
        String value = questionInput == null ? "" : questionInput.getText().toString().trim();
        if (value.isEmpty()) {
            prefs.edit().remove("question").apply();
        } else {
            prefs.edit().putString("question", value).apply();
        }
    }
    private TextView label(String text, float size, int color) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color);
        v.setFontFeatureSettings("kern"); v.setPadding(0, dp(2), 0, dp(2)); return v;
    }
    private LinearLayout section() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(16));
        l.setBackground(background);
        l.setElevation(dp(2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(8), 0, dp(8));
        l.setLayoutParams(params);
        return l;
    }
    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(14); b.setAllCaps(false);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(18, 104, 115)); background.setCornerRadius(dp(12));
        b.setBackground(background); b.setMinHeight(dp(46)); b.setElevation(dp(1));
        return b;
    }
    private void buttonColor(Button button, int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color); background.setCornerRadius(dp(12));
        button.setBackground(background);
    }

    private void buildUi() {
        mainScroll = new ScrollView(this); mainScroll.setBackgroundColor(Color.rgb(244,247,251)); mainScroll.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(18), dp(18), dp(18), dp(28)); mainScroll.addView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(dp(18), dp(18) + insets.getSystemWindowInsetTop(), dp(18), dp(28) + insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout hero = new LinearLayout(this); hero.setOrientation(LinearLayout.VERTICAL); hero.setPadding(dp(20), dp(18), dp(20), dp(20));
        GradientDrawable heroBackground = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(19, 55, 79), Color.rgb(20, 119, 119)});
        heroBackground.setCornerRadius(dp(20)); hero.setBackground(heroBackground); hero.setElevation(dp(3));
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, -2); heroParams.setMargins(0, 0, 0, dp(10)); hero.setLayoutParams(heroParams);
        TextView eyebrow = label("DEFENSE COMPANION  /  LIVE REHEARSAL", 11, Color.rgb(190, 231, 226)); eyebrow.setLetterSpacing(.08f); hero.addView(eyebrow);
        TextView title = label("答辩伴答", 30, Color.WHITE); title.setTypeface(null, Typeface.BOLD); title.setPadding(0, dp(4), 0, 0); hero.addView(title);
        TextView intro = label("资料先入库，现场只看问题、依据和能直接说出口的回答。", 14, Color.rgb(224, 244, 242)); intro.setPadding(0, dp(4), 0, 0); hero.addView(intro);
        root.addView(hero);

        LinearLayout statusBar = section(); statusBar.setBackgroundColor(Color.rgb(226,242,239));
        status = label("准备就绪 · 尚未开始收音", 14, Color.rgb(7,81,78)); status.setTypeface(null, Typeface.BOLD); statusBar.addView(status);
        TextView hint = label("麦克风与系统音频都需要 Android 授权；系统音频捕获时会保留前台通知，目标应用若禁止播放捕获会明确提示。", 12, Color.rgb(7,81,78)); hint.setPadding(0, dp(5), 0, 0); statusBar.addView(hint); root.addView(statusBar);

        LinearLayout docs = section(); TextView docsTitle = label("01  课题资料", 18, Color.rgb(23,34,45)); docsTitle.setTypeface(null, Typeface.BOLD); docs.addView(docsTitle);
        TextView docsHint = label("支持 PDF / DOCX / Markdown / TXT。文字和页码/章节标记只保存在本机；也可从小V帮记分享已生成的转写文本进来复盘。", 13, Color.rgb(102,115,127)); docs.addView(docsHint);
        importButton = button("＋ 导入课题文档"); importButton.setOnClickListener(v -> pickFile()); docs.addView(importButton);
        knowledgeText = label("还没有资料。建议放入：摘要、研究方法、创新点、局限性、关键数据和常见追问。", 13, Color.rgb(102,115,127)); knowledgeText.setPadding(0, dp(10), 0, 0); docs.addView(knowledgeText); root.addView(docs);

        LinearLayout live = section(); TextView liveTitle = label("02  实时答辩", 18, Color.rgb(23,34,45)); liveTitle.setTypeface(null, Typeface.BOLD); live.addView(liveTitle);
        speakerText = label("当前说话人：" + activeSpeaker
                + ("考官".equals(activeSpeaker) ? " · 新识别内容可作为问题" : " · 识别内容记入回答上下文"),
                14, Color.rgb(7,81,78)); speakerText.setTypeface(null, Typeface.BOLD); speakerText.setPadding(0, dp(8), 0, dp(6)); live.addView(speakerText);
        LinearLayout speakerControls = new LinearLayout(this); Button examiner = button("考官提问"); Button me = button("我的回答");
        examiner.setOnClickListener(v -> setSpeaker("考官")); me.setOnClickListener(v -> setSpeaker("我"));
        speakerControls.addView(examiner, new LinearLayout.LayoutParams(0, dp(44), 1)); LinearLayout.LayoutParams meLp = new LinearLayout.LayoutParams(0, dp(44), 1); meLp.setMargins(dp(8), 0, 0, 0); speakerControls.addView(me, meLp); live.addView(speakerControls);
        liveText = label("点击开始后，系统会持续显示最近识别到的内容。识别结果会保留在本机，停止后可复制复盘。", 15, Color.rgb(23,34,45)); liveText.setMinHeight(dp(88)); liveText.setPadding(dp(12), dp(12), dp(12), dp(12)); liveText.setBackgroundColor(Color.WHITE); live.addView(liveText);
        TextView questionLabel = label("当前考官问题（可手动修改）", 13, Color.rgb(102,115,127)); questionLabel.setPadding(0, dp(12), 0, dp(2)); live.addView(questionLabel);
        questionInput = field("例如：你的研究创新点是什么？", ""); questionInput.setSingleLine(false); questionInput.setMinLines(2); questionInput.setMaxLines(4); questionInput.setGravity(Gravity.TOP | Gravity.START); live.addView(questionInput);
        questionInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String current = s.toString().trim();
                    handler.removeCallbacks(saveQuestionRunnable);
                    handler.postDelayed(saveQuestionRunnable, 400);
                if (!updatingQuestionProgrammatically) {
                    handler.removeCallbacks(autoAnswerRunnable);
                    pendingCandidateCanAutoAnswer = false;
                    if ("考官".equals(activeSpeaker)) pendingExaminerText = current;
                }
                boolean pendingChanged = !pendingAnswerQuestion.isEmpty() && !current.equals(pendingAnswerQuestion);
                boolean displayedChanged = !displayedAnswerQuestion.isEmpty() && !current.equals(displayedAnswerQuestion);
                if (pendingChanged || displayedChanged) invalidateAnswerContext("问题已变化");
            }
            public void afterTextChanged(Editable s) { }
        });
        autoAnswerToggle = new CheckBox(this);
        autoAnswerToggle.setText("自动回答考官问句（停顿后生成，可随时关闭）");
        autoAnswerToggle.setTextSize(13);
        autoAnswerToggle.setTextColor(Color.rgb(23,34,45));
        autoAnswerToggle.setPadding(0, dp(6), 0, dp(2));
        autoAnswerToggle.setChecked(prefs.getBoolean("autoAnswer", false));
        autoAnswerToggle.setOnCheckedChangeListener((button, checked) ->
                prefs.edit().putBoolean("autoAnswer", checked).apply());
        live.addView(autoAnswerToggle);
        LinearLayout audioModes = new LinearLayout(this); audioModes.setGravity(Gravity.CENTER_VERTICAL); audioModes.setPadding(0, dp(10), 0, 0);
        listeningButton = button("麦克风收音"); listeningButton.setOnClickListener(v -> toggleListening());
        audioModes.addView(listeningButton, new LinearLayout.LayoutParams(0, dp(48), 1));
        systemAudioButton = button("开启系统音频"); buttonColor(systemAudioButton, Color.rgb(35, 92, 121));
        systemAudioButton.setOnClickListener(v -> toggleSystemAudio());
        LinearLayout.LayoutParams systemAudioLp = new LinearLayout.LayoutParams(0, dp(48), 1); systemAudioLp.setMargins(dp(10), 0, 0, 0);
        audioModes.addView(systemAudioButton, systemAudioLp);
        live.addView(audioModes);
        TextView audioHint = label("系统音频：Android 10+ 需要一次性授权；部分会议、通话、DRM 或应用会禁止播放捕获。开启后以 4 秒片段送到你配置的音频转写接口。", 12, Color.rgb(102,115,127)); audioHint.setPadding(0, dp(6), 0, 0); live.addView(audioHint);
        LinearLayout controls = new LinearLayout(this); controls.setGravity(Gravity.CENTER_VERTICAL); controls.setPadding(0, dp(10), 0, 0);
        generateButton = button("生成回答"); generateButton.setOnClickListener(v -> handleAnswerButton()); LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(0, dp(48), 1); askLp.setMargins(dp(10),0,0,0); controls.addView(generateButton, askLp); live.addView(controls); root.addView(live);
        LinearLayout transcriptControls = new LinearLayout(this); transcriptControls.setPadding(0, dp(8), 0, 0);
        Button pasteTranscript = button("粘贴小V转写"); buttonColor(pasteTranscript, Color.rgb(71,99,113)); pasteTranscript.setOnClickListener(v -> importClipboardTranscript());
        transcriptControls.addView(pasteTranscript, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button export = button("分享转写记录"); buttonColor(export, Color.rgb(71,99,113));
        export.setOnClickListener(v -> shareTranscript()); LinearLayout.LayoutParams exportLp = new LinearLayout.LayoutParams(0, dp(44), 1); exportLp.setMargins(dp(8), 0, 0, 0); transcriptControls.addView(export, exportLp);
        live.addView(transcriptControls);
        Button clear = button("清空本机记录"); buttonColor(clear, Color.rgb(198,90,98)); clear.setOnClickListener(v -> confirmClearLocalData()); live.addView(clear);

        LinearLayout answer = section(); TextView answerTitle = label("03  回答建议", 18, Color.rgb(23,34,45)); answerTitle.setTypeface(null, Typeface.BOLD); answer.addView(answerTitle);
        answerContextText = label("尚未生成回答", 12, Color.rgb(71,99,113));
        answerContextText.setPadding(0, dp(4), 0, dp(2));
        answer.addView(answerContextText);
        stopAnswerButton = button("停止当前回答");
        buttonColor(stopAnswerButton, Color.rgb(198,90,98));
        stopAnswerButton.setVisibility(View.GONE);
        stopAnswerButton.setOnClickListener(v -> stopAnswerAndExplain());
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(-1, dp(44));
        stopLp.setMargins(0, dp(8), 0, dp(8));
        answer.addView(stopAnswerButton, stopLp);
        answerText = label("识别到考官问题后，点“生成回答”。答案会优先引用你导入的课题资料；没有配置模型时，会先给出本地结构化提纲。", 15, Color.rgb(23,34,45)); answerText.setMinHeight(dp(150)); answerText.setPadding(dp(14), dp(14), dp(14), dp(14)); answerText.setBackgroundColor(Color.WHITE); answerText.setTextIsSelectable(true); answer.addView(answerText);
        LinearLayout answerActions = new LinearLayout(this);
        Button copyAnswer = button("复制回答要点"); buttonColor(copyAnswer, Color.rgb(71,99,113)); copyAnswer.setOnClickListener(v -> copyAnswer()); answerActions.addView(copyAnswer, new LinearLayout.LayoutParams(0, dp(44), 1));
        localAnswerButton = button("本机应急回答"); buttonColor(localAnswerButton, Color.rgb(71,99,113)); localAnswerButton.setOnClickListener(v -> generateLocalAnswer());
        LinearLayout.LayoutParams localLp = new LinearLayout.LayoutParams(0, dp(44), 1); localLp.setMargins(dp(8), 0, 0, 0); answerActions.addView(localAnswerButton, localLp);
        answer.addView(answerActions); root.addView(answer);
        LinearLayout taskActions = new LinearLayout(this); taskActions.setPadding(0, dp(8), 0, 0);
        Button summaryButton = button("总结当前对话"); buttonColor(summaryButton, Color.rgb(71,99,113));
        summaryButton.setOnClickListener(v -> generateTaskAnswer("summary"));
        taskActions.addView(summaryButton, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button followUpButton = button("生成追问"); buttonColor(followUpButton, Color.rgb(71,99,113));
        followUpButton.setOnClickListener(v -> generateTaskAnswer("followup"));
        LinearLayout.LayoutParams followLp = new LinearLayout.LayoutParams(0, dp(44), 1); followLp.setMargins(dp(8), 0, 0, 0); taskActions.addView(followUpButton, followLp);
        answer.addView(taskActions);
        syncAnswerAvailability();

        LinearLayout settings = section(); TextView setTitle = label("04  可选模型设置", 18, Color.rgb(23,34,45)); setTitle.setTypeface(null, Typeface.BOLD); settings.addView(setTitle);
        TextView setHint = label("支持 HTTPS 的 OpenAI 兼容接口。长文档会按当前问题检索相关原文，不截掉后半部分。问题或转写更新会使旧回答失效；留空可用本地提纲。API Key 只在本次运行期间使用。", 13, Color.rgb(102,115,127)); settings.addView(setHint);
        endpointInput = field("接口地址（例如 https://api.openai.com/v1/chat/completions）", prefs.getString("endpoint", "")); settings.addView(endpointInput);
        modelInput = field("模型名称（例如 gpt-4o-mini）", prefs.getString("model", "gpt-4o-mini")); settings.addView(modelInput);
        Button providerPreset = button("选择模型服务预设"); buttonColor(providerPreset, Color.rgb(71,99,113));
        providerPreset.setOnClickListener(v -> showProviderPresets());
        settings.addView(providerPreset);
        apiKeyInput = field("API Key（仅本次运行使用，不会保存）", "");
        apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        apiKeyInput.setAutofillHints((String[]) null);
        apiKeyInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        settings.addView(apiKeyInput);
        audioEndpointInput = field("音频转写接口（留空则使用上面的接口）", prefs.getString("audioEndpoint", "")); settings.addView(audioEndpointInput);
        audioModelInput = field("音频模型（例如 whisper-1）", prefs.getString("audioModel", "whisper-1")); settings.addView(audioModelInput);
        CheckBox showKey = new CheckBox(this); showKey.setText("显示 API Key"); showKey.setTextSize(13); showKey.setTextColor(Color.rgb(23,34,45)); settings.addView(showKey);
        showKey.setOnCheckedChangeListener((button, checked) -> {
            int selection = apiKeyInput.getSelectionEnd();
            apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | (checked
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            apiKeyInput.setSelection(Math.max(0, Math.min(selection, apiKeyInput.length())));
        });
        streamingToggle = new CheckBox(this);
        streamingToggle.setText("使用流式回答（逐段显示；新问题会立即丢弃旧流）");
        streamingToggle.setTextSize(13);
        streamingToggle.setTextColor(Color.rgb(23,34,45));
        streamingToggle.setPadding(0, dp(6), 0, dp(2));
        streamingToggle.setChecked(prefs.getBoolean("streaming", false));
        streamingToggle.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("streaming", checked).apply());
        settings.addView(streamingToggle);
        englishRecognitionToggle = new CheckBox(this);
        englishRecognitionToggle.setText("使用英文语音识别（关闭为普通话）");
        englishRecognitionToggle.setTextSize(13);
        englishRecognitionToggle.setTextColor(Color.rgb(23,34,45));
        englishRecognitionToggle.setPadding(0, dp(6), 0, dp(2));
        englishRecognitionToggle.setChecked(prefs.getBoolean("englishRecognition", false));
        englishRecognitionToggle.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean("englishRecognition", checked).apply();
            if (listening) {
                stopListening();
                startListening();
            }
        });
        settings.addView(englishRecognitionToggle);
        Button save = button("保存设置"); save.setOnClickListener(v -> { prefs.edit().putString("endpoint", endpointInput.getText().toString().trim()).putString("model", modelInput.getText().toString().trim()).putString("audioEndpoint", audioEndpointInput.getText().toString().trim()).putString("audioModel", audioModelInput.getText().toString().trim()).putBoolean("streaming", streamingToggle.isChecked()).remove("apiKey").apply(); Toast.makeText(this, "接口与模型设置已保存 · Key 仅本次运行有效", Toast.LENGTH_SHORT).show(); }); settings.addView(save);
        updateButton = button("检查 GitHub 更新"); buttonColor(updateButton, Color.rgb(71,99,113)); updateButton.setOnClickListener(v -> checkGithubUpdate(updateButton)); settings.addView(updateButton); root.addView(settings);

        TextView privacy = label("隐私提示  ·  本应用需保持前台才能持续收音；不保存原始录音，转写稿和资料写入应用私有目录，并关闭云备份。Android 语音识别可能由系统服务处理；配置云端模型时，近期对话和相关资料片段会发送到该服务。", 12, Color.rgb(102,115,127)); privacy.setPadding(0, dp(15), 0, 0); root.addView(privacy);
        setContentView(mainScroll);
    }

    private void scrollToAnswer() {
        if (answerText == null || mainScroll == null) return;
        mainScroll.post(() -> {
            View target = stopAnswerButton != null
                    && stopAnswerButton.getVisibility() == View.VISIBLE
                    ? stopAnswerButton : answerText;
            Rect bounds = new Rect();
            target.getDrawingRect(bounds);
            mainScroll.offsetDescendantRectToMyCoords(target, bounds);
            int topInset = 0;
            if (mainScroll.getRootWindowInsets() != null) {
                topInset = mainScroll.getRootWindowInsets().getSystemWindowInsetTop();
            }
            int y = bounds.top - topInset - dp(72);
            mainScroll.smoothScrollTo(0, Math.max(0, y));
        });
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(value); e.setTextSize(14); e.setSingleLine(true);
        e.setTextColor(Color.rgb(23, 34, 45)); e.setHintTextColor(Color.rgb(145, 157, 166));
        e.setPadding(dp(14), dp(3), dp(14), dp(3));
        GradientDrawable background = new GradientDrawable(); background.setColor(Color.rgb(247, 249, 251)); background.setCornerRadius(dp(10));
        e.setBackground(background);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50)); lp.setMargins(0, dp(8), 0, 0); e.setLayoutParams(lp); return e;
    }
    private void setStatus(String text) { if (status != null) status.setText(text); }

    private void checkGithubUpdate(Button updateButton) {
        updateButton.setEnabled(false);
        updateButton.setText("正在连接 GitHub…");
        setStatus("正在检查 GitHub Releases · 慢速网络会继续等待");
        new Thread(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(GITHUB_LATEST_API).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(0);
                connection.setReadTimeout(0);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("User-Agent", "DefenseAssistant/" + BuildConfig.VERSION_NAME);
                int code = connection.getResponseCode();
                InputStream stream = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
                if (stream == null) throw new IllegalStateException("GitHub 没有返回响应");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = stream.read(buffer)) != -1) out.write(buffer, 0, n);
                String response = new String(out.toByteArray(), StandardCharsets.UTF_8);
                connection.disconnect();
                if (code < 200 || code >= 300) throw new IllegalStateException("GitHub HTTP " + code + ": " + response.substring(0, Math.min(240, response.length())));
                JSONObject release = new JSONObject(response);
                String tag = release.optString("tag_name", "");
                String name = release.optString("name", tag);
                String releaseUrl = release.optString("html_url", "https://github.com/" + GITHUB_REPO + "/releases");
                String downloadUrl = "";
                String fallbackApkUrl = "";
                JSONArray assets = release.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset == null) continue;
                        String assetName = asset.optString("name", "");
                        if (assetName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                            String candidate = asset.optString("browser_download_url", "");
                            if (fallbackApkUrl.isEmpty()) fallbackApkUrl = candidate;
                            if (assetName.toLowerCase(Locale.ROOT).startsWith("defense-assistant-")) {
                                downloadUrl = candidate;
                                break;
                            }
                        }
                    }
                }
                if (downloadUrl.isEmpty()) downloadUrl = fallbackApkUrl;
                if (tag.isEmpty()) throw new IllegalStateException("Release 没有版本号");
                final String result;
                final String targetUrl;
                final String releaseNotes = release.optString("body", "");
                final String releaseTag = tag;
                final String releaseApkUrl = downloadUrl;
                final String releaseHtmlUrl = releaseUrl;
                final String releaseName = name;
                if (isNewerVersion(tag, BuildConfig.VERSION_NAME)) {
                    targetUrl = downloadUrl.isEmpty() ? releaseUrl : downloadUrl;
                    result = "发现新版本 " + name + " · 可在应用内加入 GitHub 下载队列";
                } else {
                    targetUrl = "";
                    result = "当前已是最新版本 " + BuildConfig.VERSION_NAME + " · GitHub Releases 已连接";
                }
                runOnUiThread(() -> {
                    updateButton.setEnabled(true);
                    if (!targetUrl.isEmpty()) {
                        updateButton.setText("下载 GitHub 更新");
                        updateButton.setOnClickListener(v -> {
                            if (releaseApkUrl.isEmpty()) {
                                openUrl(releaseHtmlUrl);
                            } else {
                                enqueueGithubDownload(releaseApkUrl, releaseTag, updateButton);
                            }
                        });
                        showUpdateDialog(releaseName, releaseTag, releaseNotes, releaseApkUrl, releaseHtmlUrl, updateButton);
                    } else {
                        updateButton.setText("当前已是最新 " + BuildConfig.VERSION_NAME);
                    }
                    setStatus(result);
                });
            } catch (Exception ex) {
                final String result = "GitHub 更新检查失败：" + ex.getMessage();
                runOnUiThread(() -> {
                    updateButton.setEnabled(true);
                    updateButton.setText("重试 GitHub 更新");
                    updateButton.setOnClickListener(v -> checkGithubUpdate(updateButton));
                    setStatus(result + " · 没有设置应用层超时，网络恢复后可重试");
                });
            }
        }, "github-update-check").start();
    }

    private void requestUpdateNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestingUpdateNotificationPermission = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }
    }

    private void showUpdateDialog(String name, String tag, String notes, String apkUrl,
                                  String releaseUrl, Button updateButton) {
        String text = notes == null ? "" : notes.trim();
        if (text.length() > 1800) text = text.substring(0, 1800) + "…";
        String message = "版本：" + tag + "\n\n" + (text.isEmpty() ? "GitHub Release 没有附加说明。" : text)
                + "\n\n下载源：GitHub Releases\n下载过程由 Android DownloadManager 管理，不设置应用层 30 秒熔断。";
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("发现 GitHub 更新 · " + name)
                .setMessage(message)
                .setNegativeButton("稍后", null)
                .setNeutralButton("打开网页", (d, which) -> openUrl(releaseUrl))
                .setPositiveButton(apkUrl.isEmpty() ? "打开下载页" : "应用内下载", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (apkUrl.isEmpty()) openUrl(releaseUrl);
            else enqueueGithubDownload(apkUrl, tag, updateButton);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void enqueueGithubDownload(String apkUrl, String tag, Button updateButton) {
        if (apkUrl == null || !apkUrl.startsWith("https://github.com/")) {
            Toast.makeText(this, "更新文件不是 GitHub 官方下载地址", Toast.LENGTH_LONG).show();
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            setStatus("Android 下载服务不可用 · 可打开 GitHub Releases 手动下载");
            return;
        }
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl));
            request.setTitle("答辩伴答 " + tag);
            request.setDescription("从 GitHub Releases 下载更新");
            request.setMimeType("application/vnd.android.package-archive");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalFilesDir(this, android.os.Environment.DIRECTORY_DOWNLOADS, "defense-assistant-" + tag + ".apk");
            long id = manager.enqueue(request);
            getSharedPreferences(UpdateWorker.PREFS, MODE_PRIVATE).edit().putLong(UpdateWorker.DOWNLOAD_ID, id).apply();
            updateButton.setText("GitHub 更新已加入下载");
            updateButton.setEnabled(true);
            updateButton.setOnClickListener(v -> setStatus("Android 下载管理器正在处理更新 · 完成后会弹出安装确认"));
            setStatus("已从 GitHub 加入下载队列 · 慢速网络会继续等待，不设置应用层熔断");
        } catch (Exception error) {
            setStatus("加入 GitHub 下载失败 · " + safeMessage(error));
        }
    }

    private void scheduleBackgroundUpdateChecks() {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(UpdateWorker.class, 6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build();
        WorkManager.getInstance(getApplicationContext()).enqueueUniquePeriodicWork(
                UPDATE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request);
    }

    private boolean isNewerVersion(String remoteTag, String localVersion) {
        String remote = remoteTag.startsWith("v") || remoteTag.startsWith("V") ? remoteTag.substring(1) : remoteTag;
        String[] r = remote.split("\\.");
        String[] l = localVersion.split("\\.");
        int length = Math.max(r.length, l.length);
        for (int i = 0; i < length; i++) {
            int rv = i < r.length ? numericVersionPart(r[i]) : 0;
            int lv = i < l.length ? numericVersionPart(l[i]) : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private int numericVersionPart(String value) {
        String digits = value.replaceAll("[^0-9].*", "");
        if (digits.isEmpty()) return 0;
        try { return Integer.parseInt(digits); } catch (NumberFormatException ignored) { return 0; }
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception ex) { Toast.makeText(this, "无法打开 GitHub 下载页", Toast.LENGTH_SHORT).show(); }
    }

    private void showProviderPresets() {
        String[] names = {"OpenAI", "DeepSeek", "Qwen", "GLM", "Kimi", "自定义"};
        new AlertDialog.Builder(this)
                .setTitle("选择模型服务预设")
                .setItems(names, (dialog, which) -> {
                    String endpoint;
                    String model;
                    switch (which) {
                        case 0: endpoint = "https://api.openai.com/v1"; model = "gpt-4o-mini"; break;
                        case 1: endpoint = "https://api.deepseek.com/v1"; model = "deepseek-chat"; break;
                        case 2: endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1"; model = "qwen-plus"; break;
                        case 3: endpoint = "https://open.bigmodel.cn/api/paas/v4"; model = "glm-4-flash"; break;
                        case 4: endpoint = "https://api.moonshot.cn/v1"; model = "moonshot-v1-8k"; break;
                        default: return;
                    }
                    endpointInput.setText(endpoint);
                    modelInput.setText(model);
                    prefs.edit().putString("endpoint", endpoint).putString("model", model).apply();
                    setStatus("已选择 " + names[which] + " 预设 · 请填入对应 API Key");
                })
                .show();
    }
    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/plain",
                "text/markdown",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        });
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, FILE_REQUEST);
    }

    private void importDocument(Uri uri) {
        if (uri == null) return;
        final long generation = ++importGeneration;
        String name = fileName(uri);
        importButton.setEnabled(false);
        importButton.setText("正在读取文档…");
        setStatus("正在后台解析 “" + name + "” · 大文档会稍慢，请保持应用在前台");
        new Thread(() -> {
            try {
                String lowerName = name.toLowerCase(Locale.ROOT);
                ImportedDocument document;
                if (lowerName.endsWith(".docx")) {
                    document = readDocx(uri);
                } else if (lowerName.endsWith(".pdf")) {
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IllegalArgumentException("无法打开所选 PDF");
                        document = new ImportedDocument(PdfTextExtractor.extract(this, input, MAX_KNOWLEDGE_CHARS), false);
                    }
                } else {
                    document = new ImportedDocument(readText(uri), false);
                }
                String cleaned = normalizeImportedText(document.text);
                if (cleaned.isEmpty()) throw new IllegalArgumentException("文档没有可读取的文字");
                final boolean truncated = document.truncated || cleaned.length() > MAX_KNOWLEDGE_CHARS;
                if (truncated) {
                    cleaned = cleaned.substring(0, Math.min(cleaned.length(), MAX_KNOWLEDGE_CHARS));
                }
                final String imported = cleaned;
                persistImportedKnowledge(generation, name, imported, truncated);
            } catch (Exception ex) {
                final String message = ex.getMessage() == null ? "未知错误" : ex.getMessage();
                runOnUiThread(() -> {
                    if (generation != importGeneration) return;
                    importButton.setEnabled(true);
                    importButton.setText("＋ 导入课题文档");
                    setStatus("文档导入失败 · " + message);
                    Toast.makeText(this, "导入失败：" + message, Toast.LENGTH_LONG).show();
                });
            }
        }, "document-import").start();
    }

    private void persistImportedKnowledge(long generation, String name, String imported, boolean truncated) {
        if (generation != importGeneration) return;
        try {
            storageExecutor.execute(() -> {
                if (generation != importGeneration) return;
                boolean saved = writeInternalText(KNOWLEDGE_FILE, imported);
                runOnUiThread(() -> {
                    if (generation != importGeneration) return;
                    if (!saved) {
                        importButton.setEnabled(true);
                        importButton.setText("＋ 导入课题文档");
                        setStatus("文档读取成功，但无法写入本机存储 · 请检查可用空间后重试");
                        Toast.makeText(this, "课题资料未能保存，请检查手机可用空间", Toast.LENGTH_LONG).show();
                        return;
                    }
                    invalidateAnswerContext("课题资料已变化");
                    knowledge = imported;
                    knowledgeName = name;
                    prefs.edit().putString("knowledgeName", name).apply();
                    importButton.setEnabled(true);
                    importButton.setText("＋ 替换课题文档");
                    knowledgeText.setText(knowledgeSummary("已导入 " + name));
                    setStatus("资料已就绪 · 已载入 " + imported.length()
                            + " 字符 · 回答时会按问题检索相关原文"
                            + (truncated ? " · 超长部分未保存" : ""));
                    Toast.makeText(this, "课题资料导入完成", Toast.LENGTH_SHORT).show();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The activity is being destroyed; a later launch can import again.
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptSharedTranscript(intent);
        if (intent != null && intent.getBooleanExtra(UpdateWorker.EXTRA_CHECK_UPDATES, false)) {
            handler.postDelayed(() -> {
                if (updateButton != null) checkGithubUpdate(updateButton);
            }, 500L);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        continuePendingUpdateInstall();
        drainPendingSystemAudioChunks();
    }

    private void continuePendingUpdateInstall() {
        SharedPreferences updatePrefs = getSharedPreferences(UpdateWorker.PREFS, MODE_PRIVATE);
        if (!updatePrefs.getBoolean(UpdateDownloadReceiver.PENDING_INSTALL, false)) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) return;
        long id = updatePrefs.getLong(UpdateWorker.DOWNLOAD_ID, -1L);
        if (id >= 0) {
            updatePrefs.edit().putBoolean(UpdateDownloadReceiver.PENDING_INSTALL, false).apply();
            setStatus("已获得安装授权 · 请点通知栏中的“答辩伴答更新已下载”继续安装");
        }
    }

    private void drainPendingSystemAudioChunks() {
        File cache = getCacheDir();
        File[] files = cache == null ? null : cache.listFiles((dir, name) -> name.startsWith("system-audio-") && name.endsWith(".wav"));
        if (files == null) return;
        for (File file : files) transcribeSystemAudioChunk(file);
    }
    private void acceptSharedTranscript(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (shared == null || shared.toString().trim().isEmpty()) return;
        acceptSharedTranscriptText(shared.toString(), "分享");
    }

    private void importClipboardTranscript() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip() || clipboard.getPrimaryClip() == null
                || clipboard.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "剪贴板里没有可导入的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipData.Item item = clipboard.getPrimaryClip().getItemAt(0);
        CharSequence value = item == null ? null : item.coerceToText(this);
        if (value == null || value.toString().trim().isEmpty()) {
            Toast.makeText(this, "剪贴板里没有可导入的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        acceptSharedTranscriptText(value.toString(), "剪贴板");
    }

    private void acceptSharedTranscriptText(String shared, String sourceLabel) {
        String text = shared == null ? "" : shared.trim();
        if (text.isEmpty()) return;
        if (text.length() > MAX_TRANSCRIPT_CHARS) {
            text = text.substring(text.length() - MAX_TRANSCRIPT_CHARS);
            int firstLine = text.indexOf('\n');
            if (firstLine >= 0 && firstLine < 1200) text = text.substring(firstLine + 1);
        }
        TranscriptParser.Result parsed = TranscriptParser.parse(text);
        TranscriptMerger.MergeResult merge = TranscriptMerger.mergeSnapshot(
                existingExaminerTranscript(), parsed.normalizedText);
        if (merge.duplicate) {
            if (!parsed.candidateQuestion.isEmpty()) {
                lastQuestion = parsed.candidateQuestion;
                setQuestionText(lastQuestion);
            }
            refreshLiveText("");
            setStatus("这段" + sourceLabel + "转写已经在记录中，没有重复追加");
            return;
        }
        String label = parsed.hasExaminerLabel
                ? sourceLabel + "转写（已识别说话人标签，请核对）"
                : sourceLabel + "转写（未区分说话人）";
        String importedText = merge.hasOverlap ? merge.addition : parsed.normalizedText;
        String entry = label + (merge.hasOverlap ? " · 追加内容" : "") + "：\n" + importedText;
        invalidateAnswerContext("新转写已导入");
        transcript.append(transcript.length() == 0 ? "" : "\n").append(entry);
        trimTranscriptIfNeeded();
        if (!parsed.candidateQuestion.isEmpty()) {
            lastQuestion = parsed.candidateQuestion;
            setQuestionText(lastQuestion);
        } else if (questionInput != null) {
            lastQuestion = questionInput.getText().toString().trim();
        }
        scheduleTranscriptSave();
        refreshLiveText("");
        if (parsed.hasExaminerLabel) setSpeaker("考官");
        pendingExaminerText = lastQuestion;
        pendingCandidateCanAutoAnswer = parsed.hasExaminerLabel && looksLikeQuestion(lastQuestion);
        updateAnswerAvailability(parsed.hasExaminerLabel ? "已导入考官转写" : "已导入转写");
        if (parsed.hasExaminerLabel && autoAnswerToggle != null
                && autoAnswerToggle.isChecked() && looksLikeQuestion(lastQuestion)) {
            handler.removeCallbacks(autoAnswerRunnable);
            handler.postDelayed(autoAnswerRunnable, 1300);
            setStatus("已从" + sourceLabel + "导入转写 · 等待停顿确认后自动生成候选问题");
            return;
        }
        setStatus(parsed.hasExaminerLabel
                ? "已从" + sourceLabel + "导入带说话人标签的转写 · 已填入考官候选问题，请核对"
                : "已从" + sourceLabel + "导入转写 · 没有可靠的说话人标签，请确认候选问题后生成");
    }

    private String existingExaminerTranscript() {
        String value = transcript.toString();
        StringBuilder source = new StringBuilder();
        for (String line : value.split("\\R+")) {
            if (line.startsWith("分享转写") || line.startsWith("剪贴板转写")) continue;
            if (source.length() > 0) source.append('\n');
            source.append(line);
        }
        return source.length() == 0 ? value : source.toString();
    }

    private String fileName(Uri uri) { String name = uri.getLastPathSegment(); try (Cursor c = getContentResolver().query(uri, null, null, null, null)) { if (c != null && c.moveToFirst()) { int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (i >= 0) name = c.getString(i); } } catch (Exception ignored) { } return name == null ? "document.txt" : name; }
    private String readText(Uri uri) throws Exception {
        byte[] bytes = readBytes(uri);
        String text;
        if (startsWith(bytes, (byte) 0xFF, (byte) 0xFE)
                || startsWith(bytes, (byte) 0xFE, (byte) 0xFF)) {
            text = decode(bytes, StandardCharsets.UTF_16);
        } else if (startsWith(bytes, (byte) 0xEF, (byte) 0xBB, (byte) 0xBF)) {
            text = decode(sliceFrom(bytes, 3), StandardCharsets.UTF_8);
        } else {
            try {
                text = decode(bytes, StandardCharsets.UTF_8);
            } catch (CharacterCodingException ex) {
                text = decode(bytes, Charset.forName("GB18030"));
            }
        }
        if (text.indexOf('\u0000') >= 0) {
            throw new IllegalArgumentException("请导入 TXT 或 DOCX；当前文件不是可读的文本");
        }
        return text;
    }

    private byte[] readBytes(Uri uri) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IllegalArgumentException("无法打开所选文件");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_IMPORTED_BYTES) {
                    throw new IllegalArgumentException("文件过大，请导入 20MB 以内的 TXT 或 DOCX");
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private String decode(byte[] bytes, Charset charset) throws CharacterCodingException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) return false;
        }
        return true;
    }

    private byte[] sliceFrom(byte[] bytes, int offset) {
        byte[] value = new byte[bytes.length - offset];
        System.arraycopy(bytes, offset, value, 0, value.length);
        return value;
    }

    private ImportedDocument readDocx(Uri uri) throws Exception {
        AtomicBoolean truncated = new AtomicBoolean(false);
        String text = DocxTextExtractor.extract(
                new ByteArrayInputStream(readBytes(uri)),
                MAX_IMPORTED_BYTES * 2,
                MAX_KNOWLEDGE_CHARS,
                truncated::set);
        return new ImportedDocument(text, truncated.get());
    }

    private String normalizeImportedText(String input) {
        if (input == null) return "";
        String text = input.replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("[\\t\\u000B\\f]+", " ");
        text = text.replaceAll(" {2,}", " ");
        text = text.replaceAll("\\n{3,}", "\n\n");
        return text.trim();
    }

    private String knowledgeSummary(String prefix) {
        String preview = knowledge.substring(0, Math.min(260, knowledge.length()))
                .replace('\n', ' ');
        return prefix + " · " + knowledge.length() + " 字符 · "
                + preview + (knowledge.length() > 260 ? "…" : "");
    }

    private void refreshLiveText(String partialLine) {
        if (liveText == null) return;
        String tail = transcript.toString();
        String omitted = "";
        if (tail.length() > 6000) {
            int start = Math.max(0, tail.length() - 6000);
            int newline = tail.indexOf('\n', start);
            if (newline >= 0 && newline + 1 < tail.length()) start = newline + 1;
            omitted = "（较早记录已保留在本机，当前只显示最近内容）\n";
            tail = tail.substring(start);
        }
        StringBuilder display = new StringBuilder(omitted).append(tail.trim());
        if (!partialLine.isEmpty() && !display.toString().trim().endsWith(partialLine)) {
            if (display.length() > 0) display.append('\n');
            display.append(partialLine);
        }
        liveText.setText(display.length() == 0
                ? "点击开始后，系统会持续显示最近识别到的内容。识别结果会保留在本机，停止后可复制复盘。"
                : display.toString());
    }

    private void trimTranscriptIfNeeded() {
        if (transcript.length() <= MAX_TRANSCRIPT_CHARS) return;
        int start = transcript.length() - MAX_TRANSCRIPT_CHARS;
        int newline = transcript.indexOf("\n", start);
        if (newline >= 0) start = newline + 1;
        transcript.delete(0, start);
    }

    private void scheduleTranscriptSave() {
        handler.removeCallbacks(saveTranscriptRunnable);
        handler.postDelayed(saveTranscriptRunnable, 800);
    }

    private void saveTranscriptNow() {
        handler.removeCallbacks(saveTranscriptRunnable);
        String snapshot = transcript.toString();
        try {
            storageExecutor.execute(() -> writeInternalText(TRANSCRIPT_FILE, snapshot));
        } catch (RejectedExecutionException ignored) {
            // The activity is being destroyed; the previous atomic snapshot remains valid.
        }
    }

    private void copyAnswer() {
        String content = answerText == null ? "" : answerText.getText().toString().trim();
        if (content.isEmpty()) { Toast.makeText(this, "当前没有可复制的回答", Toast.LENGTH_SHORT).show(); return; }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) { Toast.makeText(this, "系统剪贴板不可用", Toast.LENGTH_SHORT).show(); return; }
        clipboard.setPrimaryClip(ClipData.newPlainText("答辩回答要点", content));
        Toast.makeText(this, "回答要点已复制", Toast.LENGTH_SHORT).show();
    }

    private void migrateLegacyText() {
        String legacyKnowledge = prefs.getString("knowledge", "");
        String legacyTranscript = prefs.getString("transcript", "");
        boolean migrated = true;
        if (!legacyKnowledge.isEmpty() && !new File(getFilesDir(), KNOWLEDGE_FILE).exists()) {
            migrated = writeInternalText(KNOWLEDGE_FILE, legacyKnowledge);
        }
        if (!legacyTranscript.isEmpty() && !new File(getFilesDir(), TRANSCRIPT_FILE).exists()) {
            migrated = writeInternalText(TRANSCRIPT_FILE, legacyTranscript) && migrated;
        }
        if (migrated && (!legacyKnowledge.isEmpty() || !legacyTranscript.isEmpty())) {
            prefs.edit().remove("knowledge").remove("transcript").apply();
        }
    }

    private String readInternalText(String fileName, int maxChars) {
        File file = new File(getFilesDir(), fileName);
        if (!file.isFile()) return "";
        AtomicFile atomicFile = new AtomicFile(file);
        try (FileInputStream input = atomicFile.openRead()) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            String value = new String(output.toByteArray(), StandardCharsets.UTF_8);
            if (value.length() <= maxChars) return value;
            int start = value.length() - maxChars;
            int newline = value.indexOf('\n', start);
            return value.substring(newline >= 0 ? newline + 1 : start);
        } catch (Exception ignored) {
            return "";
        }
    }

    private void saveInternalTextAsync(String fileName, String value) {
        final String snapshot = value == null ? "" : value;
        try {
            storageExecutor.execute(() -> writeInternalText(fileName, snapshot));
        } catch (RejectedExecutionException ignored) {
            // The activity is being destroyed; the previous atomic snapshot remains valid.
        }
    }

    private boolean writeInternalText(String fileName, String value) {
        File file = new File(getFilesDir(), fileName);
        AtomicFile atomicFile = new AtomicFile(file);
        FileOutputStream output = null;
        try {
            output = atomicFile.startWrite();
            output.write(value.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
            atomicFile.finishWrite(output);
            return true;
        } catch (Exception ignored) {
            if (output != null) atomicFile.failWrite(output);
            return false;
        }
    }

    private void deleteInternalTextAsync(String fileName) {
        try {
            storageExecutor.execute(() -> {
                File file = new File(getFilesDir(), fileName);
                file.delete();
            });
        } catch (RejectedExecutionException ignored) {
            // The next launch cannot observe stale in-memory state after a clear.
        }
    }

    private String normalizeSpeaker(String speaker) {
        return "我".equals(speaker) ? "我" : "考官";
    }

    private void setSpeaker(String speaker) {
        speaker = normalizeSpeaker(speaker);
        if (!speaker.equals(activeSpeaker)) {
            handler.removeCallbacks(autoAnswerRunnable);
            pendingExaminerText = "";
            pendingCandidateCanAutoAnswer = false;
            if (activeAnswerRequest != null || !pendingAnswerQuestion.isEmpty() || answerEpoch.hasActive()) {
                invalidateAnswerContext("说话人模式已切换，已取消回答生成");
            }
        }
        activeSpeaker = speaker;
        prefs.edit().putString("speaker", speaker).apply();
        if (!"考官".equals(speaker)) pendingCandidateCanAutoAnswer = false;
        updateAnswerAvailability("speaker");
        if (speakerText != null) speakerText.setText("当前说话人：" + speaker + ("考官".equals(speaker) ? " · 新识别内容可作为问题" : " · 识别内容记入回答上下文"));
    }
    private void syncAnswerAvailability() {
        boolean canAnswer = "考官".equals(activeSpeaker);
        if (generateButton != null) generateButton.setEnabled(canAnswer);
        if (localAnswerButton != null) localAnswerButton.setEnabled(canAnswer);
    }
    private void setStopAnswerVisible(boolean visible) {
        if (stopAnswerButton != null) {
            stopAnswerButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }
    private void updateAnswerAvailability(String reason) {
        syncAnswerAvailability();
        if (!"考官".equals(activeSpeaker)) {
            setStatus("当前处于“我的回答”模式 · 切回“考官提问”后生成回答");
        }
    }
    private void shareTranscript() {
        String content = transcript.toString().trim();
        if (content.isEmpty()) {
            Toast.makeText(this, "还没有转写记录", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "答辩演练转写");
        send.putExtra(Intent.EXTRA_TEXT, content);
        startActivity(Intent.createChooser(send, "导出转写记录"));
    }

    private void confirmClearLocalData() {
        new AlertDialog.Builder(this)
                .setTitle("清空本机记录？")
                .setMessage("课题资料、转写记录和当前问题都会从本机删除。接口地址和模型名称会保留。")
                .setPositiveButton("清空", (dialog, which) -> clearLocalData())
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearLocalData() {
        handler.removeCallbacks(saveTranscriptRunnable);
        handler.removeCallbacks(saveQuestionRunnable);
        importGeneration++;
        importButton.setEnabled(true);
        importButton.setText("＋ 导入课题文档");
        invalidateAnswerContext("本机资料和对话已清空");
        listening = false;
        if (listeningButton != null) listeningButton.setText("开始收音");
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        releaseRecognizer();
        pendingExaminerText = "";
        pendingCandidateCanAutoAnswer = false;
        lastExaminerSegmentAt = 0L;
        lastFinalSpeaker = "";
        lastFinalText = "";
        clearPartial();
        recognitionFailureCount = 0;
        transcript.setLength(0);
        knowledge = "";
        knowledgeName = "";
        lastQuestion = "";
        prefs.edit().remove("knowledge").remove("transcript").remove("knowledgeName").remove("apiKey").apply();
        prefs.edit().remove("question").apply();
        deleteInternalTextAsync(KNOWLEDGE_FILE);
        deleteInternalTextAsync(TRANSCRIPT_FILE);
        liveText.setText("本机转写记录已清空。");
        setQuestionText("");
        handler.removeCallbacks(saveQuestionRunnable);
        prefs.edit().remove("question").apply();
        knowledgeText.setText("还没有资料。建议放入：摘要、研究方法、创新点、局限性、关键数据和常见追问。");
        answerText.setText("识别到考官问题后，点“生成回答”。");
        if (answerContextText != null) answerContextText.setText("尚未生成回答");
        setStatus("本机资料和转写已清空 · 接口设置和模型选择保留");
    }
    private void toggleListening() {
        if (listening) {
            stopListening();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_REQUEST);
            setStatus("需要麦克风权限才能收音；转写分享导入不需要此权限");
            return;
        }
        startListening();
    }

    private void toggleSystemAudio() {
        if (systemAudioListening) {
            stopSystemAudio();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            setStatus("系统音频捕获需要 Android 10（API 29）或更高版本 · 可继续使用麦克风");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            waitingForNotificationPermission = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
            setStatus("需要通知权限来显示系统音频前台服务状态");
            return;
        }
        MediaProjectionManager manager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            setStatus("当前设备没有系统音频授权服务 · 可继续使用麦克风");
            return;
        }
        setStatus("请在系统弹窗中允许捕获播放音频 · 这是 Android 的必要授权");
        startActivityForResult(manager.createScreenCaptureIntent(), SYSTEM_AUDIO_REQUEST);
    }

    private void startSystemAudio(int resultCode, Intent data) {
        Intent service = new Intent(this, SystemAudioCaptureService.class)
                .setAction(SystemAudioCaptureService.ACTION_START)
                .putExtra(SystemAudioCaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(SystemAudioCaptureService.EXTRA_RESULT_DATA, data);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
        else startService(service);
        systemAudioListening = true;
        systemAudioButton.setText("停止系统音频");
        setStatus("系统音频授权已提交 · 等待捕获播放流");
    }

    private void stopSystemAudio() {
        stopService(new Intent(this, SystemAudioCaptureService.class));
        systemAudioListening = false;
        if (systemAudioButton != null) systemAudioButton.setText("开启系统音频");
        setStatus("已停止系统音频捕获 · 麦克风路径仍可单独使用");
    }

    private void transcribeSystemAudioChunk(File wavFile) {
        if (wavFile == null || !wavFile.isFile()) return;
        if (!audioChunksInFlight.add(wavFile.getAbsolutePath())) return;
        String endpoint = audioEndpointInput == null ? "" : audioEndpointInput.getText().toString().trim();
        if (endpoint.isEmpty() && endpointInput != null) endpoint = endpointInput.getText().toString().trim();
        if (endpoint.isEmpty()) {
            setStatus("已捕获系统音频片段 · 请填写兼容 OpenAI 音频转写的接口后再回到本页重试");
            audioChunksInFlight.remove(wavFile.getAbsolutePath());
            return;
        }
        final String transcriptionEndpoint = endpoint;
        final String transcriptionKey = apiKeyInput == null ? "" : apiKeyInput.getText().toString().trim();
        final String transcriptionModel = audioModelInput == null ? "whisper-1" : audioModelInput.getText().toString().trim();
        if (!ModelEndpoint.isSafe(transcriptionEndpoint, transcriptionKey, BuildConfig.DEBUG)) {
            setStatus("音频转写接口地址无效，或携带 API Key 时没有使用 HTTPS");
            audioChunksInFlight.remove(wavFile.getAbsolutePath());
            return;
        }
        try {
            audioTranscriptionExecutor.execute(() -> {
            try {
                String transcriptText = requestAudioTranscript(transcriptionEndpoint, transcriptionKey, transcriptionModel, wavFile);
                if (!transcriptText.trim().isEmpty()) {
                    // Playback capture represents the remote/other-app side of
                    // the conversation; keep it separate from the microphone
                    // speaker toggle so it can trigger the question detector.
                    runOnUiThread(() -> commitFinalSpeech("考官", transcriptText));
                }
                wavFile.delete();
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("系统音频已捕获，但转写失败 · 音频片段已保留，检查接口后回到本页重试 · " + safeMessage(e)));
            } finally {
                // Keep failed chunks for an explicit retry after the user fixes
                // the endpoint or network. Successful chunks are removed below.
                audioChunksInFlight.remove(wavFile.getAbsolutePath());
            }
            });
        } catch (RejectedExecutionException ignored) {
            audioChunksInFlight.remove(wavFile.getAbsolutePath());
            wavFile.delete();
        }
    }

    private String requestAudioTranscript(String endpoint, String key, String model, File wavFile) throws Exception {
        String base = endpoint.trim();
        if (base.endsWith("/chat/completions")) base = base.substring(0, base.length() - "/chat/completions".length());
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/audio/transcriptions") ? base : base + "/audio/transcriptions";
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(0); connection.setReadTimeout(0); connection.setDoOutput(true);
        String boundary = "----DefenseAssistant" + System.nanoTime();
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (!key.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + key);
        try (OutputStream output = connection.getOutputStream(); FileInputStream input = new FileInputStream(wavFile)) {
            writeMultipartField(output, boundary, "model", model.isEmpty() ? "whisper-1" : model);
            output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            byte[] buffer = new byte[8192]; int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        int code = connection.getResponseCode();
        InputStream responseStream = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
        if (responseStream == null) throw new IllegalStateException("音频转写接口没有返回内容");
        ByteArrayOutputStream output = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int read;
        while ((read = responseStream.read(buffer)) != -1) output.write(buffer, 0, read);
        String response = new String(output.toByteArray(), StandardCharsets.UTF_8);
        if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + response.substring(0, Math.min(240, response.length())));
        JSONObject json = new JSONObject(response);
        return json.optString("text", "").trim();
    }

    private void writeMultipartField(OutputStream output, String boundary, String name, String value) throws Exception {
        output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private String safeMessage(Exception error) {
        String message = error == null ? "" : error.getMessage();
        return message == null || message.trim().isEmpty() ? "未知错误" : message;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_REQUEST) {
            boolean forAudio = waitingForNotificationPermission;
            boolean forUpdates = requestingUpdateNotificationPermission;
            waitingForNotificationPermission = false;
            requestingUpdateNotificationPermission = false;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED && forAudio) {
                toggleSystemAudio();
            } else if (forAudio) {
                setStatus("未获得通知权限 · 系统音频服务无法可靠显示前台状态");
            }
            return;
        }
        if (requestCode != AUDIO_REQUEST) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening();
        } else {
            setStatus("未获得麦克风权限 · 可继续使用小V转写分享导入");
            Toast.makeText(this, "麦克风权限未开启", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SYSTEM_AUDIO_REQUEST) {
            if (resultCode == RESULT_OK && data != null) startSystemAudio(resultCode, data);
            else setStatus("你取消了系统音频授权 · 可继续使用麦克风");
            return;
        }
        if (requestCode != FILE_REQUEST || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        importDocument(uri);
    }

    private void startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("系统没有可用的语音识别服务 · 请启用语音输入服务，或导入小V转写文本");
            return;
        }
        try {
            boolean english = englishRecognitionToggle != null
                    ? englishRecognitionToggle.isChecked()
                    : prefs.getBoolean("englishRecognition", false);
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(listener);
                recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                        english ? Locale.US.toLanguageTag() : Locale.SIMPLIFIED_CHINESE.toLanguageTag());
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            }
            lastFinalSpeaker = "";
            lastFinalText = "";
            currentPartialText = "";
            currentPartialSpeaker = "";
            currentUtteranceSpeaker = "";
            recognitionSegmentStartedAt = 0L;
            recognizedThisSegment = false;
            partialAnswerInvalidated = false;
            recognitionFailureCount = 0;
            listening = true;
            listeningButton.setText("停止收音");
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            setStatus("正在收音 · " + (english ? "英文" : "普通话") + " · 当前标记为" + activeSpeaker + " · 请保持应用在前台");
            recognizer.startListening(recognizerIntent);
        } catch (Exception e) {
            listening = false;
            listeningButton.setText("开始收音");
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            releaseRecognizer();
            setStatus("无法启动语音识别 · 请检查系统语音服务后重试");
        }
    }

    private void stopListening() {
        boolean committedPartial = false;
        if (!currentPartialText.isEmpty()) {
            String speaker = currentPartialSpeaker.isEmpty()
                    ? (currentUtteranceSpeaker.isEmpty() ? activeSpeaker : currentUtteranceSpeaker)
                    : currentPartialSpeaker;
            committedPartial = commitFinalSpeech(speaker, currentPartialText);
        }
        listening = false;
        handler.removeCallbacks(autoAnswerRunnable);
        pendingExaminerText = "";
        pendingCandidateCanAutoAnswer = false;
        partialAnswerInvalidated = false;
        clearPartial();
        releaseRecognizer();
        listeningButton.setText("开始收音");
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refreshLiveText("");
        setStatus(committedPartial ? "已保留当前识别片段并暂停收音" : "已暂停收音 · 可整理最近问题");
    }

    private void clearPartial() {
        currentPartialText = "";
        currentPartialSpeaker = "";
        currentUtteranceSpeaker = "";
    }

    private void releaseRecognizer() {
        recognitionRestartPending = false;
        handler.removeCallbacks(recognitionRestartRunnable);
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
            }
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
            }
            recognizer = null;
        }
        recognizerIntent = null;
    }

    @SuppressLint("InlinedApi")
    private boolean isRetryableRecognitionError(int error) {
        return error == SpeechRecognizer.ERROR_NO_MATCH
                || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                || error == SpeechRecognizer.ERROR_NETWORK
                || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                || error == SpeechRecognizer.ERROR_SERVER
                || error == SpeechRecognizer.ERROR_CLIENT
                || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                || error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS
                || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED;
    }
    private final RecognitionListener listener = new RecognitionListener() {
        public void onReadyForSpeech(Bundle p) {
            recognitionFailureCount = 0;
            currentUtteranceSpeaker = activeSpeaker;
            recognitionSegmentStartedAt = SystemClock.elapsedRealtime();
            recognizedThisSegment = false;
            partialAnswerInvalidated = false;
        }
        public void onBeginningOfSpeech() {
            if (!listening) return;
            currentUtteranceSpeaker = activeSpeaker;
            handler.removeCallbacks(autoAnswerRunnable);
            invalidateInProgressAnswer("检测到新发言，已取消正在生成的旧回答");
            partialAnswerInvalidated = true;
        }
        public void onRmsChanged(float r) { }
        public void onBufferReceived(byte[] b) { }
        public void onEndOfSpeech() { }
        public void onError(int e) {
            if (!listening) return;
            commitInterruptedPartial();
            if (!isRetryableRecognitionError(e)) {
                listening = false;
                recognitionRestartPending = false;
                handler.removeCallbacks(recognitionRestartRunnable);
                listeningButton.setText("开始收音");
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                setStatus("语音识别已停止（错误 " + e + "）· 检查麦克风/系统语音服务后重试");
                return;
            }
            if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || e == SpeechRecognizer.ERROR_SERVER) {
                setStatus("系统语音识别服务暂时不可用 · 正在尝试恢复");
            }
            boolean quietSegment = (e == SpeechRecognizer.ERROR_NO_MATCH
                    || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    && !recognizedThisSegment
                    && SystemClock.elapsedRealtime() - recognitionSegmentStartedAt
                    < EMPTY_RECOGNITION_RETRY_GRACE_MS;
            long delay = quietSegment
                    ? 350L : nextRecognitionRetryDelay();
            scheduleRecognitionRestart(delay);
        }
        public void onResults(Bundle b) {
            if (!listening) return;
            updateTranscript(b, false);
            scheduleRecognitionRestart(350);
        }
        public void onPartialResults(Bundle b) {
            if (!listening) return;
            if (!partialAnswerInvalidated) {
                handler.removeCallbacks(autoAnswerRunnable);
                invalidateInProgressAnswer("检测到新发言，已取消正在生成的旧回答");
                partialAnswerInvalidated = true;
            }
            updateTranscript(b, true);
        }
        public void onEvent(int t, Bundle p) { }
    };

    private void commitInterruptedPartial() {
        if (currentPartialText.isEmpty()) return;
        String speaker = currentPartialSpeaker.isEmpty()
                ? (currentUtteranceSpeaker.isEmpty() ? activeSpeaker : currentUtteranceSpeaker)
                : currentPartialSpeaker;
        commitFinalSpeech(speaker, currentPartialText);
        handler.removeCallbacks(autoAnswerRunnable);
        pendingCandidateCanAutoAnswer = false;
        clearPartial();
        refreshLiveText("");
    }

    private void updateTranscript(Bundle b, boolean partial) {
        if (!listening) return;
        ArrayList<String> values = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (values == null || values.isEmpty()) return;
        String text = values.get(0).trim();
        if (TextUtils.isEmpty(text)) return;
        recognizedThisSegment = true;
        if (!partial) {
            String speaker = currentPartialSpeaker.isEmpty()
                    ? (currentUtteranceSpeaker.isEmpty() ? activeSpeaker : currentUtteranceSpeaker)
                    : currentPartialSpeaker;
            if (speaker.equals(lastFinalSpeaker) && text.equals(lastFinalText)) {
                clearPartial();
                refreshLiveText("");
                return;
            }
            commitFinalSpeech(speaker, text);
            clearPartial();
            refreshLiveText("");
            return;
        }
        currentPartialText = text;
        currentPartialSpeaker = currentUtteranceSpeaker.isEmpty() ? activeSpeaker : currentUtteranceSpeaker;
        refreshLiveText((partial ? currentPartialSpeaker + "（识别中）：" : currentPartialSpeaker + "：") + text);
    }

    private boolean commitFinalSpeech(String speaker, String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) return false;
        if (speaker.equals(lastFinalSpeaker)
                && (value.equals(lastFinalText)
                || ("考官".equals(speaker)
                && TranscriptParser.questionKey(value).equals(TranscriptParser.questionKey(lastFinalText))))) {
            return false;
        }
        handler.removeCallbacks(autoAnswerRunnable);
        if ("考官".equals(speaker)) {
            invalidateAnswerContext("收到新的考官发言");
        } else {
            invalidateInProgressAnswer("收到你的新回答，已取消正在生成的旧回答");
        }
        partialAnswerInvalidated = true;
        transcript.append(transcript.length() == 0 ? "" : "\n").append(speaker).append("：").append(value);
        lastFinalSpeaker = speaker;
        lastFinalText = value;
        trimTranscriptIfNeeded();
        if ("考官".equals(speaker)) {
            long now = SystemClock.elapsedRealtime();
            boolean previousQuestionComplete = endsQuestion(pendingExaminerText);
            String previous = now - lastExaminerSegmentAt > 4000 || previousQuestionComplete
                    ? "" : pendingExaminerText;
            pendingExaminerText = mergeExaminerSegment(previous, value);
            lastExaminerSegmentAt = now;
            lastQuestion = pendingExaminerText;
            pendingCandidateCanAutoAnswer = looksLikeQuestion(lastQuestion);
            setQuestionText(lastQuestion);
            if (pendingCandidateCanAutoAnswer && autoAnswerToggle != null && autoAnswerToggle.isChecked()) {
                handler.postDelayed(autoAnswerRunnable, 1300);
                setStatus("识别到考官问句 · 等待停顿确认后自动生成");
            } else {
                setStatus("已记录考官发言 · 等待完整问题或手动确认");
            }
        } else {
            pendingExaminerText = "";
            pendingCandidateCanAutoAnswer = false;
            setStatus("已记录你的回答 · 切回“考官提问”继续听题");
        }
        scheduleTranscriptSave();
        return true;
    }

    private void updateStreamUi(AnswerDraft draft, AnswerRequest request) {
        if (activeAnswerRequest != request || request.cancelled
                || !answerEpoch.isCurrent(request.token)) return;
        String text = draft.consumeForUi();
        answerText.setText(text);
        currentAnswerHasContent = !text.trim().isEmpty();
    }

    private boolean looksLikeQuestion(String text) {
        return TranscriptParser.looksLikeQuestion(text);
    }

    private String mergeExaminerSegment(String previous, String next) {
        String before = previous == null ? "" : previous.trim();
        String after = next == null ? "" : next.trim();
        if (before.isEmpty()) return after;
        if (after.isEmpty()) return before;
        if (before.endsWith("？") || before.endsWith("?")) return after;
        if (after.contains(before)) return after;
        if (before.contains(after)) return before;
        int max = Math.min(before.length(), after.length());
        for (int overlap = max; overlap > 0; overlap--) {
            if (before.regionMatches(before.length() - overlap, after, 0, overlap)) {
                return before + after.substring(overlap);
            }
        }
        char last = before.charAt(before.length() - 1);
        char first = after.charAt(0);
        boolean latinBoundary = Character.isLetterOrDigit(last) && last < 128
                && Character.isLetterOrDigit(first) && first < 128;
        String separator = latinBoundary && !before.matches(".*[，,、：:;；]$") ? " " : "";
        return before + separator + after;
    }

    private boolean endsQuestion(String text) {
        String value = text == null ? "" : text.trim();
        return value.endsWith("？") || value.endsWith("?")
                || value.endsWith("。") || value.endsWith("！") || value.endsWith("!");
    }

    private void cancelPendingAnswer(String reason) {
        AnswerRequest request = activeAnswerRequest;
        activeAnswerRequest = null;
        pendingAnswerQuestion = "";
        currentAnswerHasContent = false;
        activeAnswerDraft = null;
        pendingAnswerTask = "answer";
        setStopAnswerVisible(false);
        if (request != null) request.cancel();
        answerEpoch.cancelActive();
        if (generateButton != null) generateButton.setText("生成回答");
        if (generateButton != null) {
            generateButton.setContentDescription("根据当前考官问题生成回答");
        }
    }

    private void invalidateAnswerContext(String reason) {
        boolean hadPendingOrAnswer = activeAnswerRequest != null
                || !pendingAnswerQuestion.isEmpty()
                || !displayedAnswerQuestion.isEmpty();
        displayedAnswerQuestion = "";
        pendingAnswerQuestion = "";
        answerEpoch.invalidate();
        handler.removeCallbacks(autoAnswerRunnable);
        pendingCandidateCanAutoAnswer = false;
        cancelPendingAnswer(reason);
        if (hadPendingOrAnswer) {
            if (answerContextText != null) {
                answerContextText.setText("当前没有有效回答 · " + reason);
            }
            boolean questionStillAvailable = questionInput != null
                    && !questionInput.getText().toString().trim().isEmpty();
            answerText.setText(reason + "，上一条回答已作废。"
                    + (questionStillAvailable ? "问题框已保留，核对后重新生成。" : "请确认新的考官问题。"));
            setStatus(reason + " · 旧回答已作废" + (questionStillAvailable ? " · 问题保留" : ""));
        }
    }

    /**
     * New speech must stop work that would otherwise overwrite the screen, but
     * it must not erase a completed answer while the student starts speaking it.
     */
    private void invalidateInProgressAnswer(String reason) {
        boolean hadPending = activeAnswerRequest != null
                || !pendingAnswerQuestion.isEmpty()
                || answerEpoch.hasActive();
        answerEpoch.invalidate();
        handler.removeCallbacks(autoAnswerRunnable);
        pendingCandidateCanAutoAnswer = false;
        if (!hadPending) return;
        displayedAnswerQuestion = "";
        cancelPendingAnswer(reason);
        if (answerContextText != null) {
            answerContextText.setText("当前没有有效回答 · " + reason);
        }
        boolean questionStillAvailable = questionInput != null
                && !questionInput.getText().toString().trim().isEmpty();
        answerText.setText(reason + "。"
                + (questionStillAvailable ? "问题框已保留，核对后可重新生成。" : "请确认新的考官问题。"));
        setStatus(reason + (questionStillAvailable ? " · 问题保留" : ""));
    }

    private void generateAnswer() {
        generateAnswer(false, "answer");
    }

    private void generateAnswer(boolean automatic) {
        generateAnswer(automatic, "answer");
    }

    private void generateTaskAnswer(String task) {
        if (isAnswerInProgress()) {
            stopAnswerAndExplain();
            return;
        }
        boolean summary = "summary".equals(task);
        if (!summary && (questionInput == null || questionInput.getText().toString().trim().isEmpty())) {
            Toast.makeText(this, "先识别或填写当前考官问题，再生成总结或追问", Toast.LENGTH_SHORT).show();
            return;
        }
        if (summary && questionInput != null && questionInput.getText().toString().trim().isEmpty()) {
            setQuestionText("当前答辩对话");
        }
        generateAnswer(false, task);
    }

    private void generateAnswer(boolean automatic, String task) {
        String question = questionInput == null ? lastQuestion.trim() : questionInput.getText().toString().trim();
        lastQuestion = question;
        if (TextUtils.isEmpty(question)) {
            Toast.makeText(this, "先切到“考官提问”并让系统识别到问题，或手动填写当前问题", Toast.LENGTH_SHORT).show();
            return;
        }
        String endpoint = endpointInput.getText().toString().trim();
        String model = modelInput.getText().toString().trim();
        String key = apiKeyInput.getText().toString().trim();
        boolean stream = streamingToggle != null && streamingToggle.isChecked();
        if (!ModelEndpoint.isSafe(endpoint, key, BuildConfig.DEBUG)) {
            Toast.makeText(this, "接口地址无效，或没有使用 HTTPS。正式版只允许 HTTPS；原有回答请求未中断。", Toast.LENGTH_LONG).show();
            return;
        }
        if (!endpoint.isEmpty()) {
            String normalizedEndpoint = ModelEndpoint.completionsUrl(endpoint);
            if (!ModelEndpoint.isSafe(normalizedEndpoint, key, BuildConfig.DEBUG)) {
                Toast.makeText(this, "接口地址格式无效，请检查地址后重试", Toast.LENGTH_LONG).show();
                return;
            }
        }
        String transcriptSnapshot = transcript.toString();
        String knowledgeSnapshot = knowledge;
        String answerTask = task == null ? "answer" : task;
        if (endpoint.isEmpty()) {
            if (automatic) lastAutoAnsweredQuestionKey = TranscriptParser.questionKey(question);
            startLocalOutline(question, transcriptSnapshot, knowledgeSnapshot, false, answerTask);
            return;
        }

        if (automatic) lastAutoAnsweredQuestionKey = TranscriptParser.questionKey(question);
        cancelPendingAnswer("已取消上一条回答请求");
        // Starting a new answer supersedes every older local or streamed job,
        // even when the question text is unchanged.
        AnswerEpoch.Token requestToken = answerEpoch.begin();
        prefs.edit().putString("endpoint", endpoint).putString("model", model).remove("apiKey").apply();

        AnswerRequest request = new AnswerRequest(requestToken);
        activeAnswerRequest = request;
        pendingAnswerQuestion = question;
        pendingAnswerTask = answerTask;
        displayedAnswerQuestion = "";
        setStopAnswerVisible(true);
        AnswerDraft streamedText = new AnswerDraft();
        activeAnswerDraft = streamedText;
        generateButton.setText("停止回答");
        generateButton.setContentDescription("停止当前回答请求");
        answerText.setText(stream ? "正在连接模型…" : "正在结合课题资料和最近对话整理建议…");
        setAnswerQuestionContext(question, true);
        setStatus(stream ? "正在生成回答 · 流式内容只属于当前问题" : "正在生成回答建议 · 新问题会使当前回答作废");
        scrollToAnswer();
        new Thread(() -> {
            String result;
            boolean failed = false;
            boolean usedLocalFallback = false;
            try {
                result = requestAnswer(endpoint, model, key, question, transcriptSnapshot, knowledgeSnapshot, answerTask, stream, request, chunk -> {
                    boolean scheduleUpdate = streamedText.append(chunk);
                    if (scheduleUpdate) {
                        handler.postDelayed(() -> updateStreamUi(
                                streamedText, request), MAX_STREAM_UI_REFRESH_MS);
                    }
                });
            } catch (Exception e) {
                if (request.cancelled) return;
                failed = true;
                String partial = streamedText.snapshot();
                if (partial.isEmpty()) {
                    String error = e.getMessage() == null ? "连接中断" : e.getMessage();
                    if (error.length() > 220) error = error.substring(0, 220) + "…";
                    result = "模型暂不可用：" + error
                            + "\n\n已自动切换到本地资料提纲：\n\n"
                            + buildLocalOutline(question, transcriptSnapshot, knowledgeSnapshot, answerTask);
                    usedLocalFallback = true;
                } else {
                    result = partial + "\n\n（连接中断，以上为已收到的部分内容；建议核对后重新生成）";
                }
            }
            final String output = result;
            final boolean requestFailed = failed;
            final boolean localFallback = usedLocalFallback;
            runOnUiThread(() -> {
                if (activeAnswerRequest != request || request.cancelled
                        || !answerEpoch.isCurrent(requestToken)) return;
                answerEpoch.complete(requestToken);
                activeAnswerRequest = null;
                activeAnswerDraft = null;
                pendingAnswerQuestion = "";
                currentAnswerHasContent = !output.trim().isEmpty();
                setStopAnswerVisible(false);
                generateButton.setText("生成回答");
                generateButton.setContentDescription("根据当前考官问题生成回答");
                streamedText.finishUiRefreshes();
                answerText.setText(output);
                if (!output.trim().isEmpty()) {
                    displayedAnswerQuestion = question;
                    setAnswerQuestionContext(question, false);
                } else if (answerContextText != null) {
                    answerContextText.setText("当前没有有效回答 · 模型返回为空");
                }
                setStatus(localFallback
                        ? "模型暂不可用 · 已自动生成本地资料提纲"
                        : requestFailed
                        ? "流式连接中断 · 已保留收到的部分内容"
                        : "回答建议已生成 · 请核对资料并用自己的话作答");
                scrollToAnswer();
            });
        }, "answer-request").start();
    }

    private void handleAnswerButton() {
        if (isAnswerInProgress()) {
            stopAnswerAndExplain();
            return;
        }
        generateAnswer();
    }

    private boolean isAnswerInProgress() {
        return activeAnswerRequest != null || !pendingAnswerQuestion.isEmpty();
    }

    private void stopAnswerAndExplain() {
        String partial = answerText == null ? "" : answerText.getText().toString().trim();
        AnswerDraft draft = activeAnswerDraft;
        String streamed = draft == null ? "" : draft.snapshot().trim();
        String stoppedQuestion = !pendingAnswerQuestion.isEmpty()
                ? pendingAnswerQuestion : displayedAnswerQuestion;
        boolean bufferedContent = !streamed.isEmpty();
        if (bufferedContent) partial = streamed;
        boolean keepPartial = currentAnswerHasContent && !partial.isEmpty() || bufferedContent;
        cancelPendingAnswer("用户已停止回答");
        displayedAnswerQuestion = keepPartial ? stoppedQuestion : "";
        answerText.setText(!keepPartial
                ? "已停止当前回答请求。核对考官问题后可重新生成。"
                : partial + "\n\n（回答已由你停止，以上为已收到的内容）");
        if (answerContextText != null) {
            if (keepPartial && !stoppedQuestion.isEmpty()) {
                setAnswerQuestionContext(stoppedQuestion, false);
            } else {
                answerContextText.setText("当前没有有效回答 · 已停止");
            }
        }
        setStatus("已停止当前回答 · 可核对问题后重新生成");
    }

    private void generateLocalAnswer() {
        if (!"考官".equals(activeSpeaker)) {
            Toast.makeText(this, "先切回“考官提问”再生成回答", Toast.LENGTH_SHORT).show();
            return;
        }
        String question = questionInput == null ? lastQuestion.trim() : questionInput.getText().toString().trim();
        if (TextUtils.isEmpty(question)) {
            Toast.makeText(this, "先生成或填写当前考官问题", Toast.LENGTH_SHORT).show();
            return;
        }
        startLocalOutline(question, transcript.toString(), knowledge, true, "answer");
    }

    private void startLocalOutline(String question, String transcriptSnapshot, String knowledgeSnapshot,
                                   boolean emergencyMode) {
        startLocalOutline(question, transcriptSnapshot, knowledgeSnapshot, emergencyMode, "answer");
    }

    private void startLocalOutline(String question, String transcriptSnapshot, String knowledgeSnapshot,
                                   boolean emergencyMode, String task) {
        cancelPendingAnswer("已取消上一条回答请求");
        AnswerEpoch.Token token = answerEpoch.begin();
        final String requestedTask = task == null ? "answer" : task;
        pendingAnswerQuestion = question;
        pendingAnswerTask = requestedTask;
        displayedAnswerQuestion = "";
        setStopAnswerVisible(true);
        generateButton.setText("停止回答");
        generateButton.setContentDescription("停止当前本地回答");
        answerText.setText("正在检索课题资料并整理本地回答提纲…");
        setAnswerQuestionContext(question, true);
        setStatus("正在本地检索全文 · 不发送资料到云端");
        scrollToAnswer();
        new Thread(() -> {
            String outline = buildLocalOutline(question, transcriptSnapshot, knowledgeSnapshot, requestedTask);
            runOnUiThread(() -> {
                if (!answerEpoch.isCurrent(token)
                        || !question.equals(pendingAnswerQuestion)) return;
                answerEpoch.complete(token);
                pendingAnswerQuestion = "";
                displayedAnswerQuestion = question;
                currentAnswerHasContent = !outline.trim().isEmpty();
                setStopAnswerVisible(false);
                answerText.setText(outline);
                setAnswerQuestionContext(question, false);
                generateButton.setText("生成回答");
                generateButton.setContentDescription("根据当前考官问题生成回答");
                setStatus(emergencyMode
                        ? "已生成本地应急提纲 · 请用自己的话作答"
                        : "已生成本地回答提纲 · 请用自己的话作答");
                scrollToAnswer();
            });
        }, "local-outline").start();
    }

    private void setAnswerQuestionContext(String question, boolean inProgress) {
        if (answerContextText == null) return;
        String value = question == null ? "" : question.trim().replace('\n', ' ');
        if (value.length() > 180) value = value.substring(0, 180) + "…";
        String source = knowledgeName.isEmpty() ? "" : " · 资料：" + knowledgeName;
        answerContextText.setText((inProgress ? "正在回答：" : "本条回答对应：") + value + source);
    }

    private String requestAnswer(String endpoint, String model, String key, String question, String transcriptSnapshot, String knowledgeSnapshot, String task, boolean streaming, AnswerRequest request, AnswerChunkListener chunkListener) throws Exception {
        String url = ModelEndpoint.completionsUrl(endpoint);
        if (url == null) throw new IllegalArgumentException("接口地址格式无效");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (!request.attach(c)) throw new InterruptedException("请求已取消");
        try {
            // Deliberately wait indefinitely: a slow model connection should
            // not be treated as a failed answer after an arbitrary 30-second cutoff.
            c.setRequestMethod("POST"); c.setConnectTimeout(0); c.setReadTimeout(0); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", streaming ? "text/event-stream, application/json" : "application/json");
            c.setRequestProperty("User-Agent", "DefenseAssistant/" + BuildConfig.VERSION_NAME);
            if (!key.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + key);
            JSONObject body = new JSONObject();
            body.put("model", model.isEmpty() ? "gpt-4o-mini" : model); body.put("temperature", 0.3); body.put("stream", streaming);
            JSONArray messages = new JSONArray();
            JSONObject systemMessage = new JSONObject();
            systemMessage.put("role", "system");
            systemMessage.put("content", "你是答辩演练助手，不代替学生作出未经核实的事实陈述。资料是项目事实的首要来源，转写只作上下文；资料不足时明确说未提供，绝不编造。回答必须简洁、适合直接口述，并在使用资料时保留 [S1]、[S2] 等来源标记。当前任务：" + taskInstruction(task));
            messages.put(systemMessage);
            String recent = transcriptSnapshot;
            if (recent.length() > 5000) recent = recent.substring(recent.length() - 5000);
            String retrievalQuery = buildRetrievalQuery(question, transcriptSnapshot);
            String docs = TextEvidence.buildCitedContext(retrievalQuery, knowledgeSnapshot, 12000);
            String earlierDialogue = findEarlierConversationEvidence(question, transcriptSnapshot);
            JSONObject userMessage = new JSONObject();
            userMessage.put("role", "user");
            userMessage.put("content", "课题资料（优先事实来源；可能不完整）：\n"
                    + (docs.isEmpty() ? "（未导入）" : docs)
                    + "\n\n最近对话（可能包含识别错误；仅作上下文，不等于已核实事实）：\n"
                    + (recent.isEmpty() ? "（无）" : recent)
                    + (earlierDialogue.isEmpty() ? "" : "\n\n较早且可能相关的对话（同样需要核对）：\n" + earlierDialogue)
                    + "\n\n当前考官问题/任务输入：\n" + question + "\n\n请严格执行当前任务：" + taskInstruction(task));
            messages.put(userMessage); body.put("messages", messages);
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            if (request.cancelled) throw new InterruptedException("请求已取消");
            try (OutputStream outputStream = c.getOutputStream()) { outputStream.write(bytes); }
            int code = c.getResponseCode();
            if (request.cancelled) throw new InterruptedException("请求已取消");
            InputStream responseStream = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            if (responseStream == null) throw new IllegalStateException("接口没有返回响应内容");
            if (streaming) {
                String contentType = c.getContentType();
                if (contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                    ByteArrayOutputStream fallback = new ByteArrayOutputStream();
                    byte[] fallbackBuffer = new byte[4096];
                    int fallbackRead;
                    while ((fallbackRead = responseStream.read(fallbackBuffer)) != -1) {
                        if (request.cancelled) throw new InterruptedException("请求已取消");
                        fallback.write(fallbackBuffer, 0, fallbackRead);
                    }
                    String response = new String(fallback.toByteArray(), StandardCharsets.UTF_8);
                    if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + response.substring(0, Math.min(300, response.length())));
                    JSONObject json = new JSONObject(response);
                    String content = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim();
                    return requireAnswerContent(content);
                }
                StringBuilder answer = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(responseStream, StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder errorBody = new StringBuilder();
                    while ((line = reader.readLine()) != null) {
                        if (request.cancelled) throw new InterruptedException("请求已取消");
                        if (code < 200 || code >= 300) {
                            if (errorBody.length() < 1200) errorBody.append(line).append('\n');
                            continue;
                        }
                        if (!line.startsWith("data:")) continue;
                        String data = line.substring(5).trim();
                        if ("[DONE]".equals(data)) break;
                        if (data.isEmpty()) continue;
                        JSONObject event = new JSONObject(data);
                        JSONArray choices = event.optJSONArray("choices");
                        if (choices == null || choices.length() == 0) continue;
                        JSONObject delta = choices.optJSONObject(0).optJSONObject("delta");
                        if (delta == null) continue;
                        String chunk = delta.optString("content", "");
                        if (chunk.isEmpty()) continue;
                        answer.append(chunk);
                        chunkListener.onChunk(chunk);
                    }
                    if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + errorBody.toString().trim());
                }
                if (request.cancelled) throw new InterruptedException("请求已取消");
                if (answer.length() == 0) throw new IllegalStateException("流式接口没有返回可显示的回答内容");
                return answer.toString().trim();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int n;
            while ((n = responseStream.read(buffer)) != -1) {
                if (request.cancelled) throw new InterruptedException("请求已取消");
                out.write(buffer, 0, n);
            }
            String response = new String(out.toByteArray(), StandardCharsets.UTF_8);
            if (request.cancelled) throw new InterruptedException("请求已取消");
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + response.substring(0, Math.min(300, response.length())));
            JSONObject json = new JSONObject(response);
            String content = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content").trim();
            return requireAnswerContent(content);
        } finally { c.disconnect(); }
    }

    private String requireAnswerContent(String content) {
        String value = content == null ? "" : content.trim();
        if (value.isEmpty()) throw new IllegalStateException("接口返回了空回答");
        return value;
    }

    private String buildRetrievalQuery(String question, String transcriptSnapshot) {
        String current = question == null ? "" : question.trim();
        boolean needsConversationContext = current.length() < 16;
        for (String cue : new String[]{
                "这个", "那个", "上述", "刚才", "前面", "之前", "该方法", "这种方法",
                "这种", "这一点", "这些", "那些", "它", "其"
        }) {
            if (current.contains(cue)) {
                needsConversationContext = true;
                break;
            }
        }
        if (!needsConversationContext || transcriptSnapshot == null || transcriptSnapshot.isEmpty()) {
            return current;
        }
        String recent = transcriptSnapshot;
        if (recent.length() > 900) recent = recent.substring(recent.length() - 900);
        return recent + "\n当前追问：" + current;
    }

    private String findEarlierConversationEvidence(String question, String transcriptSnapshot) {
        if (transcriptSnapshot == null || transcriptSnapshot.length() <= 5000) return "";
        String older = transcriptSnapshot.substring(0, transcriptSnapshot.length() - 5000);
        ArrayList<String> matches = new ArrayList<>(
                TextEvidence.findRelevantChunks(
                        buildRetrievalQuery(question, transcriptSnapshot), older, 2));
        StringBuilder evidence = new StringBuilder();
        for (String match : matches) {
            if (evidence.length() > 0) evidence.append("\n");
            evidence.append("• ").append(match);
        }
        return evidence.toString();
    }

    private String buildLocalOutline(String question, String transcriptSnapshot, String source) {
        return buildLocalOutline(question, transcriptSnapshot, source, "answer");
    }

    private String buildLocalOutline(String question, String transcriptSnapshot, String source, String task) {
        if ("summary".equals(task)) return buildSummaryOutline(transcriptSnapshot, source);
        if ("followup".equals(task)) return buildFollowUpOutline(question, transcriptSnapshot, source);
        String retrievalQuery = buildRetrievalQuery(question, transcriptSnapshot);
        ArrayList<String> matches = new ArrayList<>(
                TextEvidence.findRelevantChunks(retrievalQuery, source, 3));
        StringBuilder b = new StringBuilder();
        b.append("问题：").append(question).append("\n\n");
        b.append("可直接组织成这样：\n");
        if (!matches.isEmpty()) {
            b.append("结论：先用一句话回答“").append(question).append("”。\n");
            b.append("依据：从下面的课题原文中挑选与你实际工作一致的内容说明：\n");
            for (int i = 0; i < matches.size(); i++) {
                b.append("[S").append(i + 1).append("] ").append(matches.get(i)).append("\n");
            }
            b.append("边界：如果老师继续追问数据、条件或局限性，只回答资料中能核对的部分，并说明还需如何验证。\n");
        } else {
            b.append("1 先给结论：用一句话直接回答问题。\n");
            b.append("2 再讲依据：说明采用的方法、关键数据或项目事实。\n");
            b.append("3 最后讲边界：补充局限性，以及下一步如何验证或改进。\n");
            if (source.isEmpty()) b.append("\n尚未导入课题资料。导入摘要、方法、创新点、局限性和关键数据后，回答会更贴合你的课题。\n");
            else b.append("\n没有找到与问题有明显关键词关联的原文，请从资料中手动核对依据。\n");
        }
        b.append("\n提示：这是练习提纲，不是逐字稿；答辩时请只使用你真正做过、能解释清楚的内容。");
        return b.toString();
    }

    private String taskInstruction(String task) {
        if ("summary".equals(task)) return "总结当前答辩对话，列出已确认结论、仍待核对事项和老师关注点；引用资料来源。";
        if ("followup".equals(task)) return "生成 3 个最值得继续追问的问题，并说明每个问题想验证什么；不要虚构项目事实。";
        return "回答当前考官问题：先给直接结论，再给资料依据和局限，适合学生用自己的话口述。";
    }

    private String buildSummaryOutline(String transcriptSnapshot, String source) {
        String recent = transcriptSnapshot == null ? "" : transcriptSnapshot.trim();
        if (recent.length() > 7000) recent = recent.substring(recent.length() - 7000);
        String docs = TextEvidence.buildCitedContext("研究结论 创新点 局限性", source, 2600);
        return "对话总结：\n" + (recent.isEmpty() ? "暂无转写记录。" : recent)
                + "\n\n资料依据：\n" + (docs.isEmpty() ? "暂无可引用资料。" : docs)
                + "\n\n待核对：请确认转写中的数据、结论和个人经历均与你实际工作一致。";
    }

    private String buildFollowUpOutline(String question, String transcriptSnapshot, String source) {
        ArrayList<String> matches = new ArrayList<>(TextEvidence.findRelevantChunks(
                buildRetrievalQuery(question, transcriptSnapshot), source, 2));
        StringBuilder b = new StringBuilder("建议追问：\n");
        b.append("1. 这个结论在什么数据或实验条件下仍然成立？\n");
        b.append("2. 与现有方法相比，最需要进一步验证的差异是什么？\n");
        b.append("3. 如果扩大样本或换设备，结果可能受到哪些影响？\n\n");
        if (!matches.isEmpty()) {
            b.append("可结合的资料片段：\n");
            for (int i = 0; i < matches.size(); i++) {
                b.append("[S").append(i + 1).append("] ").append(matches.get(i)).append("\n");
            }
        }
        b.append("\n这些是演练用追问方向，请根据真实资料调整。");
        return b.toString();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(autoAnswerRunnable);
        if (activeAnswerRequest != null || !pendingAnswerQuestion.isEmpty() || answerEpoch.hasActive()) {
            invalidateAnswerContext("应用暂时离开前台，已取消回答请求");
        }
        if (listening) stopListening();
        saveTranscriptNow();
        saveQuestionNow();
        super.onPause();
    }

    @Override protected void onDestroy() {
        importGeneration++;
        if (systemAudioListening) stopSystemAudio();
        try { unregisterReceiver(systemAudioReceiver); } catch (Exception ignored) { }
        saveTranscriptNow();
        saveQuestionNow();
        AnswerRequest request = activeAnswerRequest;
        activeAnswerRequest = null;
        if (request != null) request.cancel();
        answerEpoch.invalidate();
        storageExecutor.shutdown();
        audioTranscriptionExecutor.shutdownNow();
        listening = false;
        handler.removeCallbacksAndMessages(null);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        releaseRecognizer();
        super.onDestroy();
    }
}
