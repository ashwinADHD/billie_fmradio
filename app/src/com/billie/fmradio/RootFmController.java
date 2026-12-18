package com.billie.fmradio;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reusable root controller using a SINGLE persistent interactive `su` session.
 * Eliminates repeated Magisk Superuser prompts/toasts and cuts command latency to ~2 ms.
 */
final class RootFmController {
    static final String BIN =
            "LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 /system/bin/fm_tuner";
    static final String STATE_FILE = "/data/local/tmp/fm_tuner.state";
    static final String LOG_FILE   = "/data/local/tmp/fm_app.log";
    static final String REC_DIR    = "/sdcard/Music/FM Recordings";

    static final class FmState {
        final boolean powered;
        final int freqKhz;
        final int dbm;
        final boolean stereo;
        final boolean recording;
        final long recSecs;
        final String ps;
        final String rt;

        FmState(boolean powered, int freqKhz, int dbm, boolean stereo,
                boolean recording, long recSecs, String ps, String rt) {
            this.powered = powered;
            this.freqKhz = freqKhz;
            this.dbm = dbm;
            this.stereo = stereo;
            this.recording = recording;
            this.recSecs = recSecs;
            this.ps = ps;
            this.rt = rt;
        }
    }

    private final Object shellLock = new Object();
    private final AtomicInteger seq = new AtomicInteger(1);
    private Process shellProc;
    private BufferedWriter shellIn;
    private BufferedReader shellOut;

    /** Ensures exactly one `su` shell is open for the entire app session. */
    private boolean ensureShell() {
        if (shellProc != null) {
            try {
                shellProc.exitValue();
                // Process exited — clean up and reopen once
                closeLocked();
            } catch (IllegalThreadStateException alive) {
                return true;
            }
        }
        try {
            shellProc = new ProcessBuilder("su").redirectErrorStream(true).start();
            shellIn = new BufferedWriter(new OutputStreamWriter(shellProc.getOutputStream()));
            shellOut = new BufferedReader(new InputStreamReader(shellProc.getInputStream()));
            // Quick probe so Magisk finishes auth before real commands run
            String probe = execLocked("id -u");
            if (probe == null || !probe.trim().equals("0")) {
                closeLocked();
                return false;
            }
            return true;
        } catch (Exception e) {
            closeLocked();
            return false;
        }
    }

    void close() {
        synchronized (shellLock) {
            closeLocked();
        }
    }

    private void closeLocked() {
        try {
            if (shellIn != null) {
                shellIn.write("exit\n");
                shellIn.flush();
                shellIn.close();
            }
        } catch (Exception ignored) {}
        try { if (shellOut != null) shellOut.close(); } catch (Exception ignored) {}
        try { if (shellProc != null) shellProc.destroy(); } catch (Exception ignored) {}
        shellIn = null;
        shellOut = null;
        shellProc = null;
    }

    String start(boolean speaker, int freqKhz, int volPct) {
        String out = speaker ? "speaker" : "headphones";
        String res = exec("nohup sh -c '" + BIN + " " + out + " " + freqKhz + " 0 " + volPct
                + "' </dev/null >" + LOG_FILE + " 2>&1 & echo OK");
        if (res == null || !res.contains("OK")) {
            return "Root access required — grant FM Radio in Magisk";
        }
        for (int i = 0; i < 16; i++) {
            try { Thread.sleep(250); } catch (InterruptedException ignored) { break; }
            FmState st = readState();
            if (st != null && st.powered) return null;
        }
        String log = exec("tail -n 3 " + LOG_FILE + " 2>/dev/null");
        return "Failed to start FM" + (log != null && !log.trim().isEmpty() ? ": " + log.trim() : "");
    }

    void stop() { exec(BIN + " stop"); }

    void send(String command) { exec(BIN + " cmd \"" + command + "\""); }

    void startRecording(String path) {
        exec("mkdir -p '" + REC_DIR + "' && " + BIN + " cmd \"REC " + path + "\"");
    }

    void stopRecording() { send("RECSTOP"); }

    boolean hasActiveShell() {
        synchronized (shellLock) {
            return shellProc != null;
        }
    }

    /** Reads state only through the existing open `su` shell — never triggers a fresh prompt! */
    FmState readStateIfOpen() {
        synchronized (shellLock) {
            if (shellProc == null) return null;
            return parseState(execLocked("cat " + STATE_FILE + " 2>/dev/null"));
        }
    }

    FmState readState() {
        return parseState(exec("cat " + STATE_FILE + " 2>/dev/null"));
    }

    private static FmState parseState(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        boolean powered = false, stereo = false, recording = false;
        int freq = 102300, dbm = -128;
        long recSecs = 0;
        String ps = "", rt = "";
        for (String line : raw.split("\n")) {
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i).trim();
            String v = line.substring(i + 1).trim();
            switch (k) {
                case "power": powered = "1".equals(v); break;
                case "freq": freq = parseInt(v, freq); break;
                case "dbm": dbm = parseInt(v, dbm); break;
                case "stereo": stereo = "1".equals(v); break;
                case "rec": recording = "1".equals(v); break;
                case "rec_secs": recSecs = parseLong(v, recSecs); break;
                case "ps": ps = v; break;
                case "rt": rt = v; break;
            }
        }
        return new FmState(powered, freq, dbm, stereo, recording, recSecs, ps, rt);
    }

    List<StationStore.ScanEntry> scan() {
        stop();
        String out = exec(BIN + " scan");
        List<StationStore.ScanEntry> found = new ArrayList<>();
        if (out == null) return found;
        for (String line : out.split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length >= 3) {
                int f = parseInt(p[0], -1);
                int dbm = parseInt(p[1], -128);
                if (f >= 76000 && f <= 108000) {
                    found.add(new StationStore.ScanEntry(f, dbm, "STEREO".equals(p[2])));
                }
            }
        }
        return found;
    }

    private String exec(String cmd) {
        synchronized (shellLock) {
            if (!ensureShell()) return null;
            return execLocked(cmd);
        }
    }

    private String execLocked(String cmd) {
        try {
            String marker = "__FM_DONE_" + seq.getAndIncrement() + "__";
            shellIn.write(cmd + "\n");
            shellIn.write("echo " + marker + "\n");
            shellIn.flush();
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = shellOut.readLine()) != null) {
                if (line.equals(marker)) return sb.toString();
                sb.append(line).append('\n');
            }
            // EOF — shell closed
            closeLocked();
            return null;
        } catch (Exception e) {
            closeLocked();
            return null;
        }
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }
}
