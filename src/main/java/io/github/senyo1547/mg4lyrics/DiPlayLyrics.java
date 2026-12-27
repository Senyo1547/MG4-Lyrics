// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 MediaEngine.applySession.
package io.github.senyo1547.mg4lyrics;

/** Feed one active session, on one thread. Use a monotonic clock for all calls. */
public final class DiPlayLyrics {
    public static final String PACKAGE = "com.shihab.diplay";
    private String key = "", previous = "", line = "", guess = "";
    private String title = "", artist = "";
    private long since, lineAt, duration = 3000;
    private boolean changing, lyricMode;

    public void reset() {
        key = previous = line = guess = title = artist = "";
        since = lineAt = 0;
        duration = 3000;
        changing = lyricMode = false;
    }

    private static String clean(String s) { return s == null ? "" : s.trim(); }

    /** TITLE, description subtitle, ARTIST and ALBUM from MediaMetadata. */
    public void update(String pkg, String rawTitle, String subtitle,
                       String rawArtist, String album, long now) {
        String current = clean(rawTitle);
        String sub = clean(subtitle);
        String singer = clean(rawArtist);
        String record = clean(album);
        if (!PACKAGE.equals(pkg) || sub.isEmpty()) {
            reset();
            title = current;
            artist = singer.isEmpty() ? sub : singer;
            return;
        }
        if (!key.equals(sub)) {
            reset();
            key = sub;
            since = now;
            previous = current;
        } else if (!current.isEmpty() && !previous.isEmpty() && !current.equals(previous)) {
            changing = true;
        }
        if (!current.isEmpty()) previous = current;
        lyricMode = changing || now - since < 2500;
        if (!lyricMode) {
            title = current;
            artist = singer.isEmpty() ? sub : singer;
            line = "";
            duration = 3000;
            return;
        }
        if (current.startsWith("曲：") || current.startsWith("曲:"))
            guess = current.substring(2).trim();
        title = sub;
        artist = !record.isEmpty() && !record.equals(sub) ? record
                : !singer.isEmpty() && !singer.equals(sub) ? singer
                : !guess.isEmpty() ? guess : "CarPlay";
        if (LyricTimeline.skip(current, title, artist, true) || current.equals(line)) return;
        long gap = now - lineAt;
        if (!line.isEmpty() && gap > 800 && gap < 9000) duration = gap;
        lineAt = now;
        line = current;
    }

    public String title() { return title; }
    public String artist() { return artist; }
    public boolean lyricMode() { return lyricMode; }

    public LyricTimeline.Frame at(long now) {
        return line.isEmpty() ? LyricTimeline.Frame.EMPTY
                : new LyricTimeline.Frame(line, (now - lineAt) / (float) duration);
    }
}
