// SPDX-License-Identifier: Apache-2.0
package io.github.senyo1547.mg4lyrics;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Decodes the data-only parts of MG4 media parcels. No service or Android runtime required. */
final class NativeLyrics {
    final String title, artist, identity;
    final List<LyricTimeline.Line> lines;

    private NativeLyrics(String title, String artist, String identity, List<LyricTimeline.Line> lines) {
        this.title = title;
        this.artist = artist;
        this.identity = identity;
        this.lines = lines;
    }

    private static String string(ByteBuffer b) {
        int units = b.getInt();
        if (units == -1) return null;
        if (units < 0 || units > 65536 || units * 2 + 2 > b.remaining())
            throw new IllegalArgumentException("Invalid string size");
        int start = b.position();
        b.position(start + units * 2);
        if (b.getShort() != 0) throw new IllegalArgumentException("Missing terminator");
        b.position((b.position() + 3) & ~3);
        return new String(b.array(), start, units * 2, StandardCharsets.UTF_16LE);
    }

    private static int count(ByteBuffer b) {
        int n = b.getInt();
        if (n < -1 || n > 5000 || n > b.remaining() / 4)
            throw new IllegalArgumentException("Invalid array size");
        return Math.max(0, n);
    }

    private static boolean present(ByteBuffer b) {
        int flag = b.getInt();
        if (flag != 0 && flag != 1) throw new IllegalArgumentException("Invalid presence flag");
        return flag == 1;
    }

    private static List<LyricTimeline.Line> lines(ByteBuffer b) {
        int n = count(b);
        List<LyricTimeline.Line> result = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!present(b)) continue;
            String text = string(b);
            long ms = b.getLong();
            if (ms < 0 || ms > 86400000L) throw new IllegalArgumentException("Invalid timestamp");
            if (text != null && !text.trim().isEmpty()) result.add(new LyricTimeline.Line(text, ms));
        }
        return result;
    }

    // start points just past the interface token. A complete list beats an ambiguous prefix.
    static List<LyricTimeline.Line> callback(byte[] data, int start, boolean kuwo) {
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int[] headers = kuwo ? new int[]{4, 8, 0, 12, 16, 20, 24}
                             : new int[]{8, 4, 0, 12, 16, 20, 24};
        List<LyricTimeline.Line> best = Collections.emptyList();
        for (int header : headers) {
            if (start < 0 || start > data.length - header - 4) continue;
            try {
                b.position(start + header);
                List<LyricTimeline.Line> parsed = lines(b);
                if (!parsed.isEmpty() && !b.hasRemaining()) return parsed;
                if (parsed.size() > best.size()) best = parsed;
            } catch (IllegalArgumentException | java.nio.BufferUnderflowException malformed) {
                // Try the other known header sizes.
            }
        }
        return best;
    }

    // start points at the media kind, directly after the outer presence word.
    static NativeLyrics item(byte[] data, int start) {
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        try {
            b.position(start);
            String kind = string(b);
            if (kind == null || (!kind.equals("usb_music") && !kind.startsWith("bt_"))) return null;
            String id = string(b);
            String outerTitle = string(b);
            string(b); // subtitle
            string(b); // playback URI
            string(b); // artwork URI
            String outerArtist = string(b);
            b.getInt(); // played seconds
            int marker = b.getInt();
            if (marker == 0 || marker == -1) return null;
            if (marker != 1) b.position(b.position() - 4);
            string(b); // nested class descriptor
            if (kind.startsWith("bt_")) {
                b.getInt();
                string(b); // device/item UUID
                return new NativeLyrics(first(string(b), outerTitle), first(string(b), outerArtist),
                        "", Collections.emptyList());
            }
            String title = first(string(b), outerTitle);
            String artist = first(string(b), outerArtist);
            string(b); // album
            b.getInt(); // duration
            b.getInt(); // track number
            String path = string(b);
            if (string(b) != null) skipThree(b);
            int credits = count(b);
            for (int i = 0; i < credits; i++) if (present(b)) skipThree(b);
            return new NativeLyrics(title, artist, first(path, id), lines(b));
        } catch (IllegalArgumentException | java.nio.BufferUnderflowException malformed) {
            return null;
        }
    }

    private static void skipThree(ByteBuffer b) {
        for (int i = 0; i < 3; i++) string(b);
    }

    private static String first(String primary, String fallback) {
        if (primary != null && !primary.trim().isEmpty()) return primary.trim();
        return fallback == null ? "" : fallback.trim();
    }
}
