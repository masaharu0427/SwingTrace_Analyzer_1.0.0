package jp.golfswing.pcm;

import static jp.golfswing.pcm.SwingMath.Point;

final class GuideEdits {
    enum Guide {
        HEAD("頭の円（P1で一括調整）", 0),
        TORSO("胸と腰の中心線", 1),
        SHOULDERS("両肩のライン", 2),
        RIGHT_ANKLE("右足首の垂線", 3),
        LEFT_ANKLE("左足首の垂線", 3),
        BOTH_ANKLES("両足首の垂線", 3),
        HIP_REFERENCE("腰の基準線", 4),
        PELVIS("骨盤中心の円", 5),
        RIGHT_KNEE("右ひざの円", 6),
        LEFT_KNEE("左ひざの円", 6),
        BOTH_KNEES("両ひざ", 6),
        RIGHT_LEG("右脚外側のP1基準線", 7),
        HIP_KNEE("腰の中心〜右ひざの中心", 8),
        SHAFT_PLANE("シャフトプレーン", 9),
        REAR_VERTICAL("垂直基準線", 10);

        final String label;
        final int line;

        Guide(String label, int line) {
            this.label = label;
            this.line = line;
        }

        boolean supports(boolean front) {
            return switch (this) {
                case RIGHT_ANKLE, LEFT_ANKLE, BOTH_ANKLES, RIGHT_LEG, RIGHT_KNEE, LEFT_KNEE, BOTH_KNEES -> front;
                case HIP_KNEE, SHAFT_PLANE, REAR_VERTICAL -> !front;
                default -> true;
            };
        }

        boolean shownAtPhase(boolean front, int phase) {
            return switch (this) {
                case SHOULDERS -> front ? phase == 0 || phase == 1 : phase == 3 || phase == 6 || phase == 7 || phase == 8;
                case HIP_KNEE, REAR_VERTICAL -> phase == 0;
                default -> true;
            };
        }

        boolean editableAtPhase(boolean front, int phase) {
            return shownAtPhase(front, phase) && (this != HEAD || phase == 0);
        }

        String label(boolean front) {
            if (front) return label;
            return switch (this) {
                case TORSO -> "胸と骨盤の中心線";
                case HIP_REFERENCE -> "ヒップライン";
                case PELVIS -> "骨盤中心の動き（円）";
                default -> label;
            };
        }

        boolean selectable() {
            return this != RIGHT_ANKLE && this != LEFT_ANKLE && this != RIGHT_KNEE && this != LEFT_KNEE;
        }

        Guide first() {
            return switch (this) {
                case BOTH_KNEES -> RIGHT_KNEE;
                case BOTH_ANKLES -> RIGHT_ANKLE;
                default -> this;
            };
        }

        Guide second() {
            return switch (this) {
                case BOTH_KNEES -> LEFT_KNEE;
                case BOTH_ANKLES -> LEFT_ANKLE;
                default -> null;
            };
        }

        boolean vertical() {
            return this == RIGHT_ANKLE || this == LEFT_ANKLE || this == BOTH_ANKLES || this == HIP_REFERENCE || this == REAR_VERTICAL;
        }
    }

    enum Handle { MOVE, START, END, RADIUS }

    record Shape(Point start, Point end, double radius) {
        boolean circle() { return end == null; }
        Point center() { return circle() ? start : start.add(end).times(.5); }
    }

    private static final Point ZERO = new Point(0, 0);
    static final Offset NONE = new Offset(ZERO, ZERO, 0);

    record Offset(Point start, Point end, double radius) {
        Shape apply(Shape shape) {
            Point a = shape.start.add(start);
            if (shape.circle()) return new Shape(a, null, Math.max(.009, Math.min(.40, shape.radius + radius)));
            return new Shape(a, shape.end.add(end), 0);
        }

        Offset drag(Guide guide, Handle handle, Shape visible, Point delta) {
            return switch (handle) {
                case MOVE -> {
                    Point a = visible.start;
                    Point b = visible.circle() ? a : visible.end;
                    Point movement = new Point(
                            limitDelta(delta.x(), Math.min(a.x(), b.x()), Math.max(a.x(), b.x())),
                            limitDelta(delta.y(), Math.min(a.y(), b.y()), Math.max(a.y(), b.y())));
                    yield new Offset(start.add(movement), end.add(movement), radius);
                }
                case START -> new Offset(start.add(endpointDelta(guide, visible.start, delta)), end, radius);
                case END -> new Offset(start, end.add(endpointDelta(guide, visible.end, delta)), radius);
                case RADIUS -> new Offset(start, end, radius
                        + Math.max(.009, Math.min(.40, visible.radius + delta.x())) - visible.radius);
            };
        }
    }

    private static Point endpointDelta(Guide guide, Point point, Point delta) {
        return new Point(guide.vertical() ? 0 : limitDelta(delta.x(), point.x(), point.x()),
                limitDelta(delta.y(), point.y(), point.y()));
    }

    private static double limitDelta(double value, double min, double max) {
        double low = Math.min(0, -min);
        double high = Math.max(0, 1 - max);
        return Math.max(low, Math.min(high, value));
    }

    private GuideEdits() {}
}
