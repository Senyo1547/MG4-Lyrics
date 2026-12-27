// SPDX-License-Identifier: Apache-2.0
package io.github.senyo1547.mg4lyrics;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import io.github.senyo1547.mg4lyrics.LyricTimeline.Line;

/** Synthetic fixtures only. The four-byte prefix tests offsets within a larger parcel. */
public final class CompatibilityTest {
    private static int assertions;
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        assertions++;
    }

    private static final class Fixture {
        final ByteBuffer b = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
        Fixture() { b.putInt(42); }
        Fixture i(int value) { b.putInt(value); return this; }
        Fixture s(String value) {
            if (value == null) return i(-1);
            i(value.length());
            b.put(value.getBytes(StandardCharsets.UTF_16LE)).putShort((short) 0);
            while (b.position() % 4 != 0) b.put((byte) 0);
            return this;
        }
        Fixture row(String text, long t) {
            i(1).s(text);
            b.putLong(t);
            return this;
        }
        byte[] bytes() { return Arrays.copyOf(b.array(), b.position()); }
    }

    private static Fixture item(String kind, boolean marked) {
        Fixture f = new Fixture().s(kind).s("id").s("outer").s(null).s(null)
                .s(null).s("artist").i(0);
        if (marked) f.i(1);
        return f.s("test.Item");
    }

    private static void callbacks() {
        for (boolean kuwo : new boolean[]{true, false}) {
            for (int header : new int[]{4, 8, 12, 0}) {
                Fixture f = new Fixture();
                for (int i = 0; i < header; i += 4) f.i(100000 + i);
                f.i(2).row("A", 0).row("B", 1000);
                List<Line> result = NativeLyrics.callback(f.bytes(), 4, kuwo);
                check(result.size() == 2 && result.get(1).time == 1000, "header " + header);
            }
        }
        Fixture f = new Fixture().i(100001).i(60);
        for (int i = 0; i < 60; i++) f.row("T" + i, i * 2000L);
        List<Line> rows = NativeLyrics.callback(f.bytes(), 4, true);
        check(rows.size() == 60 && rows.get(59).text.equals("T59"), "60 items");
        check(NativeLyrics.callback(new Fixture().i(1).i(1).row("A", 0).bytes(), 4, true)
                .size() == 1, "one valid row");
        check(NativeLyrics.callback(new byte[0], 4, false).isEmpty(), "empty parcel");
        check(NativeLyrics.callback(new Fixture().i(9).i(5001).bytes(), 4, true).isEmpty(), "size bound");
        check(NativeLyrics.callback(new Fixture().i(9).i(1).i(1).s("X").bytes(), 4, true)
                .isEmpty(), "missing timestamp");
        check(NativeLyrics.callback(new Fixture().i(9).i(1).row("X",-1).bytes(), 4, true)
                .isEmpty(), "bad timestamp");
    }

    private static void usb() {
        Fixture f = item("usb_music", true).s("Demo").s("Test").s("Test album")
                .i(180).i(1).s("usb-A").s("artist-info").s("1").s("2").s("3")
                .i(2).i(0).i(1).s("4").s("5").s("6")
                .i(5).row("Demo - Test", 0).i(0).row("A", 10).row("乙", 30).row("C", 50)
                .s(null).s(null);
        NativeLyrics n = NativeLyrics.item(f.bytes(), 4);
        check(n != null && n.title.equals("Demo") && n.artist.equals("Test"), "USB fields");
        check(n.identity.equals("usb-A") && n.lines.size() == 4, "USB identity and null item");
        LyricTimeline timeline = new LyricTimeline(n.lines, n.title, n.artist);
        LyricTimeline.Frame mid = timeline.at(40);
        check(timeline.size() == 3 && mid.text.equals("乙") && mid.fraction == .5f, "USB timing");
        check(mid.previous.equals("A") && mid.next.equals("C"), "neighbours");
        check(timeline.at(50).next.isEmpty() && timeline.at(50).previous.equals("乙"), "end");
        check(timeline.at(12).previous.isEmpty() && timeline.at(12).next.equals("乙"), "seek");
        check(timeline.at(0) == LyricTimeline.Frame.EMPTY, "intro");
        Fixture empty = item("usb_music", false).s(null).s(null).s("").i(0).i(0).s(null)
                .s(null).i(-1).i(0);
        NativeLyrics bare = NativeLyrics.item(empty.bytes(), 4);
        check(bare != null && bare.title.equals("outer") && bare.lines.isEmpty(), "empty USB list");
        check(NativeLyrics.item(item("usb_music", false).s("X").bytes(), 4) == null, "truncated");
        check(NativeLyrics.item(item("qqmusic_audio", true).bytes(), 4) == null, "unrelated source");
    }

    private static void bt() {
        NativeLyrics n = NativeLyrics.item(item("bt_audio", false).i(0).s("id").s("A").s("Track").bytes(), 4);
        check(n != null && n.title.equals("A") && n.artist.equals("Track"), "BT fields");
        BluetoothLyrics bt = new BluetoothLyrics();
        check(bt.update("A", "Name", 60000, 0, 0).text.isEmpty(), "plain metadata");
        check(bt.update("B", "Name", 60000, 4000, 4000).text.isEmpty(), "one change");
        check(bt.update("B", "Name", 60000, 4500, 4500).text.isEmpty(), "repeated");
        LyricTimeline.Frame f = bt.update("C", "Name", 60000, 6000, 6000);
        check(f.text.equals("C") && f.previous.equals("B") && f.next.isEmpty(), "rolling");
        check(bt.update("D", "Name", 60000, 0, 7000).text.isEmpty(), "rewind");
        bt.update("E", "Name", 60000, 1000, 8000);
        check(bt.update("F", "Name", 80000, 1000, 9000).text.isEmpty(), "duration");
        bt.update("G", "Name", 80000, 2000, 10000);
        check(bt.update("H", "New", 80000, 3000, 11000).text.isEmpty(), "changed label");
        bt.update("I", "New", 80000, 4000, 12000);
        check(bt.update("J", "New", 80000, 15000, 23000).text.isEmpty(), "slow changes");
        check(bt.update("K", "", 0, -1, 24000).text.isEmpty(), "missing label");
    }

    public static void main(String[] args) {
        callbacks();
        usb();
        bt();
        System.out.println("PASS " + assertions + " compatibility checks");
    }
}
