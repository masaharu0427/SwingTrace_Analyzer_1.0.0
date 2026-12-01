package jp.golfswing.pcm;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static jp.golfswing.pcm.GuideEdits.Guide;
import static jp.golfswing.pcm.GuideEdits.Shape;
import static jp.golfswing.pcm.SwingMath.Point;
import static jp.golfswing.pcm.SwingMath.Pose;

final class Overlay {
    static final int MIN_ROD_PIXELS = 30;
    private static final double PELVIS_RADIUS = .045, KNEE_RADIUS = .035;
    static final int GREEN = Color.rgb(17, 227, 13), RED = Color.rgb(244, 26, 26);
    static final String[] NAMES = {"頭の円", "胸と腰の中心線", "両肩のライン", "両足首の垂線", "腰の基準線",
            "骨盤中心の円", "両ひざ", "右脚外側のP1基準線", "腰の中心〜右ひざの中心", "シャフトプレーン", "垂直基準線"};
    static final int[] DEFAULT_COLORS = {0xff43d9e6, 0xffffff00, 0xff0fde32, 0xffffff00,
            0xffffcc55, 0xffff9500, 0xffffffff, 0xff1bc4d4, 0xffffff00, 0xffffffff, 0xffffffff};

    static String lineName(int index, boolean front) {
        if (index == Guide.TORSO.line) return Guide.TORSO.label(front);
        if (index == Guide.HIP_REFERENCE.line) return Guide.HIP_REFERENCE.label(front);
        if (index == Guide.PELVIS.line) return Guide.PELVIS.label(front);
        return NAMES[index];
    }

    static final class Settings {
        final Clip.Analysis analysis;
        final int[] phases;
        final boolean[] enabled;
        final int[] colors;
        final String[] notes;
        final Point[] rod;
        final double rodCm;
        final int profile;
        final boolean front;
        final boolean angles;
        final boolean showNumbers;
        final int[] thicknesses;
        final Point[] noteOffsets;
        final int[] noteColors, noteSizes;
        final int targetDirection;
        final GuideEdits.Offset[] guideOffsets;
        final List<Drawing.Mark> drawings;
        final int sharedDrawingPhases;

        Settings(Clip.Analysis analysis, int[] phases, boolean[] enabled, int[] colors, String[] notes,
                 Point[] rod, double rodCm, int profile, boolean front, boolean angles, boolean showNumbers,
                 int[] thicknesses, int[] noteColors, int[] noteSizes, Point[] noteOffsets, int targetDirection,
                 GuideEdits.Offset[] guideOffsets, List<Drawing.Mark> drawings, int sharedDrawingPhases) {
            this.analysis = analysis;
            this.phases = phases.clone();
            this.enabled = enabled.clone();
            this.colors = colors.clone();
            this.notes = notes.clone();
            this.rod = rod.clone();
            this.rodCm = rodCm;
            this.profile = profile;
            this.front = front;
            this.angles = angles;
            this.showNumbers = showNumbers;
            this.thicknesses = thicknesses.clone();
            this.noteOffsets = noteOffsets.clone();
            this.noteColors = noteColors.clone();
            this.noteSizes = noteSizes.clone();
            this.targetDirection = targetDirection;
            this.guideOffsets = guideOffsets.clone();
            this.drawings = Collections.unmodifiableList(new ArrayList<>(drawings));
            this.sharedDrawingPhases = sharedDrawingPhases;
        }

        double[] displacement(int frame) {
            if (rod[0] == null || rod[1] == null || rodCm <= 0) return null;
            Clip clip = analysis.clip();
            double pixels = Math.hypot((rod[1].x() - rod[0].x()) * clip.width, (rod[1].y() - rod[0].y()) * clip.height);
            if (pixels < MIN_ROD_PIXELS) return null;
            return SwingMath.displacement(analysis.pelvis()[phases[0]], analysis.pelvis()[frame], rodCm / pixels,
                    clip.width, clip.height);
        }
    }

    private final jp.golfswing.swingtrace.TraceBridge.Layer traceLayer;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Canvas canvas;
    private final RectF box;
    private final Settings options;
    private Guide selectedGuide;
    private Shape selectedShape, secondShape;
    private RectF noteBounds;
    private Drawing.Mark drawingDraft;
    private final float strokeScale;
    private final DashPathEffect dotPattern;

    Overlay(Canvas canvas, RectF box, Settings options) {
        this.canvas = canvas;
        this.box = box;
        this.options = options;
        traceLayer = jp.golfswing.swingtrace.TraceBridge.layer(options.analysis.clip().uri);
        strokeScale = Math.max(box.width(), box.height()) / 960f;
        float mark = Math.max(1.4f, 2.8f * strokeScale);
        float gap = Math.max(1.3f, 2.6f * strokeScale);
        dotPattern = new DashPathEffect(new float[]{mark, gap}, 0);
    }

    void draw(int frame, int phase) {
        draw(frame, phase, false);
    }

    Shape drawForEditing(int frame, int phase, Guide guide) {
        selectedGuide = guide;
        selectedShape = null;
        secondShape = null;
        draw(frame, phase, false);
        return selectedShape;
    }

    void setDrawingDraft(Drawing.Mark draft) { drawingDraft = draft; }

    Shape secondShape() { return secondShape; }
    RectF noteBounds() { return noteBounds; }

    void drawVideoFrame(int frame, int phase) {
        draw(frame, phase, true);
    }

    private void draw(int frame, int phase, boolean continuous) {
        noteBounds = null;
        Pose pose = options.analysis.poses()[frame];
        boolean atAddress = frame == options.phases[0];
        Pose p1 = options.analysis.poses()[options.phases[0]];
        canvas.save();
        canvas.clipRect(box);
        if (traceLayer != null) traceLayer.draw(canvas, box, options.analysis.frameTimeUs(frame));
        if (p1 != null) {
            Point head = head(p1);
            double radius = Math.max(.018, Math.min(.10, pixelLength(p1.at(7), p1.at(8)) / box.width() * .75));
            double top = Math.max(0, head.y() - radius * box.width() / box.height() - .06);
            double bottom = Math.min(1, Math.max(p1.at(27).y(), p1.at(28).y()) + .06);
            if (options.enabled[Guide.HEAD.line]) {
                if (atAddress) {
                    guideCircle(Guide.HEAD, head, radius, false, phase == 0);
                } else {
                    if (pose != null) guideCircle(Guide.HEAD, head(pose), radius, false, false);
                    guideCircle(Guide.HEAD, head, radius, true, phase == 0);
                }
            }
            if (options.front && options.enabled[3]) {
                guideVertical(Guide.LEFT_ANKLE, p1.at(27).x(), top, bottom);
                guideVertical(Guide.RIGHT_ANKLE, p1.at(28).x(), top, bottom);
            }
            if (options.front && options.enabled[Guide.HIP_REFERENCE.line]) {
                guideVertical(Guide.HIP_REFERENCE, p1.middle(23, 24).x(), top, bottom);
            }
            boolean rightLegRange = continuous
                    ? frame >= options.phases[0] && frame <= options.phases[3]
                    : phase >= 0 && phase <= 3;
            if (options.front && options.enabled[Guide.RIGHT_LEG.line] && rightLegRange) {
                Point hip = p1.at(24), foot = p1.at(28);
                double hipDx = hip.x() - p1.at(23).x();
                double legScale = Math.abs(foot.y() - hip.y()) * box.height() / box.width();
                double side = Math.abs(hipDx) >= .04 * legScale ? hipDx : foot.x() - p1.at(27).x();
                double span = (side > 0 ? 1 : -1) * Math.max(Math.abs(hipDx), .35 * legScale);
                guideLine(Guide.RIGHT_LEG, foot.add(new Point(span * .08, 0)),
                        hip.add(new Point(span * .22, 0)), false, true, false);
            }
        }
        if (!options.front) drawRearReferences(p1, frame, phase);
        Point pelvisReference = options.analysis.pelvis()[options.phases[0]];
        if (options.front && options.enabled[Guide.BOTH_KNEES.line]) {
            drawKnee(Guide.RIGHT_KNEE, options.analysis.rightKnee(), frame);
            drawKnee(Guide.LEFT_KNEE, options.analysis.leftKnee(), frame);
        }
        Point pelvis = options.analysis.pelvis()[frame];
        if (options.enabled[Guide.PELVIS.line]) {
            if (atAddress && pelvis != null) {
                guideCircle(Guide.PELVIS, pelvis, PELVIS_RADIUS, false);
            } else {
                if (pelvis != null) guideCircle(Guide.PELVIS, pelvis, PELVIS_RADIUS, false);
                if (pelvisReference != null) guideCircle(Guide.PELVIS, pelvisReference, PELVIS_RADIUS, true, pelvis == null);
            }
        }
        if (pose != null) {
            if (options.enabled[1]) {
                Shape torso = adjusted(Guide.TORSO, new Shape(pose.middle(23, 24), pose.middle(11, 12), 0), true);
                if (options.front) line(new Point(torso.start().x(), torso.end().y()), torso.start(),
                        Color.WHITE, true, false, false, options.thicknesses[Guide.TORSO.line]);
                line(torso.start(), torso.end(), options.colors[1], false, true, options.front,
                        options.thicknesses[Guide.TORSO.line]);
            }
            if (options.enabled[Guide.SHOULDERS.line] && Guide.SHOULDERS.shownAtPhase(options.front, phase)) {
                guideLine(Guide.SHOULDERS, pose.at(11), pose.at(12), false, true, false);
            }
        }

        if (!options.drawings.isEmpty() || drawingDraft != null) {
            Drawing drawing = new Drawing(canvas, box);
            for (Drawing.Mark mark : options.drawings) {
                if (mark.visible(phase, options.sharedDrawingPhases)) drawing.draw(mark, this);
            }
            if (drawingDraft != null) drawing.draw(drawingDraft, this);
        }
        float font = Math.max(13, Math.min(box.width(), box.height()) * .046f);
        if (phase >= 0) {
            outlined("P" + (phase + 1), box.left + font * .55f, box.top + font * 1.40f, font, Color.WHITE);
            double[] values = options.displacement(frame);
            if (options.showNumbers && values != null) {
                Boolean inRange = SwingMath.withinRange(options.profile, phase, values[0]);
                int color = inRange == null ? Color.WHITE : (inRange ? GREEN : RED);
                String text = "腰 左右 " + signed(values[0]) + " cm";
                paint.setTextSize(font);
                outlined(text, Math.max(box.left + font * .55f, box.right - paint.measureText(text) - font), box.top + font * 1.40f, font, color);
            }
            drawNote(phase, font);
        }
        canvas.restore();
    }

    private void drawRearReferences(Pose address, int frame, int phase) {
        Point hip = address == null ? new Point(.41, .60) : address.middle(23, 24);
        Point hands = address == null ? new Point(.52, .52) : address.middle(15, 16);
        double facing = hands.x() >= hip.x() ? 1 : -1;
        double ground = address == null ? .90 : unit(Math.max(address.at(27).y(), address.at(28).y()) + .025);
        double top = address == null ? .12 : unit(head(address).y() - .05);
        double rightAnkle = address == null ? .65 : unit(address.at(28).x());
        if (options.enabled[Guide.HIP_REFERENCE.line]) {
            guideVertical(Guide.HIP_REFERENCE, unit(hip.x() - facing * .06), top, ground);
        }
        if (options.enabled[Guide.REAR_VERTICAL.line] && Guide.REAR_VERTICAL.shownAtPhase(false, phase)) {
            guideVertical(Guide.REAR_VERTICAL, rightAnkle, top, ground);
        }
        if (options.enabled[Guide.SHAFT_PLANE.line]) {
            double feet = address == null ? .54 : address.middle(27, 28).x();
            Point clubHead = new Point(unit(feet + facing * .16), ground);
            guideLine(Guide.SHAFT_PLANE, clubHead, shaftEnd(clubHead, hands), false, true, false);
        }
        if (address != null && options.enabled[Guide.HIP_KNEE.line]
                && Guide.HIP_KNEE.shownAtPhase(false, phase) && frame == options.phases[0]) {
            Point knee = options.analysis.rightKnee()[frame];
            if (hip.valid() && knee != null) guideLine(Guide.HIP_KNEE, hip, knee, false, true, false);
        }
    }

    // Extend the initial guide past the hands, while keeping its handle inside the image.
    static Point shaftEnd(Point clubHead, Point hands) {
        Point direction = new Point(unit(hands.x()), unit(hands.y())).minus(clubHead);
        double scale = Math.min(2.2, Math.min(extension(clubHead.x(), direction.x()), extension(clubHead.y(), direction.y())));
        return clubHead.add(direction.times(scale));
    }

    private static double extension(double start, double step) {
        if (step > 0) return (.99 - start) / step;
        if (step < 0) return (.01 - start) / step;
        return Double.POSITIVE_INFINITY;
    }

    private static double unit(double value) { return Math.max(.01, Math.min(.99, value)); }

    private void drawKnee(Guide guide, Point[] track, int frame) {
        Point reference = track[options.phases[0]];
        Point current = track[frame];
        boolean address = frame == options.phases[0];
        if (current != null) guideCircle(guide, current, KNEE_RADIUS, false);
        if (reference != null && !address) guideCircle(guide, reference, KNEE_RADIUS, true, current == null);
    }

    void drawRod(Point[] draft, float markerRadius) {
        Point a = draft[0], b = draft[1];
        double radius = markerRadius / box.width();
        canvas.save();
        canvas.clipRect(box);
        if (a != null) circle(a, radius, 0xff67e8bd, false);
        if (b != null) {
            line(a, b, 0xff67e8bd, false, false, false);
            circle(b, radius, 0xff67e8bd, false);
        }
        canvas.restore();
    }

    private void drawNote(int phase, float font) {
        String note = options.notes[phase];
        if (note == null || note.trim().isEmpty()) return;
        float size = font * options.noteSizes[phase] / 100f;
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        ArrayList<String> lines = new ArrayList<>();
        for (String paragraph : note.split("\n", -1)) {
            String remaining = paragraph;
            do {
                int count = Math.max(1, paint.breakText(remaining, true, box.width() * .93f, null));
                count = Math.min(remaining.length(), count);
                lines.add(remaining.substring(0, count));
                remaining = remaining.substring(count);
            } while (!remaining.isEmpty());
        }
        float maxWidth = 0;
        for (String text : lines) maxWidth = Math.max(maxWidth, paint.measureText(text));
        float margin = Math.max(2, size * .12f);
        float half = maxWidth / 2 + margin;
        float step = size * 1.18f;
        Paint.FontMetrics fontMetrics = paint.getFontMetrics();
        float bottom = box.bottom - size * .55f;
        Point offset = options.noteOffsets[phase];
        float cx = box.centerX() + (offset == null ? 0 : (float) offset.x() * box.width());
        float lastBaseline = bottom + (offset == null ? 0 : (float) offset.y() * box.height());
        cx = clamp(cx, box.left + half, box.right - half);
        lastBaseline = clamp(lastBaseline, box.top - fontMetrics.ascent + (lines.size() - 1) * step + margin,
                box.bottom - fontMetrics.descent - margin);
        float y = lastBaseline - (lines.size() - 1) * step;
        noteBounds = new RectF(cx - half, y + fontMetrics.ascent - margin,
                cx + half, lastBaseline + fontMetrics.descent + margin);
        for (String text : lines) {
            outlined(text, cx - paint.measureText(text) / 2f, y, size, options.noteColors[phase]);
            y += step;
        }
    }

    private static float clamp(float value, float low, float high) {
        return Math.max(Math.min(low, high), Math.min(high, value));
    }

    private static Point head(Pose pose) {
        return pose.at(0).add(pose.at(7)).add(pose.at(8)).times(1.0 / 3);
    }

    static String signed(double value) {
        return String.format(Locale.US, "%+.1f", Math.rint(value * 10) == 0 ? 0.0 : value);
    }

    private float x(Point p) { return box.left + (float) p.x() * box.width(); }
    private float y(Point p) { return box.top + (float) p.y() * box.height(); }

    private double pixelLength(Point a, Point b) {
        return Math.hypot(x(a) - x(b), y(a) - y(b));
    }

    private Shape adjusted(Guide guide, Shape geometry, boolean editable) {
        GuideEdits.Offset offset = options.guideOffsets[guide.ordinal()];
        Shape shape = offset == null ? geometry : offset.apply(geometry);
        if (editable && selectedGuide != null) {
            if (selectedGuide.first() == guide) selectedShape = shape;
            if (selectedGuide.second() == guide) secondShape = shape;
        }
        return shape;
    }

    private void guideVertical(Guide guide, double x, double top, double bottom) {
        guideLine(guide, new Point(x, top), new Point(x, bottom), true, false, false);
    }

    private void guideLine(Guide guide, Point a, Point b, boolean dashed, boolean label, boolean verticalBasis) {
        Shape shape = adjusted(guide, new Shape(a, b, 0), true);
        line(shape.start(), shape.end(), options.colors[guide.line], dashed, label, verticalBasis,
                options.thicknesses[guide.line], guide == Guide.SHOULDERS);
    }

    private void guideCircle(Guide guide, Point center, double radius, boolean dashed) {
        guideCircle(guide, center, radius, dashed, !dashed);
    }

    private void guideCircle(Guide guide, Point center, double radius, boolean dashed, boolean editable) {
        Shape shape = adjusted(guide, new Shape(center, null, radius), editable);
        circleStroke(guide, dashed);
        drawCircle(shape);
    }

    private void circleStroke(Guide guide, boolean dashed) {
        stroke(options.colors[guide.line], dashed, options.thicknesses[guide.line]);
        if (dashed && (guide == Guide.HEAD || guide == Guide.PELVIS)) {
            paint.setStrokeWidth(paint.getStrokeWidth() + strokeScale);
        }
    }

    private void drawCircle(Shape shape) {
        canvas.drawCircle(x(shape.start()), y(shape.start()), (float) (shape.radius() * box.width()), paint);
    }

    private float strokeWidth(boolean dashed, int thickness) {
        return dashed ? Math.max(.75f, thickness * strokeScale * .50f) : Math.max(1.0f, thickness * strokeScale);
    }

    private void stroke(int color, boolean dashed, int thickness) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth(dashed, thickness));
        paint.setColor(color);
        paint.setPathEffect(dashed ? dotPattern : null);
    }

    private void circle(Point p, double radius, int color, boolean dashed) {
        circle(p, radius, color, dashed, 3);
    }

    private void circle(Point p, double radius, int color, boolean dashed, int thickness) {
        stroke(color, dashed, thickness);
        canvas.drawCircle(x(p), y(p), (float) (radius * box.width()), paint);
    }

    private void line(Point a, Point b, int color, boolean dashed, boolean label, boolean verticalBasis) {
        line(a, b, color, dashed, label, verticalBasis, 3);
    }

    private void line(Point a, Point b, int color, boolean dashed, boolean label, boolean verticalBasis, int thickness) {
        line(a, b, color, dashed, label, verticalBasis, thickness, false);
    }

    private void line(Point a, Point b, int color, boolean dashed, boolean label, boolean verticalBasis,
                      int thickness, boolean labelAtRight) {
        stroke(color, dashed, thickness);
        canvas.drawLine(x(a), y(a), x(b), y(b), paint);
        if (!label || !options.angles) return;
        double dx = Math.abs(x(a) - x(b)), dy = Math.abs(y(a) - y(b));
        long degree = Math.round(Math.toDegrees(verticalBasis ? Math.atan2(dx, dy) : Math.atan2(dy, dx)));
        if (verticalBasis && (b.x() - a.x()) * options.targetDirection < 0) degree = -degree;
        if (labelAtRight) {
            Point right = a.x() >= b.x() ? a : b;
            float font = angleFont();
            float gap = Math.max(4, box.width() * .025f);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(font);
            float textWidth = paint.measureText(degree + "°");
            float tx = x(right) + gap;
            float ty = y(right) + font * .32f;
            if (tx + textWidth > box.right - 3) {
                tx = x(right) - textWidth - gap;
                ty = y(right) - gap;
            }
            angleText(degree, tx, ty, color);
        } else {
            angleText(degree, (x(a) + x(b)) / 2 + 5, (y(a) + y(b)) / 2 - 5, color);
        }
    }

    private float angleFont() {
        return Math.max(10, Math.min(box.width(), box.height()) * .042f);
    }

    void angleText(long degree, float x, float y, int color) {
        float font = angleFont();
        String value = degree + "°";
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(font);
        outlined(value, clamp(x, box.left + 3, box.right - paint.measureText(value) - 3),
                clamp(y, box.top + font, box.bottom - 3), font, color);
    }

    private void outlined(String value, float x, float y, float size, int color) {
        paint.setPathEffect(null);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2, size * .13f));
        paint.setColor(Color.BLACK);
        canvas.drawText(value, x, y, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawText(value, x, y, paint);
    }
}
