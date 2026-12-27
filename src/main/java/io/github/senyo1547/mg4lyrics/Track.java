// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 MediaCenterReader. Parse one reply without static state.
package io.github.senyo1547.mg4lyrics;

import android.os.Parcel;

final class Track {
    final String kind, title, artist;
    final NativeLyrics embedded;

    private Track(String kind, String title, String artist) {
        this(kind, title, artist, null);
    }

    private Track(String kind, String title, String artist, NativeLyrics embedded) {
        this.embedded = embedded;
        this.kind = kind;
        this.title = title;
        this.artist = artist;
    }

    boolean sameAs(Track other) {
        return other != null && kind.equals(other.kind)
                && title.equals(other.title) && artist.equals(other.artist)
                && identity().equals(other.identity());
    }

    private String identity() {
        return embedded == null ? "" : embedded.identity;
    }

    static Track parse(Parcel r) {
        int start = r.dataPosition();
        String kind = r.readString();
        if (kind == null || kind.toLowerCase(java.util.Locale.ROOT).contains("radio")) return null;
        if (kind.equals("usb_music") || kind.startsWith("bt_")) {
            try {
                NativeLyrics item = NativeLyrics.item(r.marshall(), start);
                if (item != null && !isPlaceholder(item.title))
                    return new Track(kind, item.title, item.artist, item);
            } catch (RuntimeException unavailable) {
                // Some builds embed binder objects that prevent marshalling. Use the legacy reader.
            }
        }
        java.util.List<String> strs = new java.util.ArrayList<>();
        for (int guard = 0; r.dataAvail() >= 4 && guard < 200; guard++) {
            int before = r.dataPosition();
            try {
                String s = r.readString();
                if (s != null && !s.matches("[0-9a-fA-F-]{30,}|\\d{1,12}") && !isNoise(s))
                    strs.add(s);
            } catch (RuntimeException malformed) {
                r.setDataPosition(before + 4);
            }
        }
        String k2 = kind.toLowerCase(java.util.Locale.ROOT);
        String name = "";
        String who = "";
        String alb = "";
        if (k2.contains("bt")) {
            // 蓝牙：实测字段顺序 [歌名][艺人][专辑][时长]
            if (!strs.isEmpty()) {
                name = strs.get(0);
            }
            if (strs.size() > 1) {
                who = strs.get(1);
            }
            if (strs.size() > 2) {
                alb = strs.get(2);
            }
            // 若把艺人当成了歌名（歌名含 / 且无括号、艺人反而带括号）则交换
            if (name.contains("/") && !name.contains("(")
                    && who != null && who.contains("(")) {
                String tmp = name;
                name = who;
                who = tmp;
            }
        } else {
            // QQ音乐 / 酷我 / 喜马拉雅 等：第一个是歌名，之后是艺人/专辑
            if (!strs.isEmpty()) {
                name = strs.get(0);
            }
            if (strs.size() > 1) {
                who = strs.get(1);
            }
            if (strs.size() > 2) {
                alb = strs.get(2);
            }
            // QQ音乐有时把整首歌的 JSON 塞进「专辑」或「歌手」字段，直接给的字段是乱码/空。
            // 在 name/who/alb 里找带 singer_name 的 JSON，再从里面取歌名/歌手/专辑名。
            String j = null;
            if (alb != null && alb.contains("\"singer_name\"")) {
                j = alb;
            } else if (who != null && who.contains("\"singer_name\"")) {
                j = who;
            } else if (name != null && name.contains("\"singer_name\"")) {
                j = name;
            }
            if (j != null) {
                String jArtist = jsonValue(j, "singer_name");
                String jSong = jsonValue(j, "song_name");
                boolean jIsWho = j.equals(who);
                boolean jIsName = j.equals(name);
                if (jArtist != null && (jIsWho || who == null || looksBroken(who))) {
                    who = jArtist;
                } else if (jIsWho) {
                    who = "";
                }
                if (jSong != null && (jIsName || name == null || looksBroken(name))) {
                    name = jSong;
                } else if (jIsName) {
                    name = "";
                }
            }
        }
        return isPlaceholder(name) ? null : new Track(kind, name, who == null ? "" : who);
    }

    /** 从一段 JSON 文本里取字符串字段（不引第三方库）。 */
    private static String jsonValue(String json, String key) {
        try {
            int i = json.indexOf("\"" + key + "\"");
            if (i < 0) {
                return null;
            }
            int c = json.indexOf(':', i + key.length() + 2);
            if (c < 0) {
                return null;
            }
            int q = json.indexOf('"', c + 1);
            if (q < 0) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (int k = q + 1; k < json.length(); k++) {
                char ch = json.charAt(k);
                if (ch == '\\') {
                    k++;
                    if (k < json.length()) {
                        sb.append(json.charAt(k));
                    }
                } else if (ch == '"') {
                    break;
                } else {
                    sb.append(ch);
                }
            }
            String v = sb.toString().trim();
            return v.isEmpty() ? null : v;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 乱码 / 空 / 纯符号 → 认为取不到歌手。 */
    private static boolean looksBroken(String v) {
        if (v == null) {
            return true;
        }
        String t = v.trim();
        if (t.isEmpty()) {
            return true;
        }
        int letters = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                letters++;
            } else if (ch < 0x20 || ch == 0xFFFD || ch == 0x0B) {
                return true;
            }
        }
        return letters == 0;
    }

    /** Placeholder titles the head unit sends when there is no real track. */
    private static boolean isPlaceholder(String s) {
        if (s == null) {
            return true;
        }
        String v = s.trim().toLowerCase();
        return v.isEmpty()
                || v.equals("not provided")
                || v.equals("unknown")
                || v.equals("null")
                || v.equals("no title")
                || v.equals("未知");
    }

    private static boolean isNoise(String s) {
        if (s == null || s.isEmpty()) {
            return true;
        }
        if (s.contains("\"singer_name\"")) return false;
        boolean hasCn = s.matches(".*[\\u4e00-\\u9fa5].*");
        // 含斜杠且不像中文内容 -> 疑似路径
        if (s.contains("/") && !hasCn) {
            return true;
        }
        // 常见资源前缀
        String low = s.toLowerCase();
        if (low.startsWith("http") || low.startsWith("file:") || low.startsWith("content:")) {
            return true;
        }
        // 形如 xxx_new/T002R500x00abcdef 的资源 ID
        if (s.matches("[A-Za-z0-9_]+/[A-Za-z0-9_]{6,}.*")) {
            return true;
        }
        // 超长无空格的编码串
        if (s.length() > 80 && !s.contains(" ")) {
            return true;
        }
        // 音频格式名
        if (low.matches("^(aac|mp3|flac|wav|ogg|m4a|ape|wma|alac|opus|pcm|amr|mid)$")) {
            return true;
        }
        // 音质标签
        if (low.matches("^(highquality|standard|lossless|hires|sq|hq|lq|vip|normal)$")) {
            return true;
        }
        // 类名 / 包名
        if (s.startsWith("com.") || s.startsWith("java.") || s.startsWith("android.")
                || s.startsWith("zone.")) {
            return true;
        }
        return false;
    }

}
