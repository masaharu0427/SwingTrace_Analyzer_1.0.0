package jp.golfswing.pcm;

import java.util.Locale;

record AnalysisTiming(long extractionNanos, long inferenceNanos, long setupNanos, long totalNanos,
                      long retryNanos, boolean sequential) {
    long otherNanos() {
        return totalNanos - extractionNanos - inferenceNanos - setupNanos - retryNanos;
    }

    String format(int frames, double fps, long durationUs, int width, int height) {
        String details = String.format(Locale.JAPAN,
                "%.2f秒の範囲・%.1f fps・%dコマ\n解析画像 %d × %d px\n読み出し方式　%s\n\n"
                        + "合計　%.2f 秒\nコマの取り出し　%.2f 秒\n骨格の推定　%.2f 秒\n"
                        + "モデルの準備　%.2f 秒\nその他（画像変換・P1〜P10算出など）　%.2f 秒",
                durationUs / 1_000_000.0, fps, frames, width, height,
                sequential ? "順次読み出し" : "互換モード", seconds(totalNanos),
                seconds(extractionNanos), seconds(inferenceNanos), seconds(setupNanos), seconds(otherNanos()));
        if (!sequential) details += String.format(Locale.JAPAN,
                "\n順次読み出しからの切替まで　%.2f 秒", seconds(retryNanos));
        return details;
    }

    private static double seconds(long nanos) {
        return nanos / 1_000_000_000.0;
    }
}
