package jp.golfswing.swingtrace;

import java.util.Arrays;

final class VisibleStopTest {
    static final int W = 720, H = 1280;
    static final double FPS = 30;
    static Track.Sample missing() { return new Track.Sample(null, Track.Kind.MISSING, true); }
    static Track.Sample head(float x, float y, int direction) {
        return new Track.Sample(new Track.Point(direction > 0 ? x : 1-x, y), Track.Kind.HEAD, false);
    }
    static Track.Sample[] base(int direction) {
        Track.Sample[] rows = new Track.Sample[40];
        Arrays.fill(rows, missing());
        rows[2] = head(.3f,.18f,direction);
        rows[9] = head(.7f,.8f,direction);
        rows[10] = head(.75f,.85f,direction);
        return rows;
    }
    static Track.Timing timing(Track.Sample[] rows) {
        return new Track.Timing(2,39,10,rows[10].point(),10);
    }
    static void check(boolean b, String m) { if (!b) throw new AssertionError(m); }
    static void run(int direction) {
        var rows = base(direction);
        // First gap is speed-related: the head is still low when recovered.
        rows[17] = head(.8f,.81f,direction);
        rows[18] = head(.78f,.69f,direction);
        rows[19] = head(.74f,.62f,direction);
        rows[28] = head(.35f,.25f,direction);
        rows[39] = head(.2f,.3f,direction);
        var stop = Track.visibleStop(rows,timing(rows),FPS,W,H);
        check(stop.end()==19 && !stop.inferred(),"Stop on first impact gap: "+stop);
        var curve = Track.visibleCurve(rows,stop,FPS,W,H);
        check(curve[12].point()!=null && curve[20].point()==null,"Gap or draw range incorrect");
        check(rows[12].point()==null,"Source mutated");
        // Continuous dropout across bottom and occlusion; no exact body position known.
        rows = base(direction);
        rows[29] = head(.31f,.25f,direction);
        rows[39] = head(.25f,.28f,direction);
        stop = Track.visibleStop(rows,timing(rows),FPS,W,H);
        check(stop.end()>10 && stop.end()<29 && stop.inferred() && stop.uncertain(),"Inferred stop incorrect: "+stop);
        curve = Track.visibleCurve(rows,stop,FPS,W,H);
        check(curve[stop.end()].point()!=null && curve[stop.end()+1].point()==null,"Inferred endpoint not rendered");
        check(Track.follow(rows,FPS,W,H)[28].point()!=null,"Full range lost");
        // Explicit exclusion is not interpolated.
        rows[13] = new Track.Sample(null,Track.Kind.EXCLUDED,false);
        stop = Track.visibleStop(rows,timing(rows),FPS,W,H);
        check(stop.end()==12 && !stop.inferred(),"Exclusion ignored");
        check(Track.visibleCurve(rows,stop,FPS,W,H)[13].point()==null,"Excluded filled");
        // No usable motion timing: don't invent an occlusion.
        check(Track.visibleStop(rows,new Track.Timing(-1,39,-1,null,-1),FPS,W,H).uncertain(),"Uncertain timing");
    }
    public static void main(String[] args) {
        run(1); run(-1);
        System.out.println("Visible-stop regression tests: OK (both directions)");
    }
}
