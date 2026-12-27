// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 McLive. Worker-owned binding and per-track callbacks.
package io.github.senyo1547.mg4lyrics;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import io.github.senyo1547.mg4lyrics.LyricTimeline.Line;
import java.util.List;

/** Create one instance per listening period. Close it when the host stops. */
public final class MediaCenterLyrics implements AutoCloseable {
    private static final String TAG = "DSHCP-MC";
    private static final String DESC = "com.zone.api.mediacenter.IMediaService";
    private static final String PKG = "com.zone.service.mediacenter";
    private static final String CLS = "com.zone.service.mediacenter.MediaCenterService";
    private static final String CB_CTRL = "com.zone.api.mediacenter.callback.IMediaControllerListener";
    private static final String CB_LRC_KUWO = "com.zone.api.mediacenter.callback.kuwo.IMusicLycListener";
    private static final String CB_LRC_QQ = "com.zone.api.mediacenter.callback.qqmusic.IQQMusicLyricListener";
    private static final int REGISTER = 15, UNREGISTER = 16, CURRENT = 21, LYRICS = 26;

    public static final class State {
        public final String kind, title, artist;
        public final LyricTimeline timeline;
        private final long position, at;
        private final LyricTimeline.Frame live;

        private State(Track song, LyricTimeline lines, long ms, long timestamp) {
            this(song, lines, ms, timestamp, LyricTimeline.Frame.EMPTY);
        }

        private State(Track song, LyricTimeline lines, long ms, long timestamp,
                      LyricTimeline.Frame live) {
            this.live = live;
            kind = song == null ? "" : song.kind;
            title = song == null ? "" : live.text.isEmpty() ? song.title : song.artist;
            artist = song == null || !live.text.isEmpty() ? "" : song.artist;
            timeline = lines;
            position = ms;
            at = timestamp;
        }

        /** Supply -1 if the host has no alternate position. */
        public LyricTimeline.Frame frame(boolean playing, long fallbackMs) {
            if (!live.text.isEmpty() || timeline == null) return live;
            long elapsed = SystemClock.uptimeMillis() - at;
            long ms = position;
            if (position >= 0 && playing && elapsed >= 0 && elapsed < 4000) ms += elapsed;
            else if ((position < 0 || elapsed >= 4000) && fallbackMs >= 0) ms = fallbackMs;
            return timeline.at(ms);
        }
    }

    private static final State EMPTY = new State(null, null, -1, 0);
    private final Context context;
    private final HandlerThread thread = new HandlerThread("MG4-Lyrics");
    private final Handler worker;
    private volatile State snapshot = EMPTY;
    private volatile boolean closed;
    private boolean bound;
    private IBinder remote;
    private Track track;
    private final BluetoothLyrics bluetooth = new BluetoothLyrics();
    private Binder pending;

    public MediaCenterLyrics(Context context) {
        this.context = context.getApplicationContext();
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(this::bind);
    }

    public State state() { return closed ? EMPTY : snapshot; }

    private void bind() {
        if (closed) return;
        try {
            Intent intent = new Intent(DESC).setClassName(PKG, CLS);
            bound = context.bindService(intent, Context.BIND_AUTO_CREATE, worker::post, connection);
            if (!bound) Log.w(TAG, "MediaCenterService unavailable");
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot bind MediaCenterService", e);
        }
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            if (closed) return;
            disconnect();
            remote = service;
            progressSubscription(REGISTER);
            worker.post(poll);
        }

        @Override public void onServiceDisconnected(ComponentName name) { disconnect(); }

        @Override public void onBindingDied(ComponentName name) {
            disconnect();
            unbind();
            if (!closed) worker.postDelayed(MediaCenterLyrics.this::bind, 2000);
        }
    };

    private void disconnect() {
        worker.removeCallbacks(poll);
        bluetooth.reset();
        remote = null;
        track = null;
        pending = null;
        snapshot = EMPTY;
    }

    private void unbind() {
        if (bound) {
            context.unbindService(connection);
            bound = false;
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        worker.post(() -> {
            try {
                if (remote != null) progressSubscription(UNREGISTER);
                disconnect();
                unbind();
            } finally {
                thread.quitSafely();
            }
        });
    }

    private void progressSubscription(int code) {
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC);
            p.writeStrongBinder(progress);
            remote.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "Position subscription failed", e);
        } finally {
            p.recycle();
        }
    }

    private final Binder progress = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != 1) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(CB_CTRL);
            int ms = data.readInt();
            long now = SystemClock.uptimeMillis();
            if (ms >= 0 && !closed) worker.post(() -> {
                if (track != null) snapshot = new State(track, snapshot.timeline, ms, now, snapshot.live);
            });
            return true;
        }
    };

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (closed || remote == null) return;
            Parcel req = Parcel.obtain(), reply = Parcel.obtain();
            try {
                req.writeInterfaceToken(DESC);
                if (!remote.transact(CURRENT, req, reply, 0)) return;
                reply.readException();
                boolean present = reply.readInt() != 0;
                int start = reply.dataPosition();
                Track next = present ? Track.parse(reply) : null;
                boolean same = next != null && next.sameAs(track);
                if (next != null && next.kind.startsWith("bt_")) {
                    if (track == null || !track.kind.equals(next.kind)) bluetooth.reset();
                    boolean sameLabel = track != null && track.kind.equals(next.kind)
                            && track.artist.equals(next.artist);
                    State old = sameLabel ? snapshot : EMPTY;
                    LyricTimeline.Frame live = bluetooth.update(next.title, next.artist, -1,
                            old.position, SystemClock.uptimeMillis());
                    if (!same) {
                        pending = null;
                        track = next;
                        snapshot = new State(next, null, old.position, old.at, live);
                        // Keep the Plus fallback for ordinary BT metadata only.
                        if (live.text.isEmpty()) request(reply, start, next);
                    } else if (snapshot.live != live) {
                        snapshot = new State(track, old.timeline, old.position, old.at, live);
                    }
                    return;
                }
                bluetooth.reset();
                if (next != null && next.embedded != null && !next.embedded.lines.isEmpty()) {
                    if (same && track.embedded != null
                            && track.embedded.lines.size() == next.embedded.lines.size()) return;
                    State old = same ? snapshot : EMPTY;
                    pending = null;
                    track = next;
                    LyricTimeline usb = new LyricTimeline(next.embedded.lines, next.title, next.artist);
                    snapshot = new State(next, usb, old.position, old.at);
                    if (usb.size() == 0) request(reply, start, next);
                    return;
                }
                if (same) return;
                pending = null;
                track = next;
                snapshot = next == null ? EMPTY : new State(next, null, -1, 0);
                if (next != null) request(reply, start, next);
            } catch (RemoteException | RuntimeException e) {
                track = null;
                pending = null;
                snapshot = EMPTY;
                Log.w(TAG, "Reading current track failed", e);
            } finally {
                req.recycle();
                reply.recycle();
                if (!closed && remote != null) worker.postDelayed(this, track != null && track.kind.startsWith("bt_")
                        ? (snapshot.live.text.isEmpty() ? 1000 : 200) : 2000);
            }
        }
    };

    // Use the exact parcel segment that supplied the track identity.
    private void request(Parcel reply, int start, Track song) throws RemoteException {
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC);
            p.writeInt(1);
            p.appendFrom(reply, start, reply.dataSize() - start);
            pending = new LyricsCallback(song);
            p.writeStrongBinder(pending);
            remote.transact(LYRICS, p, null, IBinder.FLAG_ONEWAY);
        } finally {
            p.recycle();
        }
    }

    private final class LyricsCallback extends Binder {
        private final Track song;
        LyricsCallback(Track song) { this.song = song; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != 1) return super.onTransact(code, data, reply, flags);
            if (closed) return true;
            int base = data.dataPosition();
            boolean kuwo;
            try {
                data.enforceInterface(CB_LRC_KUWO);
                kuwo = true;
            } catch (SecurityException otherInterface) {
                data.setDataPosition(base);
                data.enforceInterface(CB_LRC_QQ);
                kuwo = false;
            }
            List<Line> lines;
            try {
                lines = NativeLyrics.callback(data.marshall(), data.dataPosition(), kuwo);
            } catch (RuntimeException invalidParcel) {
                return true;
            }
            if (lines.isEmpty()) return true;
            LyricTimeline result = new LyricTimeline(lines, song.title, song.artist);
            worker.post(() -> {
                if (!closed && pending == this && track == song)
                    snapshot = new State(song, result, snapshot.position, snapshot.at, snapshot.live);
            });
            return true;
        }
    }
}
