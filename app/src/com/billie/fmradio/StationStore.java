package com.billie.fmradio;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Persistent saved-station store plus standard FM peak-selection filtering. */
final class StationStore {
    static final class ScanEntry {
        final int freqKhz;
        final int dbm;
        final boolean stereo;

        ScanEntry(int freqKhz, int dbm, boolean stereo) {
            this.freqKhz = freqKhz;
            this.dbm = dbm;
            this.stereo = stereo;
        }
    }

    private static final String KEY_FAVS = "favorites";
    private static final String KEY_FREQ = "last_freq";
    private static final String KEY_VOL = "last_vol";
    private static final String KEY_SPK = "last_speaker";
    private static final String KEY_MIN_DBM = "scan_min_dbm";
    private static final String KEY_REC_LIMIT_MIN = "rec_limit_min"; // 30, 60, or 0 (unlimited)

    private final SharedPreferences prefs;
    private final Map<Integer, String> favorites = new TreeMap<>();

    StationStore(SharedPreferences prefs) {
        this.prefs = prefs;
        load();
    }

    int lastFreq() { return prefs.getInt(KEY_FREQ, 102300); }
    void setLastFreq(int khz) { prefs.edit().putInt(KEY_FREQ, khz).apply(); }

    int lastVol() { return prefs.getInt(KEY_VOL, 55); }
    void setLastVol(int vol) { prefs.edit().putInt(KEY_VOL, vol).apply(); }

    boolean lastSpeaker() { return prefs.getBoolean(KEY_SPK, true); }
    void setLastSpeaker(boolean spk) { prefs.edit().putBoolean(KEY_SPK, spk).apply(); }

    int scanMinDbm() { return prefs.getInt(KEY_MIN_DBM, -99); }
    void setScanMinDbm(int dbm) { prefs.edit().putInt(KEY_MIN_DBM, dbm).apply(); }

    /** Recording auto-stop limit in minutes: 30 (default), 60, or 0 (unlimited). */
    int recLimitMin() { return prefs.getInt(KEY_REC_LIMIT_MIN, 30); }
    void setRecLimitMin(int mins) { prefs.edit().putInt(KEY_REC_LIMIT_MIN, mins).apply(); }

    Map<Integer, String> all() { return favorites; }
    boolean isEmpty() { return favorites.isEmpty(); }
    boolean contains(int khz) { return favorites.containsKey(khz); }
    String nameOf(int khz) {
        String n = favorites.get(khz);
        return n == null ? "" : n;
    }

    void put(int khz, String name) {
        favorites.put(khz, name == null ? "" : name.trim());
        persist();
    }

    void remove(int khz) {
        favorites.remove(khz);
        persist();
    }

    void removeAll(Collection<Integer> freqs) {
        for (Integer f : freqs) favorites.remove(f);
        persist();
    }

    void clear() {
        favorites.clear();
        persist();
    }

    int addMissing(Collection<ScanEntry> entries) {
        int added = 0;
        for (ScanEntry s : entries) {
            if (!favorites.containsKey(s.freqKhz)) {
                favorites.put(s.freqKhz, "");
                added++;
            }
        }
        if (added > 0) persist();
        return added;
    }

    Set<Integer> freqs() { return favorites.keySet(); }

    private void load() {
        favorites.clear();
        String raw = prefs.getString(KEY_FAVS, "");
        if (raw.isEmpty()) return;
        for (String entry : raw.split("\\|\\|")) {
            int i = entry.indexOf('=');
            if (i > 0) {
                try {
                    favorites.put(Integer.parseInt(entry.substring(0, i)), entry.substring(i + 1));
                } catch (NumberFormatException ignored) {}
            }
        }
    }

    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> e : favorites.entrySet()) {
            if (sb.length() > 0) sb.append("||");
            sb.append(e.getKey()).append('=').append(e.getValue().replace("||", " "));
        }
        prefs.edit().putString(KEY_FAVS, sb.toString()).apply();
    }

    /**
     * Standard FM broadcast peak selection:
     * 1) Ignore weak/noisy stations below minDbm.
     * 2) Collapse adjacent channel skirts (±200 kHz) into a single peak.
     * 3) Sort ascending by frequency (standard radio dial order).
     */
    static List<ScanEntry> filterCleanPeaks(List<ScanEntry> raw, int minDbm) {
        Map<Integer, ScanEntry> byFreq = new LinkedHashMap<>();
        List<ScanEntry> candidates = new ArrayList<>();
        for (ScanEntry s : raw) {
            byFreq.put(s.freqKhz, s);
            if (s.dbm >= minDbm) candidates.add(s);
        }

        candidates.sort((a, b) -> {
            if (b.dbm != a.dbm) return b.dbm - a.dbm;
            if (b.stereo != a.stereo) return b.stereo ? 1 : -1;
            int na = neighborEnergy(byFreq, a.freqKhz);
            int nb = neighborEnergy(byFreq, b.freqKhz);
            return nb - na;
        });

        List<ScanEntry> peaks = new ArrayList<>();
        for (ScanEntry c : candidates) {
            boolean near = false;
            for (ScanEntry p : peaks) {
                if (Math.abs(c.freqKhz - p.freqKhz) <= 200) {
                    near = true;
                    break;
                }
            }
            if (!near) peaks.add(c);
        }
        peaks.sort((a, b) -> a.freqKhz - b.freqKhz);
        return peaks;
    }

    private static int neighborEnergy(Map<Integer, ScanEntry> byFreq, int freq) {
        ScanEntry l = byFreq.get(freq - 100);
        ScanEntry r = byFreq.get(freq + 100);
        return (l != null ? l.dbm : -128) + (r != null ? r.dbm : -128);
    }
}
