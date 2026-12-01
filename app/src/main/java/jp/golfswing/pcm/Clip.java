package jp.golfswing.pcm;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;
import java.util.List;
import java.util.function.IntConsumer;

import static jp.golfswing.pcm.SwingMath.Point;
import static jp.golfswing.pcm.SwingMath.Pose;

final class Clip {
    final Context context;
    final Uri uri;
    final int width;
    final int height;
    final int originalWidth;
    final int originalHeight;
    final int rotation;
    final double fps;
    final long durationMs;

    Clip(Context context, Uri uri) throws Exception {
        this.context = context.getApplicationContext();
        this.uri = uri;
        long count;
        try (MediaMetadataRetriever reader = open()) {
            durationMs = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            int sourceWidth = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int sourceHeight = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String rotationValue = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            rotation = rotationValue == null ? 0 : Math.floorMod(Integer.parseInt(rotationValue), 360);
            boolean portraitRotation = rotation == 90 || rotation == 270;
            originalWidth = portraitRotation ? sourceHeight : sourceWidth;
            originalHeight = portraitRotation ? sourceWidth : sourceHeight;
            double scale = Math.min(1.0, 960.0 / Math.max(sourceWidth, sourceHeight));
            width = Math.max(2, ((int) (originalWidth * scale)) & ~1);
            height = Math.max(2, ((int) (originalHeight * scale)) & ~1);
            String frameCount = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT);
            count = frameCount == null ? 0 : Long.parseLong(frameCount);
        }
        if (durationMs <= 0) throw new IllegalArgumentException("動画の長さを読み取れませんでした。");
        double frameRate = count * 1000.0 / durationMs;
        if (!Double.isFinite(frameRate) || frameRate < 1) frameRate = readFrameRate();
        fps = Math.min(60, frameRate);
    }

    private double readFrameRate() {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, uri, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    return Math.max(1, format.getInteger(MediaFormat.KEY_FRAME_RATE));
                }
            }
        } catch (Exception ignored) {
            // A 30 fps time grid also supports containers without nominal frame rate metadata.
        } finally {
            extractor.release();
        }
        return 30;
    }

    MediaMetadataRetriever open() {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
            reader.setDataSource(context, uri);
            return reader;
        } catch (RuntimeException error) {
            try { reader.close(); } catch (Exception ignored) {}
            throw error;
        }
    }

    Bitmap frame(MediaMetadataRetriever reader, long timeUs) {
        return frame(reader, timeUs, false);
    }

    private Bitmap frame(MediaMetadataRetriever reader, long timeUs, boolean original) {
        long sampleUs = Math.min(timeUs, durationMs * 1000 - 1);
        Bitmap bitmap = original
                ? reader.getFrameAtTime(sampleUs, MediaMetadataRetriever.OPTION_CLOSEST)
                : reader.getScaledFrameAtTime(sampleUs, MediaMetadataRetriever.OPTION_CLOSEST, width, height);
        if (bitmap == null) throw new IllegalStateException("映像のコマを取得できませんでした。端末に保存したMP4でお試しください。");
        if (original) {
            if (bitmap.getWidth() == originalWidth && bitmap.getHeight() == originalHeight) return bitmap;
            bitmap.recycle();
            throw new IllegalStateException("元の解像度で映像を読み出せませんでした。「縮小」で保存できます。");
        }
        if (bitmap.getWidth() == width && bitmap.getHeight() == height) return bitmap;
        Bitmap resized = Bitmap.createScaledBitmap(bitmap, width, height, true);
        if (resized != bitmap) bitmap.recycle();
        return resized;
    }

    long time(long startUs, int frame) { return startUs + Math.round(frame * 1_000_000 / fps); }

    Analysis manualReview(long startUs, long endUs) {
        int count = reviewFrameCount(startUs, endUs);
        int[] phases = new int[SwingMath.NAMES.length];
        for (int i = 0; i < phases.length; i++) {
            phases[i] = (int) Math.round((count - 1d) * i / (phases.length - 1));
        }
        long[] frameTimes = new long[count];
        for (int i = 0; i < count; i++) frameTimes[i] = time(startUs, i);
        SwingMath.Detection markers = new SwingMath.Detection(phases,
                "描画モードです。P1〜P10の位置は必要に応じて手動で合わせてください。");
        return new Analysis(this, startUs, endUs, new Pose[count], new Point[count], new Point[count],
                new Point[count], markers, null, frameTimes);
    }

    private int reviewFrameCount(long startUs, long endUs) {
        int count = (int) Math.ceil((endUs - startUs) * fps / 1_000_000);
        if (count < 10) throw new IllegalArgumentException("10コマ以上になるように解析範囲を広げてください。");
        return count;
    }

    Analysis analyze(long startUs, long endUs, boolean leftHanded, IntConsumer progress) throws Exception {
        long started = SystemClock.elapsedRealtimeNanos();
        try {
            return analyze(startUs, endUs, leftHanded, progress, true, started, 0);
        } catch (SequentialReadFailure failure) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            Log.w("GolfSwing", "Sequential decode failed. Using the compatibility reader.", failure.getCause());
            long retryNanos = SystemClock.elapsedRealtimeNanos() - started;
            progress.accept(-1);
            return analyze(startUs, endUs, leftHanded, progress, false, started, retryNanos);
        }
    }

    private Analysis analyze(long startUs, long endUs, boolean leftHanded, IntConsumer progress,
                             boolean sequential, long started, long retryNanos) throws Exception {
        int count = reviewFrameCount(startUs, endUs);
        BaseOptions base = BaseOptions.builder().setModelAssetPath("pose_landmarker_heavy.task").build();
        PoseLandmarker.PoseLandmarkerOptions options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(base).setRunningMode(RunningMode.VIDEO).setNumPoses(1)
                .setMinPoseDetectionConfidence(.45f).setMinTrackingConfidence(.45f).build();
        Pose[] poses = new Pose[count];
        long[] frameTimes = new long[count];
        int found = 0;
        long extractionNanos = 0;
        long inferenceNanos = 0;
        long setupNanos;
        long readerStarted = SystemClock.elapsedRealtimeNanos();
        try (FrameReader reader = openFrames(startUs, sequential)) {
            extractionNanos += SystemClock.elapsedRealtimeNanos() - readerStarted;
            long modelStarted = SystemClock.elapsedRealtimeNanos();
            try (PoseLandmarker detector = PoseLandmarker.createFromOptions(context, options)) {
                setupNanos = SystemClock.elapsedRealtimeNanos() - modelStarted;
                for (int i = 0; i < count; i++) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    long timeUs = time(startUs, i);
                    long frameStarted = SystemClock.elapsedRealtimeNanos();
                    Sample sample = readSample(reader, timeUs, sequential);
                    extractionNanos += SystemClock.elapsedRealtimeNanos() - frameStarted;
                    frameTimes[i] = sample.timeUs();
                    Bitmap bitmap = sample.bitmap();
                    Bitmap argb = bitmap.getConfig() == Bitmap.Config.ARGB_8888
                            ? bitmap : bitmap.copy(Bitmap.Config.ARGB_8888, false);
                    try (MPImage image = new BitmapImageBuilder(argb).build()) {
                        long modelFrameStarted = SystemClock.elapsedRealtimeNanos();
                        List<List<NormalizedLandmark>> landmarks = detector.detectForVideo(image, (timeUs - startUs) / 1000).landmarks();
                        inferenceNanos += SystemClock.elapsedRealtimeNanos() - modelFrameStarted;
                        if (!landmarks.isEmpty()) {
                            poses[i] = toPose(landmarks.get(0));
                            found++;
                        }
                    } finally {
                        if (argb != bitmap) bitmap.recycle();
                    }
                    if (i % 5 == 0 || i == count - 1) progress.accept((i + 1) * 100 / count);
                }
            }
        }
        if (found == 0) throw new IllegalArgumentException("骨格を検出できませんでした。全身が映った動画でお試しください。");
        double aspect = (double) width / height;
        Point[] pelvis = SwingMath.pelvis(poses, fps, aspect);
        Point[] rightKnee = SwingMath.kneeTrack(poses, 26, fps, aspect);
        Point[] leftKnee = SwingMath.kneeTrack(poses, 25, fps, aspect);
        SwingMath.Detection detection = SwingMath.detect(poses, fps, aspect, leftHanded);
        long totalNanos = SystemClock.elapsedRealtimeNanos() - started;
        AnalysisTiming timing = new AnalysisTiming(extractionNanos, inferenceNanos, setupNanos, totalNanos,
                retryNanos, sequential);
        return new Analysis(this, startUs, endUs, poses, pelvis, rightKnee, leftKnee, detection, timing, frameTimes);
    }

    FrameReader openFrames(long startUs, boolean sequential) throws SequentialReadFailure {
        return openFrames(startUs, sequential, false);
    }

    FrameReader openFrames(long startUs, boolean sequential, boolean original) throws SequentialReadFailure {
        return sequential ? openSequential(startUs, original) : openCompatible(original);
    }

    private FrameReader openSequential(long startUs, boolean original) throws SequentialReadFailure {
        try {
            return new SequentialFrames(this, startUs, original ? originalWidth : width,
                    original ? originalHeight : height);
        } catch (Exception failure) {
            throw new SequentialReadFailure(failure);
        }
    }

    private FrameReader openCompatible(boolean original) {
        MediaMetadataRetriever reader = open();
        return new FrameReader() {
            @Override public Sample frame(long timeUs) {
                return new Sample(Clip.this.frame(reader, timeUs, original), timeUs);
            }

            @Override public void close() throws Exception {
                reader.close();
            }
        };
    }

    Sample readSample(FrameReader reader, long timeUs, boolean sequential) throws Exception {
        try {
            return reader.frame(Math.min(timeUs, durationMs * 1000 - 1));
        } catch (InterruptedException cancelled) {
            throw cancelled;
        } catch (Exception failure) {
            if (sequential) throw new SequentialReadFailure(failure);
            throw failure;
        }
    }

    interface FrameReader extends AutoCloseable {
        Sample frame(long timeUs) throws Exception;
    }

    record Sample(Bitmap bitmap, long timeUs) {}

    static final class SequentialReadFailure extends Exception {
        SequentialReadFailure(Exception failure) { super(failure); }
    }

    private static Pose toPose(List<NormalizedLandmark> landmarks) {
        Point[] points = new Point[landmarks.size()];
        float[] visibility = new float[landmarks.size()];
        for (int i = 0; i < landmarks.size(); i++) {
            NormalizedLandmark landmark = landmarks.get(i);
            points[i] = new Point(landmark.x(), landmark.y());
            visibility[i] = landmark.visibility().orElse(1f);
        }
        return new Pose(points, visibility);
    }

    record Analysis(Clip clip, long startUs, long endUs, Pose[] poses, Point[] pelvis, Point[] rightKnee, Point[] leftKnee,
                    SwingMath.Detection detection, AnalysisTiming timing, long[] frameTimes) {
        long frameTimeUs(int index) { return frameTimes[index]; }
    }
}
