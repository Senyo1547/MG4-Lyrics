// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 MediaEngine.refresh and applySession.
package io.github.senyo1547.mg4lyrics;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import java.util.List;

/** Host owns access to active sessions. Call update once per second on the UI thread. */
public final class SessionLyrics {
    private final DiPlayLyrics decoder = new DiPlayLyrics();
    private final BluetoothLyrics bluetooth = new BluetoothLyrics();
    private LyricTimeline.Frame live = LyricTimeline.Frame.EMPTY;
    private MediaSession.Token token;
    private long pausedAt = -1, pausedTotal;
    private String source = "";

    private static String subtitle(MediaMetadata data) {
        CharSequence sub = data.getDescription().getSubtitle();
        return sub == null ? "" : sub.toString();
    }

    private static boolean active(PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** Returns null when the native media center or the empty state wins. */
    public static MediaController select(List<MediaController> sessions,
                                         boolean hasNativeTrack, boolean keepNativePaused) {
        if (sessions == null || (hasNativeTrack && keepNativePaused)) return null;
        MediaController best = null;
        int bestScore = 0;
        for (MediaController c : sessions) {
            if ("com.zone.service.mediacenter".equals(c.getPackageName())) continue;
            MediaMetadata m = c.getMetadata();
            if (m == null) continue;
            String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
            boolean playing = active(c.getPlaybackState());
            if (!playing && (hasNativeTrack || title == null || title.isEmpty())) continue;
            int score = playing ? 10 : 3;
            if (!subtitle(m).isEmpty()) score += playing ? 5 : 1;
            if (score > bestScore) {
                best = c;
                bestScore = score;
            }
        }
        return best;
    }

    private long clock(long now) {
        return (pausedAt < 0 ? now : pausedAt) - pausedTotal;
    }

    public void update(MediaController controller) {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        if (m == null || !controller.getSessionToken().equals(token)) {
            decoder.reset();
            bluetooth.reset();
            live = LyricTimeline.Frame.EMPTY;
            pausedAt = -1;
            pausedTotal = 0;
            token = null;
            source = "";
        }
        if (m == null) return;
        token = controller.getSessionToken();
        source = controller.getPackageName();
        long now = SystemClock.elapsedRealtime();
        PlaybackState playback = controller.getPlaybackState();
        if (!active(playback)) {
            if (pausedAt < 0) pausedAt = now;
        } else if (pausedAt >= 0) {
            pausedTotal += now - pausedAt;
            pausedAt = -1;
        }
        String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null || title.isEmpty()) title = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null || artist.isEmpty()) artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        if ("com.android.bluetooth".equals(source)) {
            String label = artist == null || artist.isEmpty() ? subtitle(m) : artist;
            live = bluetooth.update(title, label, m.getLong(MediaMetadata.METADATA_KEY_DURATION),
                    playback == null ? -1 : playback.getPosition(), clock(now));
            if (!live.text.isEmpty()) {
                decoder.update(source, label, "", "", "", clock(now));
                return;
            }
        } else {
            bluetooth.reset();
            live = LyricTimeline.Frame.EMPTY;
        }
        decoder.update(source, title, subtitle(m), artist,
                m.getString(MediaMetadata.METADATA_KEY_ALBUM), clock(now));
    }

    public String source() { return source; }
    public String title() { return decoder.title(); }
    public String artist() { return decoder.artist(); }
    public LyricTimeline.Frame frame() {
        return live.text.isEmpty() ? decoder.at(clock(SystemClock.elapsedRealtime())) : live;
    }
}
