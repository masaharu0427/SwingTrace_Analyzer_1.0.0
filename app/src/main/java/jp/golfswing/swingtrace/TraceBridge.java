package jp.golfswing.swingtrace;

import android.net.Uri;
import android.graphics.Canvas;
import android.graphics.RectF;

/** In-process handoff. Each consumer gets its own renderer. */
public final class TraceBridge {
    private record Transfer(Uri uri, Track.Drawing drawing, double fps) {}
    private static volatile Transfer transfer;
    static void set(Uri uri, Track.Drawing drawing, double fps) {
        transfer = new Transfer(uri, new Track.Drawing(drawing.samples(), drawing.trace(), drawing.breaks(),
                drawing.split(), drawing.end(), null, drawing.style()), fps);
    }
    public static void clear() { transfer = null; }
    public static boolean available(Uri uri) {
        Transfer t = transfer;
        return t != null && t.uri.equals(uri);
    }
    public static Layer layer(Uri uri) {
        Transfer t = transfer;
        return t != null && t.uri.equals(uri) ? new Layer(t) : null;
    }
    public static final class Layer {
        private final Track.Renderer renderer;
        private final double fps;
        private Layer(Transfer t) { renderer = new Track.Renderer(t.drawing); fps = t.fps; }
        public void draw(Canvas canvas, RectF area, long timeUs) {
            renderer.draw(canvas, area, Math.max(0, (int)Math.round(timeUs * fps / 1000000.0)));
        }
    }
}
