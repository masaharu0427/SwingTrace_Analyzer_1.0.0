package jp.golfswing.pcm;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.IntConsumer;

final class Exports {
    private static final String AVC = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final int FLEXIBLE = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible;
    private Exports() {}

    static void image(Context context, Overlay.Settings options, int[] selected) throws Exception {
        Clip clip = options.analysis.clip();
        double scale = Math.min(1, 3600.0 / (clip.width * selected.length));
        int width = (int) (clip.width * scale), height = (int) (clip.height * scale);
        Bitmap composite = Bitmap.createBitmap(width * selected.length, height, Bitmap.Config.ARGB_8888);
        try (MediaMetadataRetriever reader = clip.open()) {
            Canvas canvas = new Canvas(composite);
            Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
            for (int i = 0; i < selected.length; i++) {
                int phase = selected[i], frame = options.phases[phase];
                Bitmap bitmap = clip.frame(reader, options.analysis.frameTimeUs(frame));
                RectF rect = new RectF(i * width, 0, (i + 1) * width, height);
                try {
                    canvas.drawBitmap(bitmap, null, rect, filter);
                } finally {
                    bitmap.recycle();
                }
                new Overlay(canvas, rect, options).draw(frame, phase);
            }
            store(context, selected.length == 1 ? "Swing_P" + (selected[0] + 1) : "Swing_Comparison", false, stream -> {
                if (!composite.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("画像を保存できませんでした。");
            });
        } finally {
            composite.recycle();
        }
    }

    record VideoResult(File file, int width, int height) {
        void discard() {
            if (!file.delete() && file.exists()) Log.w("GolfSwing", "Could not remove preview video");
        }
    }

    static VideoResult renderPreview(Context context, Overlay.Settings options, double[] holdSeconds,
                                     boolean original, IntConsumer progress) throws Exception {
        Clip clip = options.analysis.clip();
        int width = original ? clip.originalWidth : (clip.width + 15) & ~15;
        int height = original ? clip.originalHeight : (clip.height + 15) & ~15;
        if ((width & 1) != 0 || (height & 1) != 0) {
            throw new IOException("幅または高さが奇数の動画は、元の解像度でMP4に保存できません。「縮小」で保存できます。");
        }
        int fps = Math.max(1, SwingMath.round(clip.fps));
        MediaFormat format = MediaFormat.createVideoFormat(AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, FLEXIBLE);
        int bitrate = (int) Math.min(Integer.MAX_VALUE, Math.max(1_000_000L, (long) width * height * fps / 8));
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        String encoderName = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format);
        if (encoderName == null) {
            throw new IOException(original
                    ? "この端末では選択した元の解像度でMP4に保存できません。「縮小」で保存できます。"
                    : "この端末の動画エンコーダーでMP4を作成できませんでした。");
        }
        AnalysisTiming timing = options.analysis.timing();
        boolean sequential = timing == null || timing.sequential();
        int[] holdFrames = new int[holdSeconds.length];
        for (int phase = 0; phase < holdSeconds.length; phase++) {
            holdFrames[phase] = (int) Math.round(holdSeconds[phase] * fps);
        }
        File file = File.createTempFile("swing-preview-", ".mp4", context.getCacheDir());
        boolean ready = false;
        try {
            try {
                encodeVideo(file, options, holdFrames, width, height, fps, format, encoderName,
                        original, sequential, progress);
            } catch (Clip.SequentialReadFailure failure) {
                checkCancelled();
                Log.w("GolfSwing", "Using compatibility mode for video export", failure.getCause());
                Files.deleteIfExists(file.toPath());
                sequential = false;
                progress.accept(-1);
                encodeVideo(file, options, holdFrames, width, height, fps, format, encoderName,
                        original, false, progress);
            }
            checkCancelled();
            if (original) {
                try (MediaMetadataRetriever output = new MediaMetadataRetriever()) {
                    output.setDataSource(file.getAbsolutePath());
                    if (!Integer.toString(width).equals(output.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                            || !Integer.toString(height).equals(output.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))) {
                        throw new IOException("元の解像度で書き出せませんでした。「縮小」で保存できます。");
                    }
                }
            }
            checkCancelled();
            ready = true;
            return new VideoResult(file, width, height);
        } catch (OutOfMemoryError failure) {
            throw new IOException("動画の保存に必要なメモリが足りません。「縮小」でお試しください。", failure);
        } catch (MediaCodec.CodecException failure) {
            if (!original) throw failure;
            throw new IOException("この端末では元の解像度でMP4を作成できませんでした。「縮小」でお試しください。", failure);
        } finally {
            if (!ready) Files.deleteIfExists(file.toPath());
        }
    }

    static void savePreview(Context context, VideoResult preview) throws Exception {
        checkCancelled();
        store(context, "Swing_Feedback", true, stream -> {
            try (var video = Files.newInputStream(preview.file().toPath())) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = video.read(buffer)) != -1) {
                    checkCancelled();
                    stream.write(buffer, 0, count);
                }
            }
            checkCancelled();
        });
    }

    private static void encodeVideo(File file, Overlay.Settings options, int[] holdFrames,
                                    int width, int height, int fps, MediaFormat format, String encoderName,
                                    boolean original, boolean sequential, IntConsumer progress) throws Exception {
        Clip clip = options.analysis.clip();
        Bitmap backing = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try (Clip.FrameReader reader = clip.openFrames(options.analysis.frameTimeUs(0), sequential, original);
             Encoder encoder = new Encoder(encoderName, format, file, width, height)) {
            Canvas canvas = new Canvas(backing);
            Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
            RectF rect = original ? new RectF(0, 0, width, height)
                    : new RectF((width - clip.width) / 2f, (height - clip.height) / 2f,
                            (width + clip.width) / 2f, (height + clip.height) / 2f);
            Overlay overlay = new Overlay(canvas, rect, options);
            int[] rgb = new int[width * height];
            int frameCount = options.analysis.poses().length;
            long out = 0;
            for (int frame = 0; frame < frameCount; frame++) {
                checkCancelled();
                Bitmap source = clip.readSample(reader, options.analysis.frameTimeUs(frame), sequential).bitmap();
                try {
                    canvas.drawColor(Color.BLACK);
                    canvas.drawBitmap(source, null, rect, filter);
                } finally {
                    source.recycle();
                }
                int phase = -1;
                int copies = 1;
                for (int i = 0; i < options.phases.length; i++) {
                    if (options.phases[i] != frame) continue;
                    phase = i;
                    copies += holdFrames[i];
                }
                overlay.drawVideoFrame(frame, phase);
                backing.getPixels(rgb, 0, width, 0, 0, width, height);
                encoder.convert(rgb);
                for (int i = 0; i < copies; i++) encoder.write(out++ * 1_000_000 / fps, false);
                if (frame % 5 == 0 || frame == frameCount - 1) progress.accept((frame + 1) * 99 / frameCount);
            }
            encoder.write(out * 1_000_000 / fps, true);
        } finally {
            backing.recycle();
        }
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private interface Output { void write(OutputStream stream) throws Exception; }

    private static void store(Context context, String prefix, boolean video, Output writer) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, prefix + "_" + timestamp + (video ? ".mp4" : ".png"));
        values.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/png");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/GolfSwing");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri collection = video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri uri = resolver.insert(collection, values);
        if (uri == null) throw new IOException("保存先を開けませんでした。");
        boolean complete = false;
        try {
            try (OutputStream stream = resolver.openOutputStream(uri)) {
                if (stream == null) throw new IOException("ファイルを開けませんでした。");
                writer.write(stream);
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) != 1) throw new IOException("保存を確定できませんでした。");
            complete = true;
        } finally {
            if (!complete) resolver.delete(uri, null, null);
        }
    }

    private static final class Encoder implements AutoCloseable {
        private final MediaCodec codec;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final int width, height;
        private final byte[] y, u, v;
        private int track = -1;

        Encoder(String name, MediaFormat format, File file, int width, int height) throws IOException {
            this.width = width;
            this.height = height;
            y = new byte[width * height]; u = new byte[y.length / 4]; v = new byte[u.length];
            codec = MediaCodec.createByCodecName(name);
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
                muxer = new MediaMuxer(file.toString(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } catch (Exception failure) {
                codec.release();
                throw failure;
            }
        }

        void convert(int[] rgb) {
            for (int row = 0, i = 0, c = 0; row < height; row++) {
                for (int col = 0; col < width; col++, i++) {
                    int pixel = rgb[i], r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
                    y[i] = (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
                    if ((row & 1) == 0 && (col & 1) == 0) {
                        int p1 = rgb[i + 1], p2 = rgb[i + width], p3 = rgb[i + width + 1];
                        r = (r + Color.red(p1) + Color.red(p2) + Color.red(p3)) / 4;
                        g = (g + Color.green(p1) + Color.green(p2) + Color.green(p3)) / 4;
                        b = (b + Color.blue(p1) + Color.blue(p2) + Color.blue(p3)) / 4;
                        u[c] = (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                        v[c++] = (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
                    }
                }
            }
        }

        void write(long pts, boolean eos) throws Exception {
            int input = -1;
            for (int attempts = 0; input < 0 && attempts < 250; attempts++) {
                checkCancelled();
                input = codec.dequeueInputBuffer(10_000);
                if (input < 0) drain(0);
            }
            if (input < 0) throw new IOException("動画の書き出しがタイムアウトしました。");
            if (eos) {
                codec.queueInputBuffer(input, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                for (int attempts = 0; attempts < 250; attempts++) {
                    checkCancelled();
                    if (drain(10_000)) return;
                }
                throw new IOException("動画の終了を書き込めませんでした。");
            }
            Image image = codec.getInputImage(input);
            if (image == null) throw new IOException("この端末で動画エンコーダーの入力画像を取得できませんでした。");
            Image.Plane[] planes = image.getPlanes();
            copy(planes[0], y, width, height);
            copy(planes[1], u, width / 2, height / 2);
            copy(planes[2], v, width / 2, height / 2);
            codec.queueInputBuffer(input, 0, y.length + u.length + v.length, pts, 0);
            drain(0);
        }

        private static void copy(Image.Plane plane, byte[] data, int width, int height) {
            ByteBuffer buffer = plane.getBuffer();
            int start = buffer.position(), row = plane.getRowStride(), stride = plane.getPixelStride();
            for (int i = 0; i < height; i++) {
                if (stride == 1) {
                    buffer.position(start + i * row);
                    buffer.put(data, i * width, width);
                } else {
                    for (int j = 0; j < width; j++) buffer.put(start + i * row + j * stride, data[i * width + j]);
                }
            }
        }

        private boolean drain(long timeout) {
            for (;;) {
                int index = codec.dequeueOutputBuffer(info, timeout);
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return false;
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    continue;
                }
                if (index < 0) continue;
                ByteBuffer buffer = codec.getOutputBuffer(index);
                if (buffer != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    buffer.position(info.offset);
                    buffer.limit(info.offset + info.size);
                    muxer.writeSampleData(track, buffer, info);
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
            }
        }

        @Override public void close() {
            try {
                codec.release();
            } finally {
                try {
                    if (track >= 0) muxer.stop();
                } finally {
                    muxer.release();
                }
            }
        }
    }
}
