package jp.golfswing.pcm;

import java.util.Arrays;

final class SwingMath {
    static final String[] NAMES = {"アドレス", "テイクバック", "ハーフウェイバック", "トップ",
            "切り返し", "デリバリー", "インパクト", "フォロー", "ハイフォロー", "フィニッシュ"};
    static final String[] PROFILES = {"男性アイアン", "女性アイアン", "男性ドライバー", "女性ドライバー"};
    static final double[][][] RANGES = {
            {{-3.3, .3}, {-4.3, .3}, {-2.5, 2.5}, {3.3, 8.4}, {7.6, 12.7}, {9.4, 15.0}, {10.9, 16.5}},
            {{-3.0, .5}, {-3.8, .8}, {-2.3, 1.3}, {2.0, 6.6}, {5.8, 10.4}, {6.9, 11.9}, {7.6, 12.7}},
            {{-5.6, -1.5}, {-6.3, -1.8}, {-4.3, 1.3}, {1.5, 8.1}, {5.3, 13.5}, {7.1, 15.7}, {8.6, 18.3}},
            {{-5.1, -1.5}, {-5.8, -1.8}, {-4.6, -.5}, {1.0, 5.1}, {4.6, 9.7}, {5.6, 11.7}, {6.4, 14.0}}
    };

    record Point(double x, double y) {
        Point add(Point other) { return new Point(x + other.x, y + other.y); }
        Point minus(Point other) { return new Point(x - other.x, y - other.y); }
        Point times(double weight) { return new Point(x * weight, y * weight); }
        double norm() { return Math.hypot(x, y); }
        boolean valid() { return x >= 0 && x <= 1 && y >= 0 && y <= 1; }
    }

    record Pose(Point[] points, float[] visibility) {
        Point at(int index) { return points[index]; }
        Point middle(int a, int b) { return at(a).add(at(b)).times(.5); }
        double confidence(int a, int b) { return Math.min(visibility[a], visibility[b]); }
        boolean visible(int i) { return visibility[i] >= .55f && at(i).valid(); }
    }

    record Detection(int[] frames, String message) {}
    private record Anchor(double score, int setup, int top, int strike) {}
    private record Candidate(Anchor anchor, int from, double[] height, double[] speed) {}

    private SwingMath() {}

    static int round(double value) { return (int) Math.rint(value); }

    static boolean movePhase(int[] phases, int selected, int requested, int frameCount) {
        int last = frameCount - (phases.length - selected);
        int next = Math.max(selected, Math.min(last, requested));
        if (phases[selected] == next) return false;
        phases[selected] = next;
        // Preserve the sequence while moving only the markers that would overlap.
        for (int i = selected - 1; i >= 0 && phases[i] >= phases[i + 1]; i--) {
            phases[i] = phases[i + 1] - 1;
        }
        for (int i = selected + 1; i < phases.length && phases[i] <= phases[i - 1]; i++) {
            phases[i] = phases[i - 1] + 1;
        }
        return true;
    }

    static Point[] pelvis(Pose[] poses, double fps, double aspect) {
        Point[] center = new Point[poses.length];
        for (int i = 0; i < poses.length; i++) {
            Pose pose = poses[i];
            if (pose != null && pose.visible(23) && pose.visible(24)) center[i] = pose.middle(23, 24);
        }

        if (fps >= 24) {
            Point[] corrected = center.clone();
            for (int i = 1; i < center.length - 1; i++) {
                Point left = center[i - 1], now = center[i], right = center[i + 1];
                if (left == null || now == null || right == null) continue;
                Point mid = left.add(right).times(.5);
                double x = rejectJump(now.x, left.x, right.x, aspect) ? mid.x : now.x;
                double y = rejectJump(now.y, left.y, right.y, 1) ? mid.y : now.y;
                corrected[i] = new Point(x, y);
            }
            center = corrected.clone();
            for (int i = 1; i < center.length - 1; i++) {
                if (corrected[i - 1] == null || corrected[i] == null || corrected[i + 1] == null) continue;
                double weight = .20 + .35 * (1 - poses[i].confidence(23, 24));
                Point mid = corrected[i - 1].add(corrected[i + 1]).times(.5);
                center[i] = interpolate(corrected[i], mid, weight);
            }
        }
        bridge(center, Math.max(1, round(.13 * fps)));
        return center;
    }

    static Point[] kneeTrack(Pose[] poses, int landmark, double fps, double aspect) {
        Point[] points = new Point[poses.length];
        int first = -1, last = -1;
        for (int i = 0; i < poses.length; i++) {
            if (poses[i] == null || !poses[i].visible(landmark)) continue;
            points[i] = poses[i].at(landmark);
            if (first < 0) first = i;
            last = i;
        }
        // Keep the short-gap interpolation for reliable observations.
        bridge(points, Math.max(1, round(fps * .35)));
        int hip = landmark - 2, ankle = landmark + 2;
        for (int i = 0; i < points.length; i++) {
            if (points[i] == null && supportedKnee(poses[i], landmark, hip, ankle, aspect)) {
                points[i] = poses[i].at(landmark);
            }
        }

        if (first >= 0) {
            int edgeFrames = Math.max(1, round(fps * .10));
            for (int i = Math.max(0, first - edgeFrames); i < first; i++) {
                if (points[i] == null) points[i] = points[first];
            }
            for (int i = last + 1; i < Math.min(points.length, last + 1 + edgeFrames); i++) {
                if (points[i] == null) points[i] = points[last];
            }
        }
        return points;
    }

    private static boolean supportedKnee(Pose pose, int knee, int hip, int ankle, double aspect) {
        if (pose == null || pose.visibility()[knee] < .20f || pose.confidence(hip, ankle) < .45
                || !pose.at(knee).valid() || !pose.at(hip).valid() || !pose.at(ankle).valid()) return false;

        // Visibility can drop even while the model still estimates a coherent position.
        // Use that position only if it agrees with the same leg's hip and ankle.
        Point axis = pose.at(ankle).minus(pose.at(hip));
        Point offset = pose.at(knee).minus(pose.at(hip));
        double ax = axis.x() * aspect, ay = axis.y(), kx = offset.x() * aspect, ky = offset.y();
        double squaredLength = ax * ax + ay * ay;
        if (squaredLength < .001) return false;
        double progress = (ax * kx + ay * ky) / squaredLength;
        double lateral = Math.abs(ax * ky - ay * kx) / squaredLength;
        return progress >= .12 && progress <= .92 && lateral <= .55;
    }

    private static boolean rejectJump(double value, double left, double right, double scale) {
        return Math.abs(value - (left + right) / 2) * scale > Math.max(.006, .75 * Math.abs(right - left) * scale);
    }

    private static Point interpolate(Point a, Point b, double fraction) {
        return a.add(b.minus(a).times(fraction));
    }

    private static void bridge(Point[] sequence, int maxGap) {
        int last = -1;
        for (int i = 0; i < sequence.length; i++) {
            if (sequence[i] == null) continue;
            if (last >= 0 && i - last <= maxGap + 1) {
                for (int j = last + 1; j < i; j++) {
                    sequence[j] = interpolate(sequence[last], sequence[i], (double) (j - last) / (i - last));
                }
            }
            last = i;
        }
    }

    static double[] displacement(Point reference, Point current, double scale, int width, int height) {
        if (reference == null || current == null) return null;
        return new double[] {(current.x - reference.x) * width * scale, (reference.y - current.y) * height * scale};
    }

    static Boolean withinRange(int profile, int phase, double cm) {
        if (phase < 1 || phase > 7 || !Double.isFinite(cm)) return null;
        double[] bounds = RANGES[profile][phase - 1];
        double rounded = Math.rint(cm * 10) / 10;
        return rounded >= bounds[0] && rounded <= bounds[1];
    }

    static Detection detect(Pose[] poses, double fps, double aspect, boolean leftHanded) {
        int n = poses.length;
        int[] fallback = new int[10];
        for (int i = 0; i < 10; i++) fallback[i] = round((n - 1) * i / 9.0);
        Detection manual = new Detection(fallback, "自動推定できませんでした。P1〜P10を手動で合わせてください。");
        Point[][] tracks = new Point[5][n];
        boolean[] observed = new boolean[n];
        double[] torsoLengths = new double[n];
        int torsoCount = 0;
        for (int i = 0; i < n; i++) {
            Pose pose = poses[i];
            if (pose == null || Math.max(pose.visibility[15], pose.visibility[16]) < .35f) continue;
            double left = Math.max(.20, pose.visibility[15]), right = Math.max(.20, pose.visibility[16]);
            Point wrist = pose.at(15).times(left).add(pose.at(16).times(right)).times(1 / (left + right));
            Point hip = pose.middle(23, 24), shoulders = pose.middle(11, 12);
            if (!wrist.valid() || !hip.valid() || !shoulders.valid()) continue;
            tracks[0][i] = stretch(wrist, aspect);
            tracks[1][i] = stretch(hip, aspect);
            tracks[2][i] = stretch(shoulders, aspect);
            double torso = tracks[1][i].minus(tracks[2][i]).norm();
            if (torso > .03) torsoLengths[torsoCount++] = torso;
            observed[i] = true;
            for (int arm = 0; arm < 2; arm++) {
                int side = leftHanded ? 1 - arm : arm;
                int shoulder = 11 + side, hand = 15 + side;
                if (pose.at(shoulder).valid() && pose.at(hand).valid() && pose.confidence(shoulder, hand) >= .40) {
                    tracks[3 + arm][i] = stretch(pose.at(hand).minus(pose.at(shoulder)), aspect);
                }
            }
        }
        if (torsoCount == 0) return manual;
        double scale = percentile(torsoLengths, 0, torsoCount, .5);
        int maxGap = Math.max(1, round(.10 * fps)), radius = Math.max(1, round(.025 * fps));
        for (int i = 0; i < tracks.length; i++) {
            bridge(tracks[i], maxGap);
            tracks[i] = smooth(tracks[i], radius, scale);
        }

        Candidate best = null;
        for (int first = 0; first < n;) {
            if (tracks[0][first] == null) { first++; continue; }
            int end = first;
            while (end < n && tracks[0][end] != null) end++;
            if (end - first >= 10) {
                Point[] wrist = Arrays.copyOfRange(tracks[0], first, end);
                Point[] relative = new Point[wrist.length];
                double[] height = new double[wrist.length], speed = new double[wrist.length];
                for (int i = 0; i < wrist.length; i++) {
                    relative[i] = wrist[i].minus(tracks[1][first + i]);
                    height[i] = -relative[i].y;
                }
                for (int i = 0; i < wrist.length; i++) {
                    int a = Math.max(0, i - 1), b = Math.min(wrist.length - 1, i + 1);
                    speed[i] = relative[b].minus(relative[a]).norm() * fps / (b - a);
                }
                Anchor anchor = anchors(wrist, height, speed, fps);
                if (anchor != null && (best == null || anchor.score > best.anchor.score)) {
                    best = new Candidate(anchor, first, height, speed);
                }
            }
            first = end;
        }
        if (best == null) return manual;

        int setup = best.anchor.setup, top = best.anchor.top, strike = best.anchor.strike;
        double[] height = best.height, speed = best.speed;
        int followLimit = Math.min(round(5 * fps), Math.max(round(1.1 * fps), 7 * (strike - top)));
        int postEnd = Math.min(height.length, strike + Math.max(8, followLimit));
        if (postEnd <= strike + 1) return manual;
        int crest = strike + 1;
        for (int i = crest + 1; i < postEnd; i++) if (height[i] > height[crest]) crest = i;
        if (crest < strike + 3) return manual;
        int hold = Math.max(2, round(.15 * fps)), finish = crest;
        boolean[] review = {true};
        for (int i = Math.max(strike + 3, crest - hold + 1); i <= postEnd - hold; i++) {
            boolean steady = true;
            for (int j = i; j < i + hold; j++) steady &= speed[j] < .8 && height[j] >= height[crest] - .30;
            if (steady) { finish = i; review[0] = false; break; }
        }
        double[] lead = armLevel(tracks[3], best.from, height.length);
        double[] trail = armLevel(tracks[4], best.from, height.length);
        int p3 = pick(best, observed, setup + 2, top - 1, lead, setup + .70 * (top - setup), .22, review);
        int p5 = pick(best, observed, top + 1, strike - 2, lead, top + .35 * (strike - top), .22, review);
        int p2 = pick(best, observed, setup + 1, p3 - 1, height, (setup + p3) / 2.0, Double.POSITIVE_INFINITY, review);
        int p6 = pick(best, observed, p5 + 1, strike - 1, height, (p5 + strike) / 2.0, Double.POSITIVE_INFINITY, review);
        int p9 = pick(best, observed, strike + 2, Math.min(finish - 1, Math.max(strike + 2, crest)),
                trail, strike + .62 * (finish - strike), .22, review);
        int p8 = pick(best, observed, strike + 1, p9 - 1, height, (strike + p9) / 2.0, Double.POSITIVE_INFINITY, review);
        int[] frames = {setup, p2, p3, top, p5, p6, strike, p8, p9, finish};
        for (int i = 0; i < frames.length; i++) {
            frames[i] += best.from;
            review[0] |= !observed[frames[i]];
        }
        return new Detection(frames, review[0] ? "自動推定しました。ずれがあるコマを調整してください。" : "P1〜P10を自動推定しました。");
    }

    private static Point stretch(Point point, double aspect) {
        return new Point(point.x * aspect, point.y);
    }

    private static Point[] smooth(Point[] source, int radius, double scale) {
        Point[] result = new Point[source.length];
        for (int start = 0; start < source.length;) {
            if (source[start] == null) { start++; continue; }
            int end = start;
            while (end < source.length && source[end] != null) end++;
            for (int i = start; i < end; i++) {
                Point sum = new Point(0, 0);
                int total = 0;
                for (int offset = -radius; offset <= radius; offset++) {
                    int weight = radius + 1 - Math.abs(offset);
                    int sample = Math.max(start, Math.min(end - 1, i + offset));
                    sum = sum.add(source[sample].times(weight));
                    total += weight;
                }
                result[i] = sum.times(1 / (scale * total));
            }
            start = end;
        }
        return result;
    }

    private static Anchor anchors(Point[] wrist, double[] height, double[] speed, double fps) {
        Anchor best = null;
        for (int top = 3; top <= height.length - 7; top++) {
            if (height[top] < height[top - 1] || height[top] <= height[top + 1] || height[top] <= .35) continue;
            int earliest = Math.max(0, top - round(6 * fps));
            int lastLow = top - 3;
            while (lastLow >= earliest && height[lastLow] >= .20) lastLow--;
            if (lastLow < earliest) continue;
            int firstLow = lastLow;
            while (firstLow > earliest && height[firstLow - 1] < .20) firstLow--;
            double baseline = percentile(height, firstLow, lastLow + 1, .30);
            int setup = lastLow;
            while (setup > firstLow && (height[setup] > baseline + .13 || speed[setup] > .85)) setup--;
            double rise = height[top] - height[setup];
            if (rise < .58 || top - setup < Math.max(3, round(.12 * fps))) continue;
            int limit = Math.min(round(3 * fps), Math.max(round(.65 * fps), top - setup));
            for (int strike = top + 3; strike < Math.min(height.length - 3, top + limit); strike++) {
                if (height[strike] >= height[strike - 1] || height[strike] > height[strike + 1]
                        || height[strike] >= .25 || height[top] - height[strike] < .55) continue;
                int end = Math.min(height.length, strike + Math.max(5, Math.min(round(2.5 * fps), (strike - top) * 3)));
                double follow = height[strike + 1];
                for (int j = strike + 2; j < end; j++) follow = Math.max(follow, height[j]);
                double followRise = follow - height[strike];
                if (followRise < .45) continue;
                double attack = percentile(speed, top, strike + 1, .80);
                double release = percentile(speed, strike, end, .80);
                double score = Math.min(rise, 2.5) + Math.min(followRise, 2.5)
                        + .40 * Math.log1p(attack) + .30 * Math.log1p(release)
                        - .8 * wrist[strike].minus(wrist[setup]).norm() - .30 * (strike - top) / fps;
                if (best == null || score > best.score) best = new Anchor(score, setup, top, strike);
            }
        }
        return best;
    }

    private static double percentile(double[] samples, int from, int end, double percentile) {
        double[] sorted = Arrays.copyOfRange(samples, from, end);
        Arrays.sort(sorted);
        double position = (sorted.length - 1) * percentile;
        int bottom = (int) position, top = (int) Math.ceil(position);
        return sorted[bottom] + (sorted[top] - sorted[bottom]) * (position - bottom);
    }

    private static double[] armLevel(Point[] arm, int first, int length) {
        double[] result = new double[length];
        for (int i = 0; i < length; i++) {
            Point vector = arm[first + i];
            result[i] = vector == null ? Double.NaN : vector.y / Math.max(.25, vector.norm());
        }
        return result;
    }

    private static int pick(Candidate swing, boolean[] observed, int lo, int hi,
                            double[] error, double expected, double maxError, boolean[] review) {
        int chosen = Math.max(lo, Math.min(hi, (int) Math.ceil(expected - .5)));
        double best = Double.POSITIVE_INFINITY;
        for (int frame = lo; frame <= hi; frame++) {
            if (!Double.isFinite(error[frame])) continue;
            double cost = Math.abs(error[frame]) + .12 * Math.abs(frame - expected) / Math.max(1, hi - lo);
            if (!observed[swing.from + frame]) cost += .10;
            if (cost < best) { chosen = frame; best = cost; }
        }
        if (!Double.isFinite(best) || Math.abs(error[chosen]) > maxError) review[0] = true;
        return chosen;
    }
}
