package io.github.senyo1547.mg4lyrics;

import java.util.Arrays;
import java.util.Collections;
import io.github.senyo1547.mg4lyrics.LyricTimeline.Line;

public final class LyricsTest {
    private static int checks;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }
    public static void main(String[] args) {
        LyricTimeline t = new LyricTimeline(Arrays.asList(
                new Line("Demo - Sample", 0), new Line("作词：Test", 50),
                new Line(" ", 123), new Line("B", 3000), new Line("A", 1000)),
                "Demo", "Sample");
        check(t.size() == 2, "header, credit and blank");
        check(t.at(999).text.isEmpty(), "before first");
        check(t.at(1000).text.equals("A"), "first");
        check(t.at(2000).fraction == .5f, "half");
        check(t.at(3000).text.equals("B"), "boundary");
        check(t.at(5000).fraction == .5f, "last");
        check(t.at(9000).fraction == 1, "end");
        check(t.at(1500).fraction == .25f, "seek back");
        check(t.at(2000).scrollOffset(200, 100) == 55, "scroll");
        check(t.at(2000).scrollOffset(50, 100) == 0, "fits");
        check(t.at(9000).scrollOffset(200, 100) == 100, "clamp");
        check(new LyricTimeline(Collections.emptyList(), "", "").at(10).text.isEmpty(), "empty");
        DiPlayLyrics d = new DiPlayLyrics();
        String pkg = DiPlayLyrics.PACKAGE;
        d.update(pkg, "A", "Demo", "Demo", "Sample", 0);
        check(d.lyricMode() && d.title().equals("Demo") && d.artist().equals("Sample"), "mapping");
        check(d.at(1500).fraction == .5f, "initial duration");
        d.update(pkg, "B", "Demo", "Demo", "Sample", 2000);
        check(d.at(3000).fraction == .5f, "estimate");
        d.update(pkg, "B", "Demo", "Demo", "Sample", 3000);
        check(d.at(3000).fraction == .5f, "same line");
        d.update(pkg, "作曲：Test", "Next", "Next", "Sample", 4000);
        check(d.at(4000).text.isEmpty(), "clear stale line");
        d.update(pkg, "Track", "Artist", "Artist", "Record", 5000);
        d.update(pkg, "Track", "Artist", "Artist", "Record", 7500);
        check(!d.lyricMode() && d.title().equals("Track") && d.at(7500).text.isEmpty(), "normal");
        d.update(pkg, "C", "Artist", "Artist", "Record", 8100);
        check(d.at(8100).text.equals("C"), "late change");
        d.update("com.android.bluetooth", "Title", "Artist", "Artist", "Record", 9000);
        check(d.at(9000).text.isEmpty() && d.title().equals("Title"), "bluetooth");
        d.update(pkg, null, null, null, null, 10000);
        check(d.at(10000).text.isEmpty(), "null fields");
        System.out.println("PASS " + checks + " checks");
    }
}
