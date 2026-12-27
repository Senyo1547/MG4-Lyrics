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
import java.util.ArrayList;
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

        private State(Track song, LyricTimeline lines, long ms, long timestamp) {
            kind = song == null ? "" : song.kind;
            title = song == null ? "" : song.title;
            artist = song == null ? "" : song.artist;
            timeline = lines;
            position = ms;
            at = timestamp;
        }

        /** Supply -1 if the host has no alternate position. */
        public LyricTimeline.Frame frame(boolean playing, long fallbackMs) {
            if (timeline == null) return LyricTimeline.Frame.EMPTY;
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
                if (track != null) snapshot = new State(track, snapshot.timeline, ms, now);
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
                if (next != null && next.sameAs(track)) return;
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
                if (!closed && remote != null) worker.postDelayed(this, 2000);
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
            try {
                data.enforceInterface(CB_LRC_KUWO);
                data.readLong();
            } catch (RuntimeException otherInterface) {
                data.setDataPosition(base);
                data.enforceInterface(CB_LRC_QQ);
                data.readInt();
            }
            LyricTimeline result = new LyricTimeline(readLines(data), song.title, song.artist);
            worker.post(() -> {
                if (!closed && pending == this && track == song)
                    snapshot = new State(song, result, snapshot.position, snapshot.at);
            });
            return true;
        }
    }

    /** 歌词列表：不猜头部长度，按候选偏移试解析，取第一个合理的。 */
    private List<Line> readLines(Parcel p) {
        int base = p.dataPosition();
        int[] offsets = {0, -4, 4, -8, 8, -12, 12, -16, 16};
        for (int off : offsets) {
            int at = base + off;
            if (at < 0 || at + 8 > p.dataSize()) continue;
            p.setDataPosition(at);
            List<Line> l = tryList(p);
            if (l != null && l.size() >= 3) {
                return l;
            }
        }
        p.setDataPosition(base);
        return new ArrayList<>();
    }

    private static List<Line> tryList(Parcel p) {
        try {
            int count = p.readInt();
            if (count <= 0 || count > 5000) return null;
            ArrayList<Line> out = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                if (p.dataPosition() + 4 > p.dataSize()) return null;
                int flag = p.readInt();
                if (flag == 0) { out.add(new Line("", 0)); continue; }
                String text = p.readString();
                long t = p.readLong();
                out.add(new Line(text == null ? "" : text, t));
            }
            long prev = -1;
            int mono = 0;
            for (Line l : out) {
                if (l.time >= prev) { mono++; prev = l.time; }
            }
            if (mono < out.size() * 8 / 10) return null;
            return out;
        } catch (RuntimeException t) {
            return null;
        }
    }

}
