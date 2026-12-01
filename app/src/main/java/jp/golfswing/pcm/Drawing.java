package jp.golfswing.pcm;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static jp.golfswing.pcm.SwingMath.Point;

final class Drawing {
    enum Tool {
        MOVE("✥", "移動・調整"), LINE("／", "直線"), ARROW("→", "矢印線"),
        ANGLE("∠", "角度線"), CIRCLE("○", "円"), FREE("∿", "手描き");

        final String symbol;
        final String label;

        Tool(String symbol, String label) {
            this.symbol = symbol;
            this.label = label;
        }
    }

    record Style(int color, int width, boolean dashed, boolean showAngle, int phase) {}

    record Mark(Tool tool, Style style, List<Point> points) {
        Mark { points = Collections.unmodifiableList(new ArrayList<>(points)); }

        boolean visible(int phase, int sharedPhases) {
            if (style.phase() >= 0) return style.phase() == phase;
            return sharedPhases == 0 || (phase >= 0 && (sharedPhases & (1 << phase)) != 0);
        }

        Mark movePoint(int index, Point point, float width, float height) {
            var changed = new ArrayList<>(points);
            if (tool == Tool.CIRCLE && index == 0) {
                changed.set(1, points.get(1).add(point.minus(points.get(0))));
            }
            changed.set(index, point);
            Mark candidate = new Mark(tool, style, changed);
            return candidate.valid(width, height) ? candidate : this;
        }

        Mark translate(Point delta) {
            double minX = 1, maxX = 0, minY = 1, maxY = 0;
            int anchors = tool == Tool.CIRCLE ? 1 : points.size();
            for (int i = 0; i < anchors; i++) {
                Point point = points.get(i);
                minX = Math.min(minX, point.x());
                maxX = Math.max(maxX, point.x());
                minY = Math.min(minY, point.y());
                maxY = Math.max(maxY, point.y());
            }
            Point shift = new Point(Math.max(-minX, Math.min(1 - maxX, delta.x())),
                    Math.max(-minY, Math.min(1 - maxY, delta.y())));
            var moved = new ArrayList<Point>(points.size());
            for (Point point : points) moved.add(point.add(shift));
            return new Mark(tool, style, moved);
        }

        boolean valid(float width, float height) {
            if (points.size() < 2) return false;
            if (tool == Tool.FREE) {
                for (Point point : points) {
                    if (distance(points.get(0), point, width, height) >= 4) return true;
                }
                return false;
            }
            if (distance(points.get(0), points.get(1), width, height) < 4) return false;
            return tool != Tool.ANGLE || (points.size() == 3 &&
                    distance(points.get(1), points.get(2), width, height) >= 4);
        }
    }

    static double distance(Point a, Point b, float width, float height) {
        return Math.hypot((a.x() - b.x()) * width, (a.y() - b.y()) * height);
    }

    private final Canvas canvas;
    private final RectF box;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float scale;

    Drawing(Canvas canvas, RectF box) {
        this.canvas = canvas;
        this.box = box;
        scale = Math.max(box.width(), box.height()) / 960f;
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void draw(Mark mark, Overlay overlay) {
        List<Point> points = mark.points();
        Style style = mark.style();
        paint.setColor(style.color());
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, style.width() * scale));
        paint.setStrokeCap(style.dashed() ? Paint.Cap.BUTT : Paint.Cap.ROUND);
        float dash = Math.max(2, 4 * scale);
        paint.setPathEffect(style.dashed() ? new DashPathEffect(new float[]{dash, dash}, 0) : null);
        Point a = points.get(0);
        if (points.size() == 1) {
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x(a), y(a), Math.max(3, 4 * scale), paint);
            return;
        }
        Point b = points.get(1);
        switch (mark.tool()) {
            case LINE -> {
                line(a, b);
                if (style.showAngle()) {
                    long degrees = Math.round(Math.toDegrees(Math.atan2(Math.abs(y(a) - y(b)), Math.abs(x(a) - x(b)))));
                    overlay.angleText(degrees, (x(a) + x(b)) / 2 + 5, (y(a) + y(b)) / 2 - 5, style.color());
                }
            }
            case ARROW -> {
                line(a, b);
                paint.setPathEffect(null);
                paint.setStrokeCap(Paint.Cap.ROUND);
                double direction = Math.atan2(y(b) - y(a), x(b) - x(a));
                double length = Math.min(Math.hypot(x(b) - x(a), y(b) - y(a)) * .45,
                        Math.max(5, Math.max(9, 4 * style.width()) * scale));
                for (double side : new double[]{-.5, .5}) {
                    canvas.drawLine(x(b), y(b), x(b) - (float) (length * Math.cos(direction + side)),
                            y(b) - (float) (length * Math.sin(direction + side)), paint);
                }
            }
            case ANGLE -> {
                if (points.size() == 2) {
                    line(a, b);
                    return;
                }
                Point c = points.get(2);
                Path path = new Path();
                path.moveTo(x(a), y(a));
                path.lineTo(x(b), y(b));
                path.lineTo(x(c), y(c));
                canvas.drawPath(path, paint);
                double ux = x(a) - x(b), uy = y(a) - y(b);
                double vx = x(c) - x(b), vy = y(c) - y(b);
                if (Math.hypot(ux, uy) == 0 || Math.hypot(vx, vy) == 0) return;
                double start = Math.toDegrees(Math.atan2(uy, ux));
                double sweep = Math.toDegrees(Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy));
                float radius = (float) Math.min(Math.min(Math.hypot(ux, uy), Math.hypot(vx, vy)) * .45,
                        Math.max(8, 30 * scale));
                canvas.drawArc(x(b) - radius, y(b) - radius, x(b) + radius, y(b) + radius,
                        (float) start, (float) sweep, false, paint);
                double bisector = Math.toRadians(start + sweep / 2);
                overlay.angleText(Math.round(Math.abs(sweep)),
                        x(b) + (float) ((radius + 6) * Math.cos(bisector)),
                        y(b) + (float) ((radius + 6) * Math.sin(bisector)), style.color());
            }
            case CIRCLE -> canvas.drawCircle(x(a), y(a), (float) Math.hypot(x(b) - x(a), y(b) - y(a)), paint);
            case FREE -> {
                Path path = new Path();
                path.moveTo(x(a), y(a));
                for (int i = 1; i < points.size(); i++) path.lineTo(x(points.get(i)), y(points.get(i)));
                canvas.drawPath(path, paint);
            }
            case MOVE -> { }
        }
    }

    private void line(Point a, Point b) { canvas.drawLine(x(a), y(a), x(b), y(b), paint); }
    private float x(Point point) { return box.left + (float) point.x() * box.width(); }
    private float y(Point point) { return box.top + (float) point.y() * box.height(); }
}
