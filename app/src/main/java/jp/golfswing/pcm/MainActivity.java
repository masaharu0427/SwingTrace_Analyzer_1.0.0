package jp.golfswing.pcm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.VideoView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import static jp.golfswing.pcm.Drawing.Mark;
import static jp.golfswing.pcm.Drawing.Style;
import static jp.golfswing.pcm.Drawing.Tool;
import static jp.golfswing.pcm.GuideEdits.Guide;
import static jp.golfswing.pcm.GuideEdits.Handle;
import static jp.golfswing.pcm.GuideEdits.Shape;
import static jp.golfswing.pcm.SwingMath.Point;

public final class MainActivity extends Activity {
    private static final int PICK = 10, CAPTURE = 11;
    private static final int BG = 0xff101c21, CARD = 0xff192b30, TEXT = 0xfff0f6f7;
    private static final int MUTED = 0xffa9c1c4, MINT = 0xff67e8bd, DEEP = 0xff10251f;
    private static final int[] PALETTE = {Color.WHITE, 0xff0fde32, 0xffffeb00, 0xff1bc4d4, 0xffff9500, 0xffff6575};
    private static final String[] COLOR_NAMES = {"白", "緑", "黄", "水色", "オレンジ", "赤"};
    private static final String[] CODES = {"P1", "P2", "P3", "P4", "P5", "P6", "P7", "P8", "P9", "P10"};

    private final ExecutorService operations = Executors.newSingleThreadExecutor();
    private final ExecutorService framesWorker = Executors.newSingleThreadExecutor();
    private final LruCache<Long, Bitmap> previewCache = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(Long time, Bitmap frame) { return frame.getAllocationByteCount(); }
    };
    private final Point[] rod = new Point[2];
    private final Point[] rodDraft = new Point[2];
    private String confirmedRodLength;
    private String rodTapNotice;
    private final ArrayList<Mark> drawings = new ArrayList<>();
    private final ArrayDeque<Runnable> drawingHistory = new ArrayDeque<>();
    private final ArrayList<Point> anglePoints = new ArrayList<>(3);
    private Style angleStyle;
    private Tool drawingTool = Tool.MOVE;
    private int inkColor = Color.YELLOW, inkWidth = 3, sharedDrawingPhases;
    private boolean inkDashed, inkAngle = true, inkThisPhase = true, drawingOpen;
    private LinearLayout drawingPanel;
    private Button drawingToggle, undoDrawing, inkWidthButton, inkDashButton, inkAngleButton, inkPhaseButton, sharedPhaseButton;
    private ImageButton inkColorButton;
    private TextView drawingHint;
    private final Button[] toolButtons = new Button[Tool.values().length];
    private final GuideEdits.Offset[] guideOffsets = new GuideEdits.Offset[Guide.values().length];
    private Guide editingGuide;
    private final int[] colors = Overlay.DEFAULT_COLORS.clone();
    private final boolean[] frontLines = {true, true, true, true, false, true, true, false, false, false, false};
    private final boolean[] rearLines = {true, true, true, false, true, true, false, false, true, true, true};
    private boolean[] lines = rearLines;
    private final int[] thicknesses = {3, 3, 3, 3, 3, 3, 3, 3, 3, 2, 2};
    private final String[] notes = new String[10];
    private final Point[] noteOffsets = new Point[10];
    private Uri pendingCapture;
    private Clip clip;
    private Clip.Analysis analysis;
    private int[] phases;
    private int selectedPhase, profile, targetDirection = 1;
    private final int[] noteColors = new int[10], noteSizes = new int[10];
    private int operationSerial, frameSerial;
    private long previewUs;
    private boolean front = false, leftHanded, angles = true, showNumbers = true, calibrating, showingTrim, busy;
    private Future<?> operation, frameLoad;
    private FrameLayout appScreen;
    private VideoReview videoReview;
    private boolean previewOriginalResolution;
    private final double[] previewHoldSeconds = {2, 0, 0, 2, 0, 0, 2, 0, 0, 0};

    private LinearLayout content, trimCard, review, phasePicker, timingCard, guidePanel, guideActions, zoomControls;
    private ScrollView editorScroll;
    private LinearLayout rodActions;
    private Button confirmRodEnds;
    private TextView status, phaseTitle, positionText, calibrationText, metrics, summary, timingDetails, exportStatus;
    private TextView activeLocalStatus, guideHint, frameStatus, rodTapStatus;
    private Button chooseGuide, previousFrame, nextFrame;
    private Spinner shootingDirection;
    private EditText start, end, rodLength;
    private Button pick, capture, play, analyze, cancel, calibrationButton, confirmLengthButton, exportStill, exportVideo, trimToggle;
    private SeekBar trimSeek, position;
    private ProgressBar progress;
    private Preview preview;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) pendingCapture = state.getParcelable("capture");
        resetNotes();
        build();
        shootingDirection.setSelection(1);
        Uri incoming = getIntent().getData();
        if (incoming != null) {
            if (getIntent().getBooleanExtra("combined", false) && !jp.golfswing.swingtrace.TraceBridge.available(incoming)) {
                new android.app.AlertDialog.Builder(this).setMessage("軌道データが失われました。戻ってSwingTraceから再度開いてください。")
                    .setPositiveButton("戻る", (d,w) -> finish()).setCancelable(false).show();
            } else openClip(incoming, null);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelable("capture", pendingCapture);
    }

    @Override protected void onPause() {
        if (videoReview != null) videoReview.pause();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (videoReview == null) super.onBackPressed();
        else if (videoReview.fullscreen) videoReview.setFullscreen(false);
        else closeVideoReview();
    }

    @Override protected void onDestroy() {
        ++operationSerial;
        operations.shutdownNow();
        if (videoReview != null) videoReview.release();
        framesWorker.shutdownNow();
        previewCache.evictAll();
        super.onDestroy();
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        editorScroll = scroll;
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        content = column();
        content.setPadding(dp(16), dp(16), dp(16), dp(28));
        scroll.addView(content);
        appScreen = new FrameLayout(this);
        appScreen.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(appScreen);

        TextView title = label("ゴルフスイング分析", 26, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(title);
        content.addView(button("SwingTraceへ戻る", false, () -> { if (!busy) finish(); }), spaced());
        content.addView(label("ラインの手動調整・動画での連続表示", 14, MINT), spaced());
        LinearLayout entry = row();
        pick = button("動画を選ぶ", true, this::pickVideo);
        capture = button("カメラで撮る", false, this::captureVideo);
        fill(entry, pick); fill(entry, capture);
        content.addView(entry, spaced());

        status = label("全身が映った正面または後方の動画を選んでください。", 14, MUTED);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status, spaced());

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        content.addView(progress, spaced());
        cancel = button("中止", false, this::cancelOperation);
        cancel.setVisibility(View.GONE);
        content.addView(cancel, spaced());

        shootingDirection = spinner(new String[]{"撮影方向　正面", "撮影方向　後方"}, 1, i -> {
            front = i == 0;
            lines = front ? frontLines : rearLines;
            if (editingGuide != null && !editingGuide.supports(front)) editingGuide = null;
            refreshLabels();
        });
        shootingDirection.setContentDescription("撮影方向");
        shootingDirection.setVisibility(View.GONE);
        content.addView(shootingDirection, spaced());

        trimToggle = button("取り込み・解析範囲", false, () -> {
            if (editingGuide != null) finishGuideEdit();
            closeDrawing();
            boolean expand = trimCard.getVisibility() != View.VISIBLE;
            trimCard.setVisibility(expand ? View.VISIBLE : View.GONE);
            showingTrim = expand;
            loadFrame();
        });
        trimToggle.setVisibility(View.GONE);
        content.addView(trimToggle, spaced());
        trimCard = card();
        trimCard.setVisibility(View.GONE);
        content.addView(trimCard, spaced());
        summary = label("", 15, MUTED);
        trimCard.addView(summary);
        LinearLayout range = row();
        LinearLayout startGroup = column(), endGroup = column();
        startGroup.addView(label("開始（秒）", 13, MUTED));
        endGroup.addView(label("終了（秒）", 13, MUTED));
        start = number(); end = number();
        startGroup.addView(start); endGroup.addView(end);
        fill(range, startGroup); fill(range, endGroup);
        trimCard.addView(range, spaced());
        LinearLayout chooseRange = row();
        fill(chooseRange, button("表示コマを開始に", false, () -> start.setText(seconds(previewUs))));
        fill(chooseRange, button("表示コマを終了に", false, () -> end.setText(seconds(previewUs))));
        trimCard.addView(chooseRange);
        trimSeek = new SeekBar(this);
        trimSeek.setContentDescription("動画内の再生位置");
        trimSeek.setOnSeekBarChangeListener(listener(value -> {
            previewUs = value * 1000L;
            showingTrim = true;
            calibrating = false;
            loadFrame();
        }));
        trimCard.addView(trimSeek, spaced());
        trimCard.addView(spinner(new String[]{"右打ち", "左打ち"}, 0, i -> {
            leftHanded = i == 1;
            if (analysis != null) status.setText("打ち方の変更は次の解析から反映されます。");
        }), spaced());
        trimCard.addView(spinner(new String[]{"目標方向（画面上） 右", "目標方向（画面上） 左"}, 0,
                i -> { targetDirection = i == 0 ? 1 : -1; refreshLabels(); }), spaced());
        LinearLayout run = row();
        play = button("元動画を再生", false, this::playOriginal);
        analyze = button("この範囲を解析", true, () -> openReview(true));
        fill(run, play); fill(run, analyze);
        trimCard.addView(run, spaced());
        trimCard.addView(button("骨格解析なしで描画", false, () -> openReview(false)));

        timingCard = card();
        timingCard.setVisibility(View.GONE);
        TextView timingTitle = label("解析時間の内訳", 18, TEXT);
        timingTitle.setTypeface(Typeface.DEFAULT_BOLD);
        timingCard.addView(timingTitle, spaced());
        timingDetails = label("", 15, TEXT);
        timingDetails.setTextIsSelectable(true);
        timingCard.addView(timingDetails, spaced());
        timingCard.addView(button("計測結果をコピー", false, this::copyTiming));
        content.addView(timingCard, spaced());

        preview = new Preview();
        preview.setVisibility(View.GONE);
        content.addView(preview, new LinearLayout.LayoutParams(-1, dp(410)));
        rodTapStatus = label("", 14, MINT);
        rodTapStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        rodTapStatus.setVisibility(View.GONE);
        content.addView(rodTapStatus, spaced());
        rodActions = row();
        fill(rodActions, button("選び直す", false, () -> {
            Arrays.fill(rodDraft, null);
            rodTapNotice = null;
            refreshCalibrationPrompt();
            preview.invalidate();
        }));
        confirmRodEnds = button("両端を確定", true, this::confirmRodEndpoints);
        fill(rodActions, confirmRodEnds);
        rodActions.setVisibility(View.GONE);
        content.addView(rodActions, spaced());
        zoomControls = row();
        zoomControls.setVisibility(View.GONE);
        fill(zoomControls, label("2本指で拡大・縮小", 13, MUTED));
        zoomControls.addView(button("全体表示に戻す", false, preview::resetZoom));
        content.addView(zoomControls, spaced());
        review = column();
        review.setVisibility(View.GONE);
        content.addView(review, spaced());

        phasePicker = column();
        for (int first = 0; first < 10; first += 5) {
            LinearLayout phasesRow = row();
            for (int i = first; i < first + 5; i++) {
                int phase = i;
                Button phaseButton = button(CODES[phase], phase == 0, () -> selectPhase(phase));
                phaseButton.setPadding(0, 0, 0, 0);
                fill(phasesRow, phaseButton);
            }
            phasePicker.addView(phasesRow);
        }
        phasePicker.setVisibility(View.GONE);
        content.addView(phasePicker, content.indexOfChild(preview), spaced());

        guidePanel = column();
        guidePanel.setVisibility(View.GONE);
        chooseGuide = button("ライン・円を調整", false, this::chooseGuide);
        LinearLayout editorModes = row();
        fill(editorModes, chooseGuide);
        drawingToggle = button("描画ツール", false, this::toggleDrawing);
        fill(editorModes, drawingToggle);
        guidePanel.addView(editorModes);
        guideHint = label("", 13, MUTED);
        guideHint.setVisibility(View.GONE);
        guidePanel.addView(guideHint);
        guideActions = row();
        fill(guideActions, button("選んだ線・円をリセット", false, this::resetGuide));
        fill(guideActions, button("調整を終了", false, this::finishGuideEdit));
        guideActions.setVisibility(View.GONE);
        guidePanel.addView(guideActions);
        buildDrawingPanel();
        content.addView(guidePanel, content.indexOfChild(preview), spaced());

        phaseTitle = label("", 20, TEXT);
        phaseTitle.setTypeface(Typeface.DEFAULT_BOLD);
        review.addView(phaseTitle, spaced());
        positionText = label("", 14, MUTED);
        review.addView(positionText);
        position = new SeekBar(this);
        position.setContentDescription("選択中のポジションのコマ");
        position.setOnSeekBarChangeListener(listener(this::moveFrame));
        review.addView(position);
        LinearLayout fine = row();
        previousFrame = button("‹ 前のコマ", false, () -> moveFrame(phases[selectedPhase] - 1));
        nextFrame = button("次のコマ ›", false, () -> moveFrame(phases[selectedPhase] + 1));
        fill(fine, previousFrame);
        fill(fine, nextFrame);
        review.addView(fine);
        frameStatus = label("", 13, MUTED);
        frameStatus.setVisibility(View.GONE);
        review.addView(frameStatus);
        LinearLayout settings = row();
        fill(settings, button("ライン設定", false, this::lineSettings));
        fill(settings, button("テキストを編集", false, this::noteSettings));
        review.addView(settings, spaced());

        LinearLayout calibration = card();
        TextView measurement = label("基準棒で腰の移動量を測る", 18, TEXT);
        measurement.setTypeface(Typeface.DEFAULT_BOLD);
        calibration.addView(measurement);
        calibration.addView(label("腰と同じ奥行きに置いた棒の長さと、映像上の両端を指定します。", 14, MUTED), spaced());
        rodLength = number();
        rodLength.setHint("基準棒の長さ（cm）");
        rodLength.setImeOptions(EditorInfo.IME_ACTION_DONE);
        rodLength.setCursorVisible(false);
        rodLength.setOnFocusChangeListener((view, focused) -> rodLength.setCursorVisible(focused));
        rodLength.setOnEditorActionListener((view, actionId, event) -> {
            if (event != null) {
                int key = event.getKeyCode();
                if (key != KeyEvent.KEYCODE_ENTER && key != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
                if (event.getAction() == KeyEvent.ACTION_UP) confirmRodLength();
                return true;
            }
            if (actionId != EditorInfo.IME_ACTION_DONE) return false;
            confirmRodLength();
            return true;
        });
        rodLength.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                confirmedRodLength = null;
                refreshLabels();
            }
            public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout lengthRow = row();
        fill(lengthRow, rodLength);
        confirmLengthButton = button("確定", false, this::confirmRodLength);
        confirmLengthButton.setFocusableInTouchMode(true);
        lengthRow.addView(confirmLengthButton);
        calibration.addView(lengthRow, spaced());
        calibrationText = label("", 14, MUTED);
        calibrationText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        calibration.addView(calibrationText, spaced());
        calibrationButton = button("P1の映像で棒の両端を指定", false, this::startCalibration);
        calibration.addView(calibrationButton, spaced());
        calibration.addView(spinner(SwingMath.PROFILES, profile, value -> { profile = value; refreshLabels(); }), spaced());
        metrics = label("", 17, TEXT);
        calibration.addView(metrics, spaced());
        review.addView(calibration, spaced());

        LinearLayout exports = row();
        exportStill = button("比較画像を保存", true, this::imageDialog);
        exportVideo = button("確認動画を作成", false, this::videoDialog);
        fill(exports, exportStill); fill(exports, exportVideo);
        review.addView(exports, spaced());
        exportStatus = label("", 14, MUTED);
        exportStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        exportStatus.setVisibility(View.GONE);
        review.addView(exportStatus, spaced());
    }

    private void pickVideo() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, PICK);
    }

    private void captureVideo() {
        pendingCapture = CaptureProvider.create(this);
        Intent intent = new Intent(MediaStore.ACTION_VIDEO_CAPTURE);
        intent.putExtra(MediaStore.EXTRA_OUTPUT, pendingCapture);
        intent.setClipData(ClipData.newRawUri("GolfSwing", pendingCapture));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1);
        try {
            startActivityForResult(intent, CAPTURE);
        } catch (android.content.ActivityNotFoundException error) {
            pendingCapture = null;
            status.setText("撮影に対応するカメラが見つかりませんでした。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = data == null ? null : data.getData();
        if (request == PICK && result == RESULT_OK && uri != null) {
            jp.golfswing.swingtrace.TraceBridge.clear();
            openClip(uri, null);
        } else if (request == CAPTURE) {
            Uri captured = pendingCapture;
            pendingCapture = null;
            if (result == RESULT_OK && (captured != null || uri != null)) {
                jp.golfswing.swingtrace.TraceBridge.clear();
                openClip(captured == null ? uri : captured, uri);
            } else if (captured != null) {
                getContentResolver().delete(captured, null, null);
            }
        }
    }

    private void openClip(Uri uri, Uri alternate) {
        runOperation("動画を読み込んでいます", false, progress -> {
            Clip opened;
            try {
                opened = new Clip(this, uri);
            } catch (Exception error) {
                if (alternate == null || alternate.equals(uri)) throw error;
                opened = new Clip(this, alternate);
            }
            return opened;
        }, opened -> {
            previewCache.evictAll();
            clip = opened;
            analysis = null;
            phases = null;
            editingGuide = null;
            closeDrawing();
            drawings.clear();
            drawingHistory.clear();
            sharedDrawingPhases = 0;
            updateDrawingSettings();
            Arrays.fill(guideOffsets, null);
            Arrays.fill(rod, null);
            resetNotes();
            calibrating = false;
            showingTrim = true;
            previewUs = 0;
            start.setText("0.00");
            end.setText(seconds(Math.min(opened.durationMs * 1000, 20_000_000)));
            if (opened.durationMs <= 20_000) end.setText(String.format(Locale.US, "%.3f", opened.durationMs / 1000.0));
            trimSeek.setMax((int) opened.durationMs - 1);
            trimSeek.setProgress(0);
            summary.setText(String.format(Locale.US, "%.2f 秒 ・ 解析 %.1f fps", opened.durationMs / 1000.0, opened.fps));
            shootingDirection.setVisibility(View.VISIBLE);
            trimToggle.setVisibility(View.GONE);
            trimCard.setVisibility(View.VISIBLE);
            phasePicker.setVisibility(View.GONE);
            guidePanel.setVisibility(View.GONE);
            timingCard.setVisibility(View.GONE);
            timingDetails.setText("");
            exportStatus.setVisibility(View.GONE);
            preview.setVisibility(View.VISIBLE);
            zoomControls.setVisibility(View.VISIBLE);
            preview.resetZoom();
            review.setVisibility(View.GONE);
            status.setText(opened.durationMs > 20_000
                    ? "1回の解析範囲は20秒以内です。スイング全体が入るように開始・終了を合わせてください。"
                    : "スイング全体が入る範囲を確認し、解析を開始してください。");
            preview.replace(null);
            loadFrame();
        });
    }

    private void playOriginal() {
        if (clip == null) return;
        VideoView video = new VideoView(this);
        MediaController controls = new MediaController(this);
        video.setMediaController(controls);
        video.setVideoURI(clip.uri);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("元動画").setView(video)
                .setPositiveButton("閉じる", null).create();
        dialog.setOnDismissListener(ignored -> video.stopPlayback());
        dialog.show();
        video.setMinimumHeight(dp(320));
        video.seekTo((int) (previewUs / 1000));
        video.start();
    }

    private void openReview(boolean usePose) {
        if (clip == null || busy) return;
        long from = parseTime(start), to = parseTime(end);
        if (from < 0 || to <= from || to > clip.durationMs * 1000 || to - from > 20_000_000) {
            status.setText("開始・終了を動画内の時刻に合わせ、範囲を20秒以内にしてください。");
            return;
        }
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        keyboard.hideSoftInputFromWindow(end.getWindowToken(), 0);
        Clip selected = clip;
        boolean handedness = leftHanded;
        if (usePose) {
            runOperation("骨格を解析しています", true,
                    progress -> selected.analyze(from, to, handedness, progress), this::showReview);
        } else {
            Clip.Analysis manual;
            try {
                manual = selected.manualReview(from, to);
            } catch (IllegalArgumentException error) {
                status.setText(error.getMessage());
                return;
            }
            showReview(manual);
            toggleDrawing();
        }
    }

    private void showReview(Clip.Analysis result) {
        analysis = result;
        phases = result.detection().frames().clone();
        editingGuide = null;
        closeDrawing();
        Arrays.fill(rod, null);
        calibrating = false;
        showingTrim = false;
        trimCard.setVisibility(View.GONE);
        trimToggle.setVisibility(View.VISIBLE);
        phasePicker.setVisibility(View.VISIBLE);
        guidePanel.setVisibility(View.VISIBLE);
        review.setVisibility(View.VISIBLE);
        status.setText(result.detection().message());
        AnalysisTiming timing = result.timing();
        timingCard.setVisibility(timing == null ? View.GONE : View.VISIBLE);
        if (timing != null) {
            timingDetails.setText(timing.format(result.poses().length, result.clip().fps,
                    result.endUs() - result.startUs(), result.clip().width, result.clip().height));
        }
        selectPhase(0);
        editorScroll.post(() -> editorScroll.smoothScrollTo(0, shootingDirection.getTop() - dp(8)));
    }

    private void copyTiming() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("解析時間の内訳", timingDetails.getText()));
        if (android.os.Build.VERSION.SDK_INT < 33) {
            android.widget.Toast.makeText(this, "計測結果をコピーしました", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void selectPhase(int phase) {
        if (phase != selectedPhase) cancelDrawingDraft();
        if (phase != 0) rodTapNotice = null;
        selectedPhase = phase;
        frameStatus.setText("");
        calibrating &= phase == 0;
        showingTrim = false;
        for (int i = 0; i < 10; i++) {
            LinearLayout phasesRow = (LinearLayout) phasePicker.getChildAt(i / 5);
            styleButton((Button) phasesRow.getChildAt(i % 5), i == phase);
        }
        refreshLabels();
        loadFrame();
    }

    private void moveFrame(int requested) {
        if (analysis == null) return;
        int p1Before = phases[0];
        int[] old = phases.clone();
        boolean changed = SwingMath.movePhase(phases, selectedPhase, requested, analysis.poses().length);
        boolean wasTrim = showingTrim;
        showingTrim = false;
        if (p1Before != phases[0]) {
            rodTapNotice = null;
            boolean hadRodPoints = rod[0] != null;
            Arrays.fill(rod, null);
            Arrays.fill(rodDraft, null);
            if (hadRodPoints || calibrating) status.setText("P1が移動しました。基準棒の両端を指定し直してください。");
        }
        frameStatus.setText("");
        for (int i = 0; i < phases.length; i++) {
            if (i != selectedPhase && old[i] != phases[i]) {
                frameStatus.setText("前後の順序を保つため、隣のPも移動しました。");
                break;
            }
        }
        refreshLabels();
        if (changed || wasTrim) loadFrame();
    }

    private void confirmRodLength() {
        if (rodCm() <= 0) {
            rodLength.requestFocus();
            rodLength.setError("0より大きい長さをcmで入力してください。");
            return;
        }
        confirmedRodLength = rodLength.getText().toString().trim().replace(',', '.');
        rodLength.setError(null);
        dismissRodLengthInput();
        refreshLabels();
    }

    private void dismissRodLengthInput() {
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(rodLength.getWindowToken(), 0);
        if (!confirmLengthButton.requestFocus()) rodLength.clearFocus();
        rodLength.setCursorVisible(false);
    }

    private void startCalibration() {
        if (rodLength.hasFocus()) dismissRodLengthInput();
        closeDrawing();
        editingGuide = null;
        rodTapNotice = null;
        selectPhase(0);
        if (calibrating) {
            calibrating = false;
            status.setText("基準棒の調整をキャンセルしました。");
        } else {
            System.arraycopy(rod, 0, rodDraft, 0, rod.length);
            calibrating = true;
            status.setText("P1の映像で基準棒の両端を指定・調整します。");
            editorScroll.post(() -> {
                if (calibrating && selectedPhase == 0) editorScroll.scrollTo(0, preview.getTop());
            });
        }
        refreshLabels();
    }

    private void confirmRodEndpoints() {
        if (!calibrating || selectedPhase != 0 || showingTrim || !validRodDraft()) return;
        System.arraycopy(rodDraft, 0, rod, 0, rod.length);
        calibrating = false;
        rodTapNotice = "基準棒の両端を指定しました。";
        refreshLabels();
        saved(rodTapNotice);
    }

    private boolean validRodDraft() {
        return rodDraft[0] != null && rodDraft[1] != null
                && Math.hypot((rodDraft[1].x() - rodDraft[0].x()) * clip.width,
                        (rodDraft[1].y() - rodDraft[0].y()) * clip.height) >= Overlay.MIN_ROD_PIXELS;
    }

    private void refreshLabels() {
        if (analysis == null || phaseTitle == null) return;
        int frame = phases[selectedPhase];
        phaseTitle.setText(CODES[selectedPhase] + "  " + SwingMath.NAMES[selectedPhase]);
        positionText.setText(String.format(Locale.US, "%s 秒  ・  %d / %d コマ",
                seconds(analysis.frameTimeUs(frame)), frame + 1, analysis.poses().length));
        int last = analysis.poses().length - (phases.length - selectedPhase);
        position.setMin(0);
        position.setMax(last);
        position.setMin(selectedPhase);
        position.setProgress(frame);
        previousFrame.setEnabled(frame > selectedPhase);
        nextFrame.setEnabled(frame < last);
        position.setEnabled(last > selectedPhase);
        frameStatus.setVisibility(frameStatus.length() > 0 ? View.VISIBLE : View.GONE);

        refreshGuideControls();
        calibrationButton.setText(calibrating ? "基準棒の調整をキャンセル" : rod[1] != null
                ? "棒の両端を調整する" : "P1の映像で棒の両端を指定");
        double[] values = options().displacement(frame);
        refreshCalibrationPrompt();
        if (values == null) {
            metrics.setText("左右 — cm");
            metrics.setTextColor(MUTED);
        } else {
            metrics.setText("左右 " + Overlay.signed(values[0]) + " cm");
            Boolean in = SwingMath.withinRange(profile, selectedPhase, values[0]);
            metrics.setTextColor(in == null ? TEXT : (in ? Overlay.GREEN : Overlay.RED));
        }
        preview.invalidate();
    }

    private void refreshCalibrationPrompt() {
        String next;
        if (calibrating) {
            if (rodDraft[0] == null) next = "棒の片端をタップしてください。";
            else if (rodDraft[1] == null) next = "棒の反対側をタップしてください。";
            else if (!validRodDraft()) next = "2点が近すぎます。丸印を離してください。";
            else next = "丸印をドラッグして調整し、「両端を確定」を押してください。";
        } else if (rod[1] != null) {
            double pixels = Math.hypot((rod[1].x() - rod[0].x()) * clip.width, (rod[1].y() - rod[0].y()) * clip.height);
            next = pixels < Overlay.MIN_ROD_PIXELS ? "2点が近すぎます。映像上で棒の両端を指定し直してください。" :
                    confirmedRodLength == null ? "棒の長さを入力して「確定」を押してください。" :
                    "P4やP7を選ぶと移動量を確認できます。";
        } else if (confirmedRodLength != null) {
            next = "「P1の映像で棒の両端を指定」を押してください。";
        } else {
            next = "棒の長さを入力して「確定」を押してください。";
        }
        boolean endpointsSaved = !calibrating && rod[1] != null;
        String message = endpointsSaved ? "✓ 基準棒の両端を指定しました。\n" : "";
        if (confirmedRodLength != null) {
            message += "基準棒の長さを " + confirmedRodLength + " cm に確定しました。\n";
        }
        message += next;
        calibrationText.setTextColor(endpointsSaved ? MINT : MUTED);
        if (!TextUtils.equals(calibrationText.getText(), message)) calibrationText.setText(message);
        String previewMessage = selectedPhase != 0 ? null : calibrating
                ? (rodTapNotice == null ? next : rodTapNotice)
                : (rod[1] == null ? null : rodTapNotice);
        if (!TextUtils.equals(rodTapStatus.getText(), previewMessage)) rodTapStatus.setText(previewMessage);
        rodTapStatus.setVisibility(previewMessage == null ? View.GONE : View.VISIBLE);
        boolean showActions = selectedPhase == 0 && calibrating && rodDraft[0] != null;
        rodActions.setVisibility(showActions ? View.VISIBLE : View.GONE);
        confirmRodEnds.setEnabled(showActions && validRodDraft());
    }

    private double rodCm() {
        try {
            double value = Double.parseDouble(rodLength.getText().toString().trim().replace(',', '.'));
            return Double.isFinite(value) && value > 0 ? value : 0;
        } catch (NumberFormatException error) { return 0; }
    }

    private Overlay.Settings options() { return options(drawings); }

    private Overlay.Settings options(List<Mark> drawingSnapshot) {
        return new Overlay.Settings(analysis, phases, lines, colors, notes, rod, rodCm(), profile, front,
                angles, showNumbers, thicknesses, noteColors, noteSizes, noteOffsets, targetDirection, guideOffsets,
                drawingSnapshot, sharedDrawingPhases);
    }

    private void loadFrame() {
        if (clip == null) return;
        int ticket = ++frameSerial;
        Clip selected = clip;
        long time = showingTrim || analysis == null ? previewUs : analysis.frameTimeUs(phases[selectedPhase]);
        if (frameLoad != null) frameLoad.cancel(false);
        clearFrameLoading();
        Bitmap cached = previewCache.get(time);
        if (cached != null) {
            preview.replace(cached, ticket);
            return;
        }
        preview.invalidate();
        if (!showingTrim && analysis != null) {
            frameStatus.append(frameStatus.length() > 0 ? "\n映像を読み込み中…" : "映像を読み込み中…");
            frameStatus.setVisibility(View.VISIBLE);
        }
        frameLoad = framesWorker.submit(() -> {
            Bitmap bitmap;
            try (MediaMetadataRetriever reader = selected.open()) {
                bitmap = selected.frame(reader, time);
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && ticket == frameSerial) {
                        preview.replace(null);
                        String errorMessage = message(error);
                        status.setText(errorMessage);
                        frameStatus.setText(errorMessage);
                        frameStatus.setVisibility(View.VISIBLE);
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (selected != clip || isDestroyed()) { bitmap.recycle(); return; }
                previewCache.put(time, bitmap);
                if (ticket != frameSerial) return;
                clearFrameLoading();
                preview.replace(bitmap, ticket);
            });
        });
    }

    private void clearFrameLoading() {
        String text = frameStatus.getText().toString();
        if (!text.endsWith("映像を読み込み中…")) return;
        String previous = text.substring(0, text.length() - "映像を読み込み中…".length()).trim();
        frameStatus.setText(previous);
        frameStatus.setVisibility(previous.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void chooseGuide() {
        if (analysis == null) return;
        Guide[] guides = Arrays.stream(Guide.values()).filter(guide -> guide.selectable() && guide.supports(front)).toArray(Guide[]::new);
        String[] names = Arrays.stream(guides).map(guide -> guide.label(front)).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("調整するライン・円").setItems(names, (dialog, index) -> {
            if (drawingOpen) selectTool(Tool.MOVE);
            editingGuide = guides[index];
            lines[editingGuide.line] = true;
            calibrating = false;
            int phase = selectedPhase;
            if ((editingGuide == Guide.RIGHT_LEG && phase > 3) || editingGuide == Guide.HIP_KNEE || editingGuide == Guide.HEAD || editingGuide == Guide.REAR_VERTICAL) phase = 0;
            if (editingGuide == Guide.SHOULDERS && !editingGuide.shownAtPhase(front, phase)) phase = front ? 0 : 3;
            if (showingTrim || phase != selectedPhase) selectPhase(phase);
            else refreshLabels();
        }).setNegativeButton("キャンセル", null).show();
    }

    private void resetGuide() {
        if (editingGuide == null) return;
        Guide first = editingGuide.first(), second = editingGuide.second();
        GuideEdits.Offset firstBefore = guideOffsets[first.ordinal()];
        GuideEdits.Offset secondBefore = second == null ? null : guideOffsets[second.ordinal()];
        if (firstBefore != null || secondBefore != null) rememberDrawing(() -> {
            guideOffsets[first.ordinal()] = firstBefore;
            if (second != null) guideOffsets[second.ordinal()] = secondBefore;
        });
        guideOffsets[first.ordinal()] = null;
        if (second != null) guideOffsets[second.ordinal()] = null;
        preview.invalidate();
    }

    private void finishGuideEdit() {
        editingGuide = null;
        refreshLabels();
    }

    private void refreshGuideControls() {
        boolean editing = editingGuide != null;
        chooseGuide.setText(editing ? "調整中 • " + editingGuide.label(front) : "ライン・円を調整");
        guideHint.setVisibility(editing ? View.VISIBLE : View.GONE);
        guideActions.setVisibility(editing ? View.VISIBLE : View.GONE);
    }

    private void buildDrawingPanel() {
        drawingPanel = column();
        drawingPanel.setPadding(dp(4), dp(4), dp(4), dp(3));
        drawingPanel.setBackground(background(CARD, 10));
        LinearLayout tools = row();
        for (Tool tool : Tool.values()) {
            Button control = drawingButton(tool.symbol, tool.label, 24, () -> selectTool(tool));
            styleDrawingControl(control, tool == drawingTool);
            toolButtons[tool.ordinal()] = control;
            addDrawingControl(tools, control, 1);
        }
        inkColorButton = new ImageButton(this);
        inkColorButton.setPadding(0, 0, 0, 0);
        inkColorButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        inkColorButton.setOnClickListener(view -> chooseDrawingColor());
        styleDrawingControl(inkColorButton, false);
        addDrawingControl(tools, inkColorButton, 1);
        drawingPanel.addView(tools);

        LinearLayout actions = row();
        LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(-1, -2);
        actionLayout.topMargin = dp(3);
        inkWidthButton = drawingButton("", "線の太さ", 14, this::chooseDrawingWidth);
        inkDashButton = drawingButton("", "線種", 13, this::chooseDrawingDash);
        inkAngleButton = drawingButton("角度", "直線の角度表示", 13, () -> {
            inkAngle = !inkAngle;
            drawingStyleChanged();
        });
        inkPhaseButton = drawingButton("このP", "新しい図形をこのPのみに表示", 13, () -> {
            inkThisPhase = !inkThisPhase;
            drawingStyleChanged();
        });
        undoDrawing = drawingButton("↶", "戻す", 23, this::undoDrawing);
        Button clear = drawingButton("⌫", "表示中の描画を消去", 20, this::clearDrawings);
        sharedPhaseButton = drawingButton("⋯", "共通の図形を表示するP", 22, this::chooseSharedDrawingPhases);
        addDrawingControl(actions, inkWidthButton, 1);
        addDrawingControl(actions, inkDashButton, 1);
        addDrawingControl(actions, inkAngleButton, 1);
        addDrawingControl(actions, inkPhaseButton, 1.2f);
        addDrawingControl(actions, undoDrawing, 1);
        addDrawingControl(actions, clear, 1);
        addDrawingControl(actions, sharedPhaseButton, 1);
        drawingPanel.addView(actions, actionLayout);

        drawingHint = label("", 13, MUTED);
        drawingHint.setPadding(dp(4), dp(3), dp(4), dp(2));
        drawingPanel.addView(drawingHint);
        drawingPanel.setVisibility(View.GONE);
        guidePanel.addView(drawingPanel);
        updateDrawingSettings();
    }

    private Button drawingButton(String text, String description, int size, Runnable action) {
        Button control = new Button(this);
        control.setAllCaps(false);
        control.setSingleLine();
        control.setEllipsize(TextUtils.TruncateAt.END);
        control.setMinimumWidth(0);
        control.setMinWidth(0);
        control.setPadding(0, 0, 0, 0);
        control.setText(text);
        control.setTextSize(size);
        describeDrawingControl(control, description);
        control.setOnClickListener(view -> action.run());
        styleDrawingControl(control, false);
        return control;
    }

    private void describeDrawingControl(View control, String description) {
        control.setContentDescription(description);
        control.setTooltipText(description);
    }

    private void addDrawingControl(LinearLayout row, View control, float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), weight);
        if (row.getChildCount() > 0) params.setMarginStart(dp(3));
        row.addView(control, params);
    }

    private void styleDrawingControl(View control, boolean selected) {
        control.setSelected(selected);
        control.setBackground(new RippleDrawable(ColorStateList.valueOf(selected ? 0x3334564e : 0x55ffffff),
                background(selected ? MINT : 0xff2a4248, 7), null));
        if (control instanceof Button button) button.setTextColor(selected ? DEEP : TEXT);
    }

    private void toggleDrawing() {
        if (analysis == null) return;
        if (drawingOpen) {
            closeDrawing();
            preview.invalidate();
            return;
        }
        editingGuide = null;
        calibrating = false;
        drawingOpen = true;
        drawingPanel.setVisibility(View.VISIBLE);
        drawingToggle.setText("描画を終了");
        selectTool(Tool.MOVE);
        if (showingTrim) selectPhase(selectedPhase);
        refreshLabels();
    }

    private void closeDrawing() {
        drawingOpen = false;
        drawingPanel.setVisibility(View.GONE);
        drawingToggle.setText("描画ツール");
        cancelDrawingDraft();
    }

    private void selectTool(Tool tool) {
        drawingTool = tool;
        cancelDrawingDraft();
        for (Tool choice : Tool.values()) styleDrawingControl(toolButtons[choice.ordinal()], choice == tool);
        if (tool != Tool.MOVE && editingGuide != null) finishGuideEdit();
        preview.invalidate();
    }

    private void cancelDrawingDraft() {
        anglePoints.clear();
        angleStyle = null;
        preview.cancelDrawingGesture();
        refreshDrawingHint();
    }

    private void refreshDrawingHint() {
        if (!drawingOpen) return;
        boolean canUndo = !drawingHistory.isEmpty() || !anglePoints.isEmpty();
        undoDrawing.setEnabled(canUndo);
        undoDrawing.setAlpha(canUndo ? 1f : .48f);
        String hint = switch (drawingTool) {
            case MOVE -> "図形の点をドラッグして調整";
            case ANGLE -> switch (anglePoints.size()) {
                case 0 -> "① 最初の端点をタップ";
                case 1 -> "② 角の頂点をタップ";
                default -> "③ もう一方の端点をタップ";
            };
            case CIRCLE -> "中心から外側へドラッグ";
            default -> "映像上をドラッグして描画";
        };
        if (!TextUtils.equals(drawingHint.getText(), hint)) drawingHint.setText(hint);
    }

    private void updateDrawingSettings() {
        String hex = String.format(Locale.US, "#%06X", inkColor & 0xffffff);
        GradientDrawable swatch = background(inkColor, 3);
        swatch.setSize(dp(21), dp(21));
        swatch.setStroke(dp(1), 0xffa9c1c4);
        inkColorButton.setImageDrawable(swatch);
        describeDrawingControl(inkColorButton, "描画色 " + hex);
        inkWidthButton.setText(inkWidth + " ▾");
        describeDrawingControl(inkWidthButton, "線の太さ " + inkWidth);
        String dash = inkDashed ? "点線" : "実線";
        inkDashButton.setText(dash);
        describeDrawingControl(inkDashButton, "線種 " + dash);
        styleDrawingControl(inkAngleButton, inkAngle);
        styleDrawingControl(inkPhaseButton, inkThisPhase);
        styleDrawingControl(sharedPhaseButton, sharedDrawingPhases != 0);
        if (Build.VERSION.SDK_INT >= 30) {
            inkAngleButton.setStateDescription(inkAngle ? "オン" : "オフ");
            inkPhaseButton.setStateDescription(inkThisPhase ? "オン" : "オフ");
        }
    }

    private void drawingStyleChanged() {
        cancelDrawingDraft();
        updateDrawingSettings();
        preview.invalidate();
    }

    private void chooseDrawingWidth() {
        PopupMenu menu = new PopupMenu(this, inkWidthButton);
        for (int width = 2; width <= 6; width++) menu.getMenu().add(0, width, width, width + " px");
        menu.getMenu().setGroupCheckable(0, true, true);
        menu.getMenu().findItem(inkWidth).setChecked(true);
        menu.setOnMenuItemClickListener(item -> {
            inkWidth = item.getItemId();
            drawingStyleChanged();
            return true;
        });
        menu.show();
    }

    private void chooseDrawingDash() {
        PopupMenu menu = new PopupMenu(this, inkDashButton);
        menu.getMenu().add(0, 0, 0, "実線");
        menu.getMenu().add(0, 1, 1, "点線");
        menu.getMenu().setGroupCheckable(0, true, true);
        menu.getMenu().findItem(inkDashed ? 1 : 0).setChecked(true);
        menu.setOnMenuItemClickListener(item -> {
            inkDashed = item.getItemId() == 1;
            drawingStyleChanged();
            return true;
        });
        menu.show();
    }

    private void chooseDrawingColor() {
        LinearLayout body = column();
        body.setPadding(dp(20), dp(4), dp(20), dp(8));
        body.addView(label("描画色（#RRGGBB）", 14, TEXT));
        EditText color = new EditText(this);
        color.setSingleLine(true);
        color.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        color.setText(String.format(Locale.US, "#%06X", inkColor & 0xffffff));
        body.addView(color);
        body.addView(button("基本色から選ぶ", false, () -> {
            String[] names = {"黄", "白", "赤", "緑", "水色", "青", "オレンジ", "ピンク", "黒"};
            int[] values = {0xffff00, 0xffffff, 0xff3434, 0x11e30d, 0x43d9e6, 0x3884ff, 0xff9500, 0xff70c2, 0};
            new AlertDialog.Builder(this).setTitle("基本色").setItems(names, (dialog, index) ->
                    color.setText(String.format(Locale.US, "#%06X", values[index]))).show();
        }));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("描画色").setView(body)
                .setNegativeButton("キャンセル", null).setPositiveButton("適用", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String hex = color.getText().toString().trim();
            if (!hex.matches("#?[0-9A-Fa-f]{6}")) {
                color.setError("#FFFF00 のように入力してください");
                return;
            }
            inkColor = Color.parseColor(hex.startsWith("#") ? hex : "#" + hex);
            drawingStyleChanged();
            dialog.dismiss();
        });
    }

    private void chooseSharedDrawingPhases() {
        boolean[] chosen = new boolean[CODES.length];
        for (int phase = 0; phase < chosen.length; phase++) chosen[phase] = (sharedDrawingPhases & (1 << phase)) != 0;
        new AlertDialog.Builder(this).setTitle("共通の図形を表示するP")
                .setMultiChoiceItems(CODES, chosen, (dialog, index, checked) -> chosen[index] = checked)
                .setNegativeButton("キャンセル", null)
                .setNeutralButton("全コマ", (dialog, which) -> applySharedDrawingPhases(0))
                .setPositiveButton("適用", (dialog, which) -> {
                    int mask = 0;
                    for (int phase = 0; phase < chosen.length; phase++) if (chosen[phase]) mask |= 1 << phase;
                    applySharedDrawingPhases(mask);
                }).show();
    }

    private void applySharedDrawingPhases(int mask) {
        if (sharedDrawingPhases == mask) return;
        int previous = sharedDrawingPhases;
        rememberDrawing(() -> sharedDrawingPhases = previous);
        sharedDrawingPhases = mask;
        drawingStyleChanged();
    }

    private Style drawingStyle() {
        return new Style(inkColor, inkWidth, inkDashed, inkAngle, inkThisPhase ? selectedPhase : -1);
    }

    private void rememberDrawing(Runnable restore) {
        if (drawingHistory.size() == 25) drawingHistory.removeFirst();
        drawingHistory.addLast(restore);
        refreshDrawingHint();
    }

    private void rememberDrawings() {
        List<Mark> previous = new ArrayList<>(drawings);
        rememberDrawing(() -> {
            drawings.clear();
            drawings.addAll(previous);
        });
    }

    private void undoDrawing() {
        boolean unfinishedAngle = !anglePoints.isEmpty();
        cancelDrawingDraft();
        if (!unfinishedAngle && !drawingHistory.isEmpty()) drawingHistory.removeLast().run();
        updateDrawingSettings();
        refreshLabels();
        refreshDrawingHint();
    }

    private void clearDrawings() {
        cancelDrawingDraft();
        if (drawings.stream().noneMatch(mark -> mark.visible(selectedPhase, sharedDrawingPhases))) {
            preview.invalidate();
            return;
        }
        rememberDrawings();
        drawings.removeIf(mark -> mark.visible(selectedPhase, sharedDrawingPhases));
        preview.invalidate();
    }

    private void lineSettings() {
        LinearLayout body = column();
        body.setPadding(dp(20), dp(6), dp(20), dp(8));
        boolean[] selected = lines.clone();
        int[] lineColors = colors.clone();
        int[] lineWidths = thicknesses.clone();
        for (int i = 0; i < lines.length; i++) {
            int index = i;
            if (Arrays.stream(Guide.values()).noneMatch(guide -> guide.line == index && guide.supports(front))) continue;
            String lineName = Overlay.lineName(index, front);
            LinearLayout row = row();
            CheckBox item = checkbox(lineName, selected[i]);
            item.setOnCheckedChangeListener((view, enabled) -> selected[index] = enabled);
            fill(row, item);
            Button swatch = button("色", false, () -> new AlertDialog.Builder(this).setTitle(lineName)
                    .setItems(COLOR_NAMES, (dialog, choice) -> {
                        lineColors[index] = PALETTE[choice];
                        ((Button) row.getChildAt(1)).setTextColor(lineColors[index]);
                    }).show());
            swatch.setTextColor(lineColors[i]);
            row.addView(swatch);
            row.addView(button("太さ " + lineWidths[i], false, () -> {
                String[] widths = {"1", "2", "3", "4", "5", "6", "7", "8"};
                new AlertDialog.Builder(this).setTitle(lineName + "の太さ")
                        .setSingleChoiceItems(widths, lineWidths[index] - 1, (dialog, choice) -> {
                            lineWidths[index] = choice + 1;
                            ((Button) row.getChildAt(2)).setText("太さ " + lineWidths[index]);
                            dialog.dismiss();
                        }).setNegativeButton("キャンセル", null).show();
            }));
            body.addView(row);
        }
        CheckBox angle = checkbox("角度を表示", angles), numeric = checkbox("動画・画像に腰の左右移動量を表示", showNumbers);
        body.addView(angle);
        body.addView(numeric);
        new AlertDialog.Builder(this).setTitle("ライン・数値の表示").setView(scroll(body))
                .setNegativeButton("キャンセル", null).setPositiveButton("適用", (dialog, which) -> {
                    System.arraycopy(selected, 0, lines, 0, lines.length);
                    if (editingGuide != null && !lines[editingGuide.line]) editingGuide = null;
                    System.arraycopy(lineColors, 0, colors, 0, colors.length);
                    angles = angle.isChecked();
                    showNumbers = numeric.isChecked();
                    System.arraycopy(lineWidths, 0, thicknesses, 0, thicknesses.length);
                    refreshLabels();
                }).show();
    }

    private void noteSettings() {
        int phase = selectedPhase;
        LinearLayout body = column();
        body.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText note = new EditText(this);
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        note.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        note.setMinLines(2);
        note.setHint("100文字まで");
        note.setText(notes[phase]);
        body.addView(note);
        int[] chosenColor = {noteColors[phase]};
        int colorIndex = 0;
        for (int i = 0; i < PALETTE.length; i++) if (PALETTE[i] == noteColors[phase]) colorIndex = i;
        body.addView(spinner(COLOR_NAMES, colorIndex, i -> chosenColor[0] = PALETTE[i]));
        body.addView(label("文字の大きさ", 14, MUTED));
        SeekBar size = new SeekBar(this);
        size.setMax(8); size.setProgress((noteSizes[phase] - 70) / 10);
        body.addView(size);
        body.addView(label("適用後、映像上の文字をドラッグして移動できます。", 13, MUTED));
        new AlertDialog.Builder(this).setTitle(CODES[phase] + " のテキスト").setView(body)
                .setNeutralButton("位置をリセット", (dialog, which) -> {
                    noteOffsets[phase] = null;
                    refreshLabels();
                })
                .setNegativeButton("キャンセル", null).setPositiveButton("適用", (dialog, which) -> {
                    notes[phase] = note.getText().toString();
                    noteColors[phase] = chosenColor[0];
                    noteSizes[phase] = 70 + size.getProgress() * 10;
                    editingGuide = null;
                    calibrating = false;
                    refreshLabels();
                }).show();
    }

    private void resetNotes() {
        Arrays.fill(notes, "");
        Arrays.fill(noteColors, Color.WHITE);
        Arrays.fill(noteSizes, 100);
        Arrays.fill(noteOffsets, null);
    }

    private void imageDialog() {
        boolean[] selected = new boolean[10];
        selected[selectedPhase] = true;
        new AlertDialog.Builder(this).setTitle("横に並べて保存するポジション")
                .setMultiChoiceItems(CODES, selected, (dialog, i, checked) -> selected[i] = checked)
                .setNegativeButton("キャンセル", null).setPositiveButton("PNGを保存", (dialog, which) -> {
                    int[] indices = new int[10];
                    int count = 0;
                    for (int i = 0; i < 10; i++) if (selected[i]) indices[count++] = i;
                    if (count == 0) { status.setText("保存するポジションを選択してください。"); return; }
                    int[] chosen = Arrays.copyOf(indices, count);
                    Overlay.Settings snapshot = options();
                    runOperation("比較画像を保存しています", false, progress -> {
                        Exports.image(this, snapshot, chosen);
                        return null;
                    }, result -> saved("画像を保存しました。Pictures / GolfSwing"));
                }).show();
    }

    private void videoDialog() {
        Overlay.Settings snapshot = options();
        Clip clip = snapshot.analysis.clip();
        LinearLayout body = column();
        body.setPadding(dp(20), dp(8), dp(20), dp(8));
        body.addView(label("保存する解像度", 15, TEXT), spaced());
        String sourceResolution = clip.originalWidth + " × " + clip.originalHeight;
        Spinner resolution = spinner(new String[]{"縮小（長辺最大960 px）", "元の解像度（" + sourceResolution + "）"},
                previewOriginalResolution ? 1 : 0, ignored -> {});
        resolution.setContentDescription("保存する解像度");
        body.addView(resolution);
        body.addView(label("元の解像度では、動画の書き出しに時間がかかる場合があります。", 13, MUTED));
        body.addView(label("一時停止するポジションと秒数を選びます。", 15, TEXT), spaced());
        CheckBox[] pause = new CheckBox[CODES.length];
        Spinner[] duration = new Spinner[CODES.length];
        String[] labels = {"2秒", "3秒", "4秒", "5秒"};
        double[] times = {2, 3, 4, 5};
        for (int i = 0; i < CODES.length; i++) {
            LinearLayout row = row();
            CheckBox checked = checkbox(CODES[i], previewHoldSeconds[i] > 0);
            Spinner seconds = spinner(labels, Math.max(0, (int) previewHoldSeconds[i] - 2), ignored -> {});
            seconds.setContentDescription(CODES[i] + "の一時停止時間");
            seconds.setEnabled(checked.isChecked());
            checked.setOnCheckedChangeListener((view, enabled) -> seconds.setEnabled(enabled));
            pause[i] = checked;
            duration[i] = seconds;
            fill(row, checked);
            fill(row, seconds);
            body.addView(row);
        }
        body.addView(label("ラインは動画を通して表示します。MP4は音声なしで保存します。", 13, MUTED));
        new AlertDialog.Builder(this).setTitle("確認動画の設定").setView(scroll(body))
                .setNegativeButton("キャンセル", null).setPositiveButton("作成", (dialog, which) -> {
                    double[] holdSeconds = new double[CODES.length];
                    for (int i = 0; i < CODES.length; i++) {
                        if (pause[i].isChecked()) holdSeconds[i] = times[duration[i].getSelectedItemPosition()];
                    }
                    boolean original = resolution.getSelectedItemPosition() == 1;
                    previewOriginalResolution = original;
                    System.arraycopy(holdSeconds, 0, previewHoldSeconds, 0, holdSeconds.length);
                    runOperation("確認動画を作成しています", true, exportStatus,
                            progress -> Exports.renderPreview(this, snapshot, holdSeconds, original, progress),
                            this::showVideoPreview, Exports.VideoResult::discard, ignored -> {});
                }).show();
    }

    private void showVideoPreview(Exports.VideoResult result) {
        videoReview = new VideoReview(result);
        editorScroll.setVisibility(View.GONE);
        appScreen.addView(videoReview, new FrameLayout.LayoutParams(-1, -1));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        videoReview.video.setVideoPath(result.file().getAbsolutePath());
        exportStatus.setText("確認動画を作成しました（" + videoReview.resolution + "）");
    }

    private void closeVideoReview() {
        if (busy || videoReview == null) return;
        videoReview.setFullscreen(false);
        videoReview.release();
        appScreen.removeView(videoReview);
        videoReview = null;
        editorScroll.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private final class VideoReview extends FrameLayout {
        private final Exports.VideoResult result;
        private final String resolution;
        private final LinearLayout page, header, controls;
        private final VideoView video;
        private final SeekBar seek;
        private final TextView previewStatus;
        private final Button playPreview, fullscreenButton, saveVideo, backToEdit;
        private boolean fullscreen, prepared, draggingSeek;
        private int pausedPosition;
        private final Runnable hideControls = () -> {
            if (fullscreen) controlsVisibility(false);
        };
        private final Runnable updateSeek = new Runnable() {
            @Override public void run() {
                if (video.isPlaying()) {
                    if (!draggingSeek) {
                        pausedPosition = video.getCurrentPosition();
                        seek.setProgress(pausedPosition);
                    }
                    postDelayed(this, 200);
                }
            }
        };
        VideoReview(Exports.VideoResult result) {
            super(MainActivity.this);
            this.result = result;
            resolution = result.width() + " × " + result.height();
            setBackgroundColor(Color.BLACK);
            page = column();
            addView(page, new FrameLayout.LayoutParams(-1, -1));

            header = row();
            header.setBackgroundColor(BG);
            header.setPadding(dp(8), dp(3), dp(8), dp(3));
            backToEdit = button("編集に戻る", false, MainActivity.this::closeVideoReview);
            header.addView(backToEdit);
            TextView title = label("解析動画の確認", 16, TEXT);
            title.setGravity(Gravity.CENTER);
            fill(header, title);
            page.addView(header);

            FrameLayout videoArea = new FrameLayout(MainActivity.this);
            video = new VideoView(MainActivity.this);
            videoArea.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            View videoTouch = new View(MainActivity.this);
            videoTouch.setContentDescription("確認動画");
            videoArea.addView(videoTouch, new FrameLayout.LayoutParams(-1, -1));
            page.addView(videoArea, new LinearLayout.LayoutParams(-1, 0, 1f));

            controls = column();
            controls.setPadding(dp(8), 0, dp(8), dp(4));
            controls.setBackgroundColor(BG);
            seek = new SeekBar(MainActivity.this);
            seek.setContentDescription("再生位置");
            seek.setEnabled(false);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int position, boolean fromUser) {
                    if (fromUser && !draggingSeek) seekTo(position);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {
                    draggingSeek = true;
                    removeCallbacks(hideControls);
                }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    draggingSeek = false;
                    seekTo(bar.getProgress());
                    if (fullscreen) revealControls();
                }
            });
            controls.addView(seek);
            LinearLayout actions = row();
            playPreview = button("再生・一時停止", false, this::togglePlayback);
            fullscreenButton = button("全画面", false, () -> setFullscreen(!fullscreen));
            saveVideo = button("この動画を保存", true, this::save);
            fill(actions, playPreview);
            fill(actions, fullscreenButton);
            fill(actions, saveVideo);
            controls.addView(actions);
            previewStatus = label(resolution + "  無音", 13, MUTED);
            previewStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            controls.addView(previewStatus);
            page.addView(controls);
            setActionsEnabled(true);
            videoTouch.setOnClickListener(ignored -> {
                if (!fullscreen) togglePlayback();
                else if (controls.getVisibility() == View.VISIBLE) controlsVisibility(false);
                else revealControls();
            });

            video.setOnPreparedListener(player -> {
                player.setLooping(false);
                prepared = true;
                seek.setMax(video.getDuration());
                int position = Math.max(1, pausedPosition);
                seekTo(position);
                seek.setProgress(position);
                setActionsEnabled(!busy);
            });
            video.setOnCompletionListener(player -> {
                pausedPosition = seek.getMax();
                seek.setProgress(pausedPosition);
            });
            video.setOnErrorListener((player, what, extra) -> {
                prepared = false;
                setFullscreen(false);
                setActionsEnabled(!busy);
                previewStatus.setText("確認動画を再生できませんでした。縮小を選んで作り直せます。");
                return true;
            });
        }

        void setFullscreen(boolean full) {
            if (fullscreen == full) return;
            fullscreen = full;
            if (full) {
                page.removeView(controls);
                addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            } else {
                removeView(controls);
                page.addView(controls, new LinearLayout.LayoutParams(-1, -2));
            }
            header.setVisibility(full ? View.GONE : View.VISIBLE);
            saveVideo.setVisibility(full ? View.GONE : View.VISIBLE);
            previewStatus.setVisibility(full ? View.GONE : View.VISIBLE);
            fullscreenButton.setText(full ? "全画面を終了" : "全画面");
            controls.setBackgroundColor(full ? 0xe8101c21 : BG);
            setReviewSystemBars(full);
            if (full) revealControls();
            else controlsVisibility(true);
        }

        private void revealControls() {
            controlsVisibility(true);
            postDelayed(hideControls, 3000);
        }

        private void controlsVisibility(boolean visible) {
            removeCallbacks(hideControls);
            controls.setVisibility(visible ? View.VISIBLE : View.GONE);
        }

        private void seekTo(int position) {
            pausedPosition = position;
            video.seekTo(position);
        }

        private void togglePlayback() {
            if (!prepared || busy) return;
            if (video.isPlaying()) {
                pause();
            } else {
                if (seek.getProgress() >= seek.getMax()) {
                    seekTo(0);
                    seek.setProgress(0);
                }
                video.start();
                removeCallbacks(updateSeek);
                postDelayed(updateSeek, 200);
            }
            if (fullscreen) revealControls();
        }

        void pause() {
            if (prepared) {
                pausedPosition = video.getCurrentPosition();
                seek.setProgress(pausedPosition);
                video.pause();
            }
            removeCallbacks(updateSeek);
            removeCallbacks(hideControls);
        }

        private void setActionsEnabled(boolean available) {
            backToEdit.setEnabled(available);
            seek.setEnabled(available && prepared);
            playPreview.setEnabled(available && prepared);
            fullscreenButton.setEnabled(available && prepared);
            saveVideo.setEnabled(available && prepared);
        }

        private void save() {
            if (busy || !prepared) return;
            pause();
            setActionsEnabled(false);
            runOperation("確認した動画を保存しています", false, previewStatus, progress -> {
                Exports.savePreview(MainActivity.this, result);
                return null;
            }, ignored -> {
                closeVideoReview();
                String details = "動画を保存しました（" + resolution + "）";
                exportStatus.setText(details + "\nMovies / GolfSwing");
                saved(details);
            }, ignored -> {}, error -> setActionsEnabled(true));
        }

        void release() {
            removeCallbacks(updateSeek);
            removeCallbacks(hideControls);
            video.stopPlayback();
            result.discard();
        }
    }

    private void setReviewSystemBars(boolean fullscreen) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller == null) return;
            controller.setSystemBarsBehavior(fullscreen
                    ? WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    : WindowInsetsController.BEHAVIOR_DEFAULT);
            if (fullscreen) controller.hide(WindowInsets.Type.systemBars());
            else controller.show(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(fullscreen
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    : 0);
        }
    }

    private void saved(String message) {
        status.setText(message);
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private interface Task<T> { T run(java.util.function.IntConsumer progress) throws Exception; }

    private <T> void runOperation(String description, boolean cancellable, Task<T> task, Consumer<T> done) {
        runOperation(description, cancellable, null, task, done);
    }

    private <T> void runOperation(String description, boolean cancellable, TextView localStatus,
                                  Task<T> task, Consumer<T> done) {
        runOperation(description, cancellable, localStatus, task, done, ignored -> {}, ignored -> {});
    }

    private <T> void runOperation(String description, boolean cancellable, TextView localStatus,
                                  Task<T> task, Consumer<T> done, Consumer<T> discard, Consumer<String> failed) {
        if (busy) return;
        int serial = ++operationSerial;
        activeLocalStatus = localStatus;
        updateOperationStatus(description);
        setBusy(true, cancellable);
        operation = operations.submit(() -> {
            try {
                T result = task.run(value -> runOnUiThread(() -> {
                    if (isDestroyed() || serial != operationSerial) return;
                    progress.setProgress(Math.max(0, value));
                    updateOperationStatus(value < 0 ? "互換モードに切り替えています" : description + "  " + value + "%");
                }));
                runOnUiThread(() -> {
                    if (isDestroyed() || serial != operationSerial) {
                        discard.accept(result);
                        return;
                    }
                    setBusy(false, false);
                    activeLocalStatus = null;
                    done.accept(result);
                });
            } catch (Exception | LinkageError error) {
                runOnUiThread(() -> {
                    if (isDestroyed() || serial != operationSerial) return;
                    setBusy(false, false);
                    String warning = message(error);
                    updateOperationStatus(warning);
                    activeLocalStatus = null;
                    failed.accept(warning);
                });
            }
        });
    }

    private void updateOperationStatus(String message) {
        status.setText(message);
        if (activeLocalStatus != null) {
            activeLocalStatus.setText(message);
            activeLocalStatus.setVisibility(View.VISIBLE);
        }
    }

    private void setBusy(boolean value, boolean cancellable) {
        busy = value;
        progress.setProgress(0);
        progress.setVisibility(value ? View.VISIBLE : View.GONE);
        cancel.setVisibility(value && cancellable ? View.VISIBLE : View.GONE);
        for (Button control : new Button[]{pick, capture, play, analyze, exportStill, exportVideo}) control.setEnabled(!value);
    }

    private void cancelOperation() {
        ++operationSerial;
        if (operation != null) operation.cancel(true);
        setBusy(false, false);
        updateOperationStatus("処理を中止しました。");
        activeLocalStatus = null;
    }

    private static String message(Throwable error) {
        if (error instanceof LinkageError) return "この端末で骨格解析を起動できませんでした。64ビットのAndroidをお使いください。";
        String value = error.getMessage();
        if (value != null && value.matches("(?s).*[ぁ-んァ-ヶ一-龥].*")) return value;
        android.util.Log.w("GolfSwing", "Video operation failed", error);
        return "処理に失敗しました。端末に保存したMP4と空き容量を確認してください。";
    }

    private static String seconds(long us) { return String.format(Locale.US, "%.3f", us / 1_000_000.0); }

    private static long parseTime(EditText text) {
        try {
            double value = Double.parseDouble(text.getText().toString().trim().replace(',', '.'));
            return Double.isFinite(value) && value >= 0 ? Math.round(value * 1_000_000) : -1;
        } catch (NumberFormatException error) { return -1; }
    }

    private final class Preview extends View {
        private Bitmap bitmap;
        private final RectF rect = new RectF();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private int shownTicket;
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shape editableShape, secondShape, initialShape;
        private RectF noteBounds, initialNoteBounds;
        private Point initialNoteOffset;
        private int draggingNotePhase = -1;
        private Guide draggingGuide, dragMode;
        private GuideEdits.Offset initialOffset;
        private Handle movingHandle;
        private float touchX, touchY;
        private int dragPointerId;
        private double radiusDirection;
        private final PreviewZoom zoom = new PreviewZoom();
        private boolean usedPinch, panning, rodTap;
        private int movingRodEnd = -1;
        private Point rodDragOrigin;
        private final float rodTapSlop = Math.max(dp(14), ViewConfiguration.get(MainActivity.this).getScaledTouchSlop());
        private int pinchFirst = -1, pinchSecond = -1;
        private float pinchX, pinchY, pinchSpan, panX, panY;
        private boolean drawingGesture;
        private Style gestureStyle;
        private final ArrayList<Point> gesturePoints = new ArrayList<>();
        private int movingMark = -1, movingPoint = -1;
        private Mark originalMark, drawingDraft;

        Preview() {
            super(MainActivity.this);
            setContentDescription("スイングのプレビュー");
            setBackground(background(0xff0a1216, 12));
        }

        void replace(Bitmap next) { replace(next, 0); }
        void replace(Bitmap next, int ticket) {
            // Hardware-accelerated draws can retain a bitmap until their queued frame runs.
            bitmap = next;
            shownTicket = ticket;
            invalidate();
        }

        void resetZoom() {
            zoom.reset();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            editableShape = null;
            secondShape = null;
            noteBounds = null;
            if (bitmap == null) return;
            zoom.layout(getWidth(), getHeight(), bitmap.getWidth(), bitmap.getHeight());
            float x = zoom.left(), y = zoom.top();
            rect.set(x, y, x + zoom.width(), y + zoom.height());
            canvas.drawBitmap(bitmap, null, rect, paint);
            if (shownTicket != frameSerial || showingTrim || analysis == null) return;
            Overlay.Settings settings;
            if (movingMark >= 0) {
                ArrayList<Mark> untouched = new ArrayList<>(drawings);
                untouched.remove(movingMark);
                settings = options(untouched);
            } else {
                settings = options();
            }
            Overlay overlay = new Overlay(canvas, rect, settings);
            overlay.setDrawingDraft(drawingDraft != null ? drawingDraft : anglePoints.isEmpty()
                    ? null : new Mark(Tool.ANGLE, angleStyle, anglePoints));
            if (editingGuide == null) {
                overlay.draw(phases[selectedPhase], selectedPhase);
            } else {
                editableShape = overlay.drawForEditing(phases[selectedPhase], selectedPhase, editingGuide);
                secondShape = overlay.secondShape();
                String hint = !editingGuide.editableAtPhase(front, selectedPhase)
                        ? (editingGuide == Guide.SHOULDERS
                                ? (front ? "両肩のラインはP1・P2で調整できます。" : "両肩のラインはP4・P7・P8・P9で調整できます。")
                                : "P1で調整できます。")
                        : editableShape == null && secondShape == null ? "このコマでは検出されていません。別のPを選んでください。"
                        : editingGuide.second() != null ? "右・左それぞれの点をドラッグできます。"
                        : editableShape.circle() ? "中央で移動・外側の点で大きさを調整"
                        : editingGuide.vertical() ? "中央で移動・両端で長さを調整" : "中央で移動・両端で角度や長さを調整";
                if (!TextUtils.equals(guideHint.getText(), hint)) guideHint.post(() -> {
                    if (editingGuide != null && !TextUtils.equals(guideHint.getText(), hint)) guideHint.setText(hint);
                });
                if (editableShape != null) drawHandles(canvas, editableShape);
                if (secondShape != null) drawHandles(canvas, secondShape);
            }
            if (drawingOpen && drawingTool == Tool.MOVE && editingGuide == null) {
                for (int i = 0; i < drawings.size(); i++) {
                    Mark mark = i == movingMark ? drawingDraft : drawings.get(i);
                    if (mark != null && mark.visible(selectedPhase, sharedDrawingPhases)) {
                        int count = mark.tool() == Tool.FREE ? 1 : mark.points().size();
                        for (int j = 0; j < count; j++) drawHandle(canvas, mark.points().get(j), j == 0 && mark.tool() == Tool.CIRCLE);
                    }
                }
            }
            if (!anglePoints.isEmpty()) {
                for (Point point : anglePoints) drawHandle(canvas, point, false);
            }
            noteBounds = overlay.noteBounds();
            if (selectedPhase == 0 && calibrating && editingGuide == null) overlay.drawRod(rodDraft, dp(8));
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    if (bitmap == null) return false;
                    usedPinch = panning = rodTap = false;
                    pinchFirst = pinchSecond = -1;
                    boolean current = shownTicket == frameSerial && !showingTrim && analysis != null;
                    if (current && editingGuide != null && handleGuideTouch(event)) return true;
                    if (current && drawingOpen && !calibrating && rect.contains(event.getX(), event.getY())) {
                        if (handleDrawingDown(event)) return true;
                    }
                    if (current && editingGuide == null && !calibrating && handleNoteTouch(event)) return true;
                    if (current && calibrating && rect.contains(event.getX(), event.getY())
                            && beginRodDrag(event)) return true;
                    rodTap = current && calibrating && rect.contains(event.getX(), event.getY());
                    if (zoom.enlarged() || rodTap) {
                        panning = zoom.enlarged();
                        panX = touchX = event.getX();
                        panY = touchY = event.getY();
                        // Endpoint taps belong to the preview even if the finger shifts slightly.
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    // Accept the first contact so a second finger can start a pinch.
                    return true;
                }
                case MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!usedPinch) {
                        usedPinch = true;
                        rodTap = false;
                        cancelRodDrag();
                        cancelEditForPinch();
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (pinchSecond < 0) startPinch(event, -1);
                    return true;
                }
                case MotionEvent.ACTION_POINTER_UP -> {
                    if (usedPinch) startPinch(event, event.getActionIndex());
                    return true;
                }
                case MotionEvent.ACTION_CANCEL -> {
                    rodTap = panning = usedPinch = false;
                    cancelDrawingGesture();
                    cancelRodDrag();
                    invalidate();
                    endDrag();
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (usedPinch) {
                        movePinch(event);
                    } else if (movingRodEnd >= 0) {
                        moveRodEnd(event);
                    } else if (drawingGesture) {
                        handleDrawingMove(event);
                    } else if (movingHandle != null) {
                        handleGuideTouch(event);
                    } else if (draggingNotePhase >= 0) {
                        handleNoteTouch(event);
                    } else {
                        double distance = Math.hypot(event.getX() - touchX, event.getY() - touchY);
                        if (rodTap && distance > rodTapSlop) rodTap = false;
                        if (panning && !rodTap) {
                            zoom.pan(event.getX() - panX, event.getY() - panY);
                            panX = event.getX();
                            panY = event.getY();
                            invalidate();
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP -> {
                    if (!usedPinch && movingRodEnd >= 0) {
                        moveRodEnd(event);
                        movingRodEnd = -1;
                        refreshCalibrationPrompt();
                    } else if (!usedPinch && drawingGesture) handleDrawingUp(event);
                    else if (!usedPinch && movingHandle != null) handleGuideTouch(event);
                    else if (!usedPinch && draggingNotePhase >= 0) handleNoteTouch(event);
                    else if (!usedPinch && rodTap && calibrating && selectedPhase == 0 && !showingTrim
                            && shownTicket == frameSerial && rect.contains(event.getX(), event.getY())
                            && Math.hypot(event.getX() - touchX, event.getY() - touchY) <= rodTapSlop) {
                        addRodPoint(event.getX(), event.getY());
                        performClick();
                    }
                    rodTap = panning = usedPinch = false;
                    endDrag();
                    return true;
                }
                default -> { return true; }
            }
        }

        private boolean handleDrawingDown(MotionEvent event) {
            Point point = drawingPoint(event.getX(), event.getY());
            if (drawingTool == Tool.MOVE) {
                if (editingGuide != null || !findDrawingHandle(event.getX(), event.getY())) return false;
                originalMark = drawings.get(movingMark);
                drawingDraft = originalMark;
            } else if (drawingTool != Tool.ANGLE) {
                gestureStyle = drawingStyle();
                gesturePoints.add(point);
                if (drawingTool != Tool.FREE) gesturePoints.add(point);
                drawingDraft = new Mark(drawingTool, gestureStyle, gesturePoints);
            }
            drawingGesture = true;
            beginDrag(event);
            invalidate();
            return true;
        }

        private boolean findDrawingHandle(float x, float y) {
            double threshold = dp(22);
            for (int i = drawings.size() - 1; i >= 0; i--) {
                Mark mark = drawings.get(i);
                if (!mark.visible(selectedPhase, sharedDrawingPhases)) continue;
                for (int j = 0; j < mark.points().size(); j++) {
                    double distance = distance(mark.points().get(j), x, y);
                    if (distance < threshold) {
                        threshold = distance;
                        movingMark = i;
                        movingPoint = j;
                    }
                }
            }
            return movingMark >= 0;
        }

        private Point drawingPoint(float x, float y) {
            return new Point(Math.max(0, Math.min(1, (x - rect.left) / rect.width())),
                    Math.max(0, Math.min(1, (y - rect.top) / rect.height())));
        }

        private void handleDrawingMove(MotionEvent event) {
            if (shownTicket != frameSerial) {
                cancelDrawingGesture();
                return;
            }
            float x = event.getX(), y = event.getY();
            Point point = drawingPoint(x, y);
            if (movingMark >= 0) {
                Point delta = new Point((x - touchX) / rect.width(), (y - touchY) / rect.height());
                if (originalMark.tool() == Tool.FREE) {
                    drawingDraft = originalMark.translate(delta);
                } else {
                    Point end = originalMark.points().get(movingPoint).add(delta);
                    if (originalMark.tool() != Tool.CIRCLE || movingPoint == 0) {
                        end = new Point(Math.max(0, Math.min(1, end.x())), Math.max(0, Math.min(1, end.y())));
                    }
                    drawingDraft = originalMark.movePoint(movingPoint, end, rect.width(), rect.height());
                }
            } else if (drawingTool == Tool.FREE) {
                Point last = gesturePoints.get(gesturePoints.size() - 1);
                if (gesturePoints.size() < 5000 && Drawing.distance(last, point, rect.width(), rect.height()) >= dp(1)) {
                    gesturePoints.add(point);
                    drawingDraft = new Mark(drawingTool, gestureStyle, gesturePoints);
                }
            } else if (drawingTool != Tool.ANGLE) {
                gesturePoints.set(1, point);
                drawingDraft = new Mark(drawingTool, gestureStyle, gesturePoints);
            }
            invalidate();
        }

        private void handleDrawingUp(MotionEvent event) {
            handleDrawingMove(event);
            if (!drawingGesture) return;
            if (drawingTool == Tool.ANGLE) {
                if (Math.hypot(event.getX() - touchX, event.getY() - touchY) < dp(12)) {
                    addAnglePoint(drawingPoint(event.getX(), event.getY()));
                }
            } else if (movingMark >= 0 && !originalMark.equals(drawingDraft)) {
                rememberDrawings();
                drawings.set(movingMark, drawingDraft);
            } else if (movingMark < 0 && drawingDraft.valid(rect.width(), rect.height())) {
                rememberDrawings();
                drawings.add(drawingDraft);
            }
            cancelDrawingGesture();
            refreshDrawingHint();
            invalidate();
        }

        private void addAnglePoint(Point point) {
            if (anglePoints.isEmpty()) angleStyle = drawingStyle();
            else if (Drawing.distance(anglePoints.get(anglePoints.size() - 1), point, rect.width(), rect.height()) < dp(4)) return;
            anglePoints.add(point);
            if (anglePoints.size() == 3) {
                rememberDrawings();
                drawings.add(new Mark(Tool.ANGLE, angleStyle, anglePoints));
                anglePoints.clear();
                angleStyle = null;
            }
            performClick();
        }

        void cancelDrawingGesture() {
            drawingGesture = false;
            movingMark = movingPoint = -1;
            originalMark = drawingDraft = null;
            gestureStyle = null;
            gesturePoints.clear();
            invalidate();
        }

        private double segmentDistance(Point a, Point b, float x, float y) {
            double ax = handleX(a), ay = handleY(a), dx = handleX(b) - ax, dy = handleY(b) - ay;
            double lengthSquared = dx * dx + dy * dy;
            if (lengthSquared == 0) return Math.hypot(x - ax, y - ay);
            double t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / lengthSquared));
            return Math.hypot(x - ax - t * dx, y - ay - t * dy);
        }

        private boolean beginRodDrag(MotionEvent event) {
            if (rodDraft[1] == null) return false;
            double best = dp(24);
            for (int i = 0; i < rodDraft.length; i++) {
                Point point = rodDraft[i];
                float x = rect.left + (float) point.x() * rect.width();
                float y = rect.top + (float) point.y() * rect.height();
                double distance = Math.hypot(event.getX() - x, event.getY() - y);
                if (distance < best) {
                    best = distance;
                    movingRodEnd = i;
                }
            }
            if (movingRodEnd < 0) return false;
            rodDragOrigin = rodDraft[movingRodEnd];
            beginDrag(event);
            return true;
        }

        private void moveRodEnd(MotionEvent event) {
            int pointer = event.findPointerIndex(dragPointerId);
            if (pointer < 0 || !calibrating || shownTicket != frameSerial) return;
            double x = rodDragOrigin.x() + (event.getX(pointer) - touchX) / rect.width();
            double y = rodDragOrigin.y() + (event.getY(pointer) - touchY) / rect.height();
            rodDraft[movingRodEnd] = new Point(Math.max(0, Math.min(1, x)), Math.max(0, Math.min(1, y)));
            rodTapNotice = null;
            invalidate();
        }

        private void cancelRodDrag() {
            if (movingRodEnd < 0) return;
            rodDraft[movingRodEnd] = rodDragOrigin;
            movingRodEnd = -1;
        }

        private void addRodPoint(float x, float y) {
            if (rodDraft[1] != null) return;
            rodDraft[rodDraft[0] == null ? 0 : 1] = drawingPoint(x, y);
            rodTapNotice = null;
            refreshLabels();
        }

        private void cancelEditForPinch() {
            cancelDrawingGesture();
            if (movingHandle != null) guideOffsets[draggingGuide.ordinal()] = initialOffset;
            if (draggingNotePhase >= 0) noteOffsets[draggingNotePhase] = initialNoteOffset;
            movingHandle = null;
            draggingNotePhase = -1;
            invalidate();
        }

        private void startPinch(MotionEvent event, int excluded) {
            pinchFirst = pinchSecond = -1;
            int first = -1;
            for (int i = 0; i < event.getPointerCount(); i++) {
                if (i == excluded) continue;
                if (first < 0) {
                    first = i;
                } else {
                    pinchFirst = event.getPointerId(first);
                    pinchSecond = event.getPointerId(i);
                    rememberPinch(event, first, i);
                    break;
                }
            }
        }

        private void rememberPinch(MotionEvent event, int a, int b) {
            pinchX = (event.getX(a) + event.getX(b)) / 2;
            pinchY = (event.getY(a) + event.getY(b)) / 2;
            pinchSpan = (float) Math.hypot(event.getX(a) - event.getX(b), event.getY(a) - event.getY(b));
        }

        private void movePinch(MotionEvent event) {
            if (pinchSecond < 0) return;
            int a = event.findPointerIndex(pinchFirst), b = event.findPointerIndex(pinchSecond);
            if (a < 0 || b < 0) return;
            float lastX = pinchX, lastY = pinchY, lastSpan = pinchSpan;
            rememberPinch(event, a, b);
            if (lastSpan < dp(10) || pinchSpan < dp(10)) return;
            zoom.pinch(lastX, lastY, pinchX, pinchY, pinchSpan / lastSpan);
            invalidate();
        }

        private void drawHandles(Canvas canvas, Shape shape) {
            drawHandle(canvas, shape.center(), true);
            if (shape.circle()) {
                drawHandle(canvas, radiusHandle(shape), false);
            } else {
                drawHandle(canvas, shape.start(), false);
                drawHandle(canvas, shape.end(), false);
            }
        }

        private void drawHandle(Canvas canvas, Point point, boolean center) {
            float x = handleX(point), y = handleY(point);
            handlePaint.setColor(BG);
            canvas.drawCircle(x, y, dp(center ? 10 : 8), handlePaint);
            handlePaint.setColor(center ? MINT : Color.WHITE);
            canvas.drawCircle(x, y, dp(center ? 7 : 5), handlePaint);
        }

        private float handleX(Point point) {
            return Math.max(rect.left + dp(6), Math.min(rect.right - dp(6), rect.left + (float) point.x() * rect.width()));
        }

        private float handleY(Point point) {
            return Math.max(rect.top + dp(6), Math.min(rect.bottom - dp(6), rect.top + (float) point.y() * rect.height()));
        }

        private Point radiusHandle(Shape shape) {
            double distance = Math.max(shape.radius(), dp(21) / rect.width());
            double direction = shape.start().x() + distance > .96 ? -1 : 1;
            return shape.start().add(new Point(direction * distance, 0));
        }

        private double distance(Point point, float x, float y) {
            return Math.hypot(x - handleX(point), y - handleY(point));
        }

        private record GuideHit(Guide guide, Shape shape, Handle handle, double distance) {}

        private GuideHit nearestHandle(Guide guide, Shape shape, float x, float y) {
            if (shape == null) return null;
            GuideHit closest = new GuideHit(guide, shape, Handle.MOVE, distance(shape.center(), x, y));
            if (shape.circle()) {
                double radiusDistance = distance(radiusHandle(shape), x, y);
                if (radiusDistance < closest.distance()) return new GuideHit(guide, shape, Handle.RADIUS, radiusDistance);
                return closest;
            }
            double startDistance = distance(shape.start(), x, y), endDistance = distance(shape.end(), x, y);
            if (Math.min(startDistance, endDistance) >= closest.distance()) return closest;
            return startDistance <= endDistance ? new GuideHit(guide, shape, Handle.START, startDistance)
                    : new GuideHit(guide, shape, Handle.END, endDistance);
        }

        private boolean handleGuideTouch(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (shownTicket != frameSerial || showingTrim || !rect.contains(event.getX(), event.getY())) return false;
                float x = event.getX(), y = event.getY();
                GuideHit hit = nearestHandle(editingGuide.first(), editableShape, x, y);
                GuideHit left = nearestHandle(editingGuide.second(), secondShape, x, y);
                if (left != null && (hit == null || left.distance() < hit.distance())) hit = left;
                if (hit == null || hit.distance() > dp(25)) {
                    if (editableShape == null || (editingGuide != Guide.SHAFT_PLANE && editingGuide != Guide.HIP_REFERENCE)
                            || segmentDistance(editableShape.start(), editableShape.end(), x, y) > dp(13)) return false;
                    hit = new GuideHit(editingGuide, editableShape, Handle.MOVE, 0);
                }
                movingHandle = hit.handle();
                dragMode = editingGuide;
                draggingGuide = hit.guide();
                initialShape = hit.shape();
                initialOffset = guideOffsets[draggingGuide.ordinal()];
                radiusDirection = initialShape.circle() && radiusHandle(initialShape).x() < initialShape.start().x() ? -1 : 1;
                beginDrag(event);
                return true;
            }
            if (movingHandle == null) return false;
            int pointer = event.findPointerIndex(dragPointerId);
            if (action == MotionEvent.ACTION_CANCEL || pointer < 0 || dragMode != editingGuide || shownTicket != frameSerial) {
                endDrag();
            } else if (action == MotionEvent.ACTION_MOVE || liftsPointer(event)) {
                double x = (event.getX(pointer) - touchX) / rect.width();
                double y = (event.getY(pointer) - touchY) / rect.height();
                if (movingHandle == Handle.RADIUS) x *= radiusDirection;
                Guide guide = draggingGuide;
                GuideEdits.Offset before = initialOffset;
                GuideEdits.Offset base = before == null ? GuideEdits.NONE : before;
                GuideEdits.Offset after = base.drag(guide, movingHandle, initialShape, new Point(x, y));
                guideOffsets[guide.ordinal()] = after.equals(base) ? before : after;
                invalidate();
                if (liftsPointer(event)) {
                    if (!after.equals(base)) rememberDrawing(() -> guideOffsets[guide.ordinal()] = before);
                    endDrag();
                }
            }
            return true;
        }

        private boolean handleNoteTouch(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (noteBounds == null || shownTicket != frameSerial || showingTrim || !rect.contains(event.getX(), event.getY())) return false;
                float pad = dp(8), x = event.getX(), y = event.getY();
                if (x < noteBounds.left - pad || x > noteBounds.right + pad || y < noteBounds.top - pad || y > noteBounds.bottom + pad) return false;
                draggingNotePhase = selectedPhase;
                initialNoteBounds = new RectF(noteBounds);
                initialNoteOffset = noteOffsets[selectedPhase];
                beginDrag(event);
                return true;
            }
            if (draggingNotePhase < 0) return false;
            int pointer = event.findPointerIndex(dragPointerId);
            if (action == MotionEvent.ACTION_CANCEL || pointer < 0 || draggingNotePhase != selectedPhase || shownTicket != frameSerial) {
                endDrag();
            } else if (action == MotionEvent.ACTION_MOVE || liftsPointer(event)) {
                double dx = limitTextDrag(event.getX(pointer) - touchX, rect.left - initialNoteBounds.left, rect.right - initialNoteBounds.right);
                double dy = limitTextDrag(event.getY(pointer) - touchY, rect.top - initialNoteBounds.top, rect.bottom - initialNoteBounds.bottom);
                int phase = draggingNotePhase;
                Point before = initialNoteOffset;
                boolean moved = dx != 0 || dy != 0;
                Point base = before == null ? new Point(0, 0) : before;
                noteOffsets[phase] = moved ? base.add(new Point(dx / rect.width(), dy / rect.height())) : before;
                invalidate();
                if (liftsPointer(event)) {
                    if (moved) rememberDrawing(() -> noteOffsets[phase] = before);
                    endDrag();
                }
            }
            return true;
        }

        private float limitTextDrag(float value, float low, float high) {
            return Math.max(Math.min(0, low), Math.min(Math.max(0, high), value));
        }

        private void beginDrag(MotionEvent event) {
            touchX = event.getX();
            touchY = event.getY();
            dragPointerId = event.getPointerId(0);
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        private boolean liftsPointer(MotionEvent event) {
            return event.getActionMasked() == MotionEvent.ACTION_UP || (event.getActionMasked() == MotionEvent.ACTION_POINTER_UP
                    && event.getPointerId(event.getActionIndex()) == dragPointerId);
        }

        private void endDrag() {
            movingHandle = null;
            draggingNotePhase = -1;
            getParent().requestDisallowInterceptTouchEvent(false);
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }

    private int dp(float value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private LinearLayout card() {
        LinearLayout view = column();
        view.setPadding(dp(13), dp(12), dp(13), dp(12));
        view.setBackground(background(CARD, 14));
        return view;
    }

    private ScrollView scroll(View view) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        return scroll;
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        return params;
    }

    private void fill(LinearLayout row, View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(4));
        row.addView(view, params);
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button view = new Button(this);
        view.setAllCaps(false);
        view.setText(text);
        view.setTextSize(14);
        view.setMinHeight(dp(44));
        view.setMinimumHeight(dp(44));
        view.setEllipsize(TextUtils.TruncateAt.END);
        styleButton(view, primary);
        view.setOnClickListener(ignored -> action.run());
        return view;
    }

    private void styleButton(Button view, boolean primary) {
        view.setTextColor(primary ? DEEP : TEXT);
        view.setBackgroundTintList(ColorStateList.valueOf(primary ? MINT : 0xff2a4248));
    }

    private CheckBox checkbox(String text, boolean selected) {
        CheckBox item = new CheckBox(this);
        item.setText(text);
        item.setChecked(selected);
        return item;
    }

    private EditText number() {
        EditText view = new EditText(this);
        view.setSingleLine();
        view.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return view;
    }

    private Spinner spinner(String[] values, int initial, java.util.function.IntConsumer changed) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(initial);
        spinner.setMinimumHeight(dp(45));
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int index, long id) {
                changed.accept(index);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        return spinner;
    }

    private static SeekBar.OnSeekBarChangeListener listener(java.util.function.IntConsumer consumer) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) consumer.accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
    }
}
