package jp.golfswing.pcm;

final class PreviewZoom {
    private static final float MAX_SCALE = 4;
    private float scale = 1f;
    private float centerX = .5f, centerY = .5f;
    private float fitWidth, fitHeight, viewWidth, viewHeight;

    void layout(float viewWidth, float viewHeight, int imageWidth, int imageHeight) {
        this.viewWidth = viewWidth;
        this.viewHeight = viewHeight;
        float fit = Math.min(viewWidth / imageWidth, viewHeight / imageHeight);
        fitWidth = imageWidth * fit;
        fitHeight = imageHeight * fit;
        constrainCenter();
    }

    boolean enlarged() { return scale > 1f; }
    float left() { return viewWidth / 2 - centerX * width(); }
    float top() { return viewHeight / 2 - centerY * height(); }
    float width() { return fitWidth * scale; }
    float height() { return fitHeight * scale; }

    void reset() {
        scale = 1f;
        centerX = centerY = .5f;
    }

    void pinch(float fromX, float fromY, float toX, float toY, float ratio) {
        if (fitWidth <= 0 || fitHeight <= 0 || !Float.isFinite(ratio) || ratio <= 0) return;
        float x = (fromX - left()) / width();
        float y = (fromY - top()) / height();
        scale = Math.max(1f, Math.min(MAX_SCALE, scale * ratio));
        centerX = x - (toX - viewWidth / 2) / width();
        centerY = y - (toY - viewHeight / 2) / height();
        constrainCenter();
    }

    void pan(float dx, float dy) {
        if (!enlarged() || fitWidth <= 0 || fitHeight <= 0) return;
        centerX -= dx / width();
        centerY -= dy / height();
        constrainCenter();
    }

    private void constrainCenter() {
        centerX = constrain(centerX, viewWidth, width());
        centerY = constrain(centerY, viewHeight, height());
    }

    private static float constrain(float center, float view, float content) {
        if (content <= view) return .5f;
        float edge = view / (2 * content);
        return Math.max(edge, Math.min(1f - edge, center));
    }
}
