#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <unistd.h>

#define HCI_FM_HELIUM_STATE      (0x8000000 + 4)
#define HCI_FM_HELIUM_RDSGROUP_MASK (0x8000000 + 6)
#define HCI_FM_HELIUM_RDS_STD    (0x8000000 + 13)
#define HCI_FM_HELIUM_SPACING    (0x8000000 + 14)
#define HCI_FM_HELIUM_RDSON      (0x8000000 + 15)
#define HCI_FM_HELIUM_RDSGROUP_PROC (0x8000000 + 16)
#define HCI_FM_HELIUM_PSALL      (0x8000000 + 20)
#define HCI_FM_HELIUM_AUDIO_MUTE 0x00980909
#define HCI_FM_HELIUM_FREQ       0x0098092F
#define HCI_FM_HELIUM_UPPER_BAND 0x00980931
#define HCI_FM_HELIUM_LOWER_BAND 0x00980932
#define HCI_FM_HELIUM_RMSSI      0x00980934
#define HCI_FM_HELIUM_AUDIO      0x00980940

#define PCM_OUT 0x00000000
#define PCM_IN  0x10000000
#define PCM_FORMAT_S16_LE 0

#define PID_FILE   "/data/local/tmp/fm_tuner.pid"
#define STATE_FILE "/data/local/tmp/fm_tuner.state"
#define CMD_FIFO   "/data/local/tmp/fm_tuner.cmd"

struct pcm;
struct pcm_config {
    unsigned int channels;
    unsigned int rate;
    unsigned int period_size;
    unsigned int period_count;
    int format;
    unsigned int start_threshold;
    unsigned int stop_threshold;
    unsigned int silence_threshold;
    unsigned int silence_size;
    int avail_min;
};

typedef struct pcm *(*pcm_open_fn)(unsigned int card, unsigned int device, unsigned int flags, struct pcm_config *config);
typedef int (*pcm_is_ready_fn)(struct pcm *pcm);
typedef const char *(*pcm_get_error_fn)(struct pcm *pcm);
typedef int (*pcm_read_fn)(struct pcm *pcm, void *data, unsigned int count);
typedef int (*pcm_write_fn)(struct pcm *pcm, const void *data, unsigned int count);
typedef int (*pcm_close_fn)(struct pcm *pcm);

typedef struct {
    size_t size;
    void *cbs[33];
} fm_hal_callbacks_t;

struct fm_interface_t {
    int (*hal_init)(const fm_hal_callbacks_t *p_cb);
    int (*set_fm_ctrl)(int opcode, int val);
    int (*get_fm_ctrl)(int opcode, int *val);
};

typedef struct { int freq; int dbm; int stereo; } stn_t;
static int cmp_stn(const void *a, const void *b) {
    return ((const stn_t *)b)->dbm - ((const stn_t *)a)->dbm;
}

static volatile int g_stop = 0;
static volatile int g_enabled = 0;
static volatile int g_tuned = 0;
static volatile int g_stereo = 0;
static volatile int g_rmssi_ready = 0;
static volatile int g_rmssi = 0;
static volatile int g_disabled = 0;

static volatile int g_freq = 102300;
static volatile int g_dbm = -128;
static volatile int g_vol_pct = 55;
static volatile int g_mute = 0;
static volatile int g_output = 0; // 0 = speaker, 1 = headphones
static volatile int g_switch_out = 0;
static volatile int g_req_tune = 0;
static volatile int g_req_scan = 0;
static volatile int g_scanning = 0;

static pthread_mutex_t g_rds_lock = PTHREAD_MUTEX_INITIALIZER;
static char g_rds_ps[64] = {0};
static char g_rds_rt[128] = {0};

static pthread_mutex_t g_rec_lock = PTHREAD_MUTEX_INITIALIZER;
static FILE *g_rec_fp = NULL;
static uint32_t g_rec_bytes = 0;
static char g_rec_path[256] = {0};
static time_t g_rec_start = 0;

static pthread_mutex_t g_fm_lock = PTHREAD_MUTEX_INITIALIZER;
static struct fm_interface_t *g_iface = NULL;

static void on_sig(int s) { (void)s; g_stop = 1; }
static void cb_enabled(void) { g_enabled = 1; }
static void cb_tune(int f) { (void)f; g_tuned = 1; }
static void cb_stereo(int s) { g_stereo = s; }
static void cb_disabled(void) { g_disabled = 1; }
static void copy_rds_ascii(char *dst, size_t dstsz, const unsigned char *src, size_t len) {
    size_t j = 0;
    for (size_t i = 0; i < len && j + 1 < dstsz; i++) {
        unsigned char c = src[i];
        if (c >= 32 && c <= 126) dst[j++] = (char)c;
    }
    while (j > 0 && dst[j - 1] == ' ') j--;
    size_t s = 0;
    while (s < j && dst[s] == ' ') s++;
    if (s > 0) memmove(dst, dst + s, j - s);
    dst[j - s] = 0;
}

static void cb_rt(char *rt) {
    if (!rt) return;
    unsigned int len = (unsigned int)(rt[0] & 0xFF);
    if (len > 0 && len <= 120) {
        pthread_mutex_lock(&g_rds_lock);
        copy_rds_ascii(g_rds_rt, sizeof(g_rds_rt), (const unsigned char *)(rt + 5), len);
        int has = g_rds_rt[0] != 0;
        pthread_mutex_unlock(&g_rds_lock);
        if (has) { printf("[RDS RT] %s\n", g_rds_rt); fflush(stdout); }
    }
}
static void cb_ps(char *ps) {
    if (!ps) return;
    unsigned int num = (unsigned int)(ps[0] & 0xFF);
    if (num > 0 && num <= 8) {
        pthread_mutex_lock(&g_rds_lock);
        copy_rds_ascii(g_rds_ps, sizeof(g_rds_ps), (const unsigned char *)(ps + 5), 8);
        int has = g_rds_ps[0] != 0;
        pthread_mutex_unlock(&g_rds_lock);
        if (has) { printf("[RDS PS] %s\n", g_rds_ps); fflush(stdout); }
    }
}
static void cb_stn_prm(int val, int status) {
    if (status == 0 && val >= 0) {
        g_rmssi = (val > 127) ? (val - 256) : val;
        g_rmssi_ready = 1;
    }
}
static void cb_noop(void) {}

static void sanitize_text(char *s) {
    for (; *s; s++) {
        if (*s == '\n' || *s == '\r') *s = ' ';
    }
}

static void write_state(int powered) {
    FILE *f = fopen(STATE_FILE ".tmp", "w");
    if (!f) return;
    char ps[64], rt[128];
    pthread_mutex_lock(&g_rds_lock);
    strncpy(ps, g_rds_ps, sizeof(ps) - 1); ps[sizeof(ps) - 1] = 0;
    strncpy(rt, g_rds_rt, sizeof(rt) - 1); rt[sizeof(rt) - 1] = 0;
    pthread_mutex_unlock(&g_rds_lock);
    sanitize_text(ps);
    sanitize_text(rt);
    long rsecs = 0;
    int recording = 0;
    pthread_mutex_lock(&g_rec_lock);
    if (g_rec_fp) {
        recording = 1;
        rsecs = (long)(time(NULL) - g_rec_start);
    }
    fprintf(f, "power=%d\nmode=%s\nfreq=%d\ndbm=%d\nstereo=%d\nvol=%d\nmute=%d\nrec=%d\nrec_secs=%ld\nrec_file=%s\nscanning=%d\nps=%s\nrt=%s\n",
            powered, g_output == 0 ? "speaker" : "headphones",
            g_freq, g_dbm, g_stereo, g_vol_pct, g_mute,
            recording, rsecs, recording ? g_rec_path : "",
            g_scanning, ps, rt);
    pthread_mutex_unlock(&g_rec_lock);
    fclose(f);
    chmod(STATE_FILE ".tmp", 0644);
    rename(STATE_FILE ".tmp", STATE_FILE);
}

static void write_wav_header(FILE *fp, uint32_t data_bytes) {
    uint32_t sample_rate = 48000;
    uint16_t channels = 2;
    uint16_t bits = 16;
    uint32_t byte_rate = sample_rate * channels * (bits / 8);
    uint16_t block_align = channels * (bits / 8);
    uint32_t chunk_size = 36 + data_bytes;
    uint32_t sub1_size = 16;
    uint16_t audio_fmt = 1;
    fseek(fp, 0, SEEK_SET);
    fwrite("RIFF", 1, 4, fp);
    fwrite(&chunk_size, 4, 1, fp);
    fwrite("WAVE", 1, 4, fp);
    fwrite("fmt ", 1, 4, fp);
    fwrite(&sub1_size, 4, 1, fp);
    fwrite(&audio_fmt, 2, 1, fp);
    fwrite(&channels, 2, 1, fp);
    fwrite(&sample_rate, 4, 1, fp);
    fwrite(&byte_rate, 4, 1, fp);
    fwrite(&block_align, 2, 1, fp);
    fwrite(&bits, 2, 1, fp);
    fwrite("data", 1, 4, fp);
    fwrite(&data_bytes, 4, 1, fp);
    fflush(fp);
}

static int is_safe_rec_path(const char *path) {
    if (!path || !path[0]) return 0;
    if (strstr(path, "..") != NULL) return 0;
    return strncmp(path, "/sdcard/Music/", 14) == 0 ||
           strncmp(path, "/data/local/tmp/", 16) == 0;
}

static void rec_start(const char *path) {
    if (!is_safe_rec_path(path)) return;
    pthread_mutex_lock(&g_rec_lock);
    if (g_rec_fp) {
        write_wav_header(g_rec_fp, g_rec_bytes);
        fclose(g_rec_fp);
        g_rec_fp = NULL;
    }
    FILE *fp = fopen(path, "wb");
    if (fp) {
        write_wav_header(fp, 0);
        g_rec_fp = fp;
        g_rec_bytes = 0;
        g_rec_start = time(NULL);
        snprintf(g_rec_path, sizeof(g_rec_path), "%s", path);
    }
    pthread_mutex_unlock(&g_rec_lock);
}

static void rec_stop(void) {
    char finished[256] = {0};
    pthread_mutex_lock(&g_rec_lock);
    if (g_rec_fp) {
        write_wav_header(g_rec_fp, g_rec_bytes);
        fclose(g_rec_fp);
        chmod(g_rec_path, 0664);
        snprintf(finished, sizeof(finished), "%s", g_rec_path);
        g_rec_fp = NULL;
        g_rec_bytes = 0;
        g_rec_path[0] = 0;
    }
    pthread_mutex_unlock(&g_rec_lock);
    if (finished[0] && strchr(finished, '\'') == NULL) {
        char cmd[384];
        snprintf(cmd, sizeof(cmd),
                 "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file://%s' >/dev/null 2>&1",
                 finished);
        system(cmd);
    }
}

static void setup_speaker_mixer(int on) {
    if (on) {
        system("tinymix 'TERT_MI2S_RX Channels' 'Two' >/dev/null 2>&1");
        system("tinymix 'TERT_MI2S_RX Format' 'S24_LE' >/dev/null 2>&1");
        system("tinymix 'TFA_CHIP_SELECTOR' 0 >/dev/null 2>&1");
        system("tinymix 'TFA Profile' 'speaker' >/dev/null 2>&1");
        system("tinymix 'TFA Stop' 0 0 >/dev/null 2>&1");
        system("tinymix 'Tfa Mute' 0 >/dev/null 2>&1");
        system("tinymix 'Tfa Enable' 1 >/dev/null 2>&1");
        system("tinymix 'TERT_MI2S_RX_DL_HL Switch' 0 >/dev/null 2>&1");
        system("tinymix 'MultiMedia2 Mixer SLIM_8_TX' 1 1 >/dev/null 2>&1");
        system("tinymix 'TERT_MI2S_RX Audio Mixer MultiMedia1' 1 >/dev/null 2>&1");
    } else {
        system("tinymix 'TERT_MI2S_RX Audio Mixer MultiMedia1' 0 >/dev/null 2>&1");
        system("tinymix 'MultiMedia2 Mixer SLIM_8_TX' 0 0 >/dev/null 2>&1");
        system("tinymix 'Tfa Mute' 1 >/dev/null 2>&1");
    }
}

static void setup_headphone_mixer(int on) {
    if (on) {
        system("tinymix 'RX_MACRO RX0 MUX' 'AIF1_PB' >/dev/null 2>&1");
        system("tinymix 'RX_MACRO RX1 MUX' 'AIF1_PB' >/dev/null 2>&1");
        system("tinymix 'RX_CDC_DMA_RX_0 Channels' 'Two' >/dev/null 2>&1");
        system("tinymix 'RX INT0_1 MIX1 INP0' 'RX0' >/dev/null 2>&1");
        system("tinymix 'RX INT1_1 MIX1 INP0' 'RX1' >/dev/null 2>&1");
        system("tinymix 'RX INT0 DEM MUX' 'CLSH_DSM_OUT' >/dev/null 2>&1");
        system("tinymix 'RX INT1 DEM MUX' 'CLSH_DSM_OUT' >/dev/null 2>&1");
        system("tinymix 'RX_COMP1 Switch' 1 >/dev/null 2>&1");
        system("tinymix 'RX_COMP2 Switch' 1 >/dev/null 2>&1");
        system("tinymix 'HPHL_COMP Switch' 1 >/dev/null 2>&1");
        system("tinymix 'HPHR_COMP Switch' 1 >/dev/null 2>&1");
        system("tinymix 'HPHL_RDAC Switch' 1 >/dev/null 2>&1");
        system("tinymix 'HPHR_RDAC Switch' 1 >/dev/null 2>&1");
        system("tinymix 'RX_RX0 Digital Volume' 80 >/dev/null 2>&1");
        system("tinymix 'RX_RX1 Digital Volume' 80 >/dev/null 2>&1");
        system("tinymix 'HPHL Volume' 16 >/dev/null 2>&1");
        system("tinymix 'HPHR Volume' 16 >/dev/null 2>&1");
        system("tinymix 'MultiMedia2 Mixer SLIM_8_TX' 1 1 >/dev/null 2>&1");
        system("tinymix 'RX_CDC_DMA_RX_0 Audio Mixer MultiMedia1' 1 >/dev/null 2>&1");
    } else {
        system("tinymix 'RX_CDC_DMA_RX_0 Audio Mixer MultiMedia1' 0 >/dev/null 2>&1");
        system("tinymix 'MultiMedia2 Mixer SLIM_8_TX' 0 0 >/dev/null 2>&1");
        system("tinymix 'HPHL_RDAC Switch' 0 >/dev/null 2>&1");
        system("tinymix 'HPHR_RDAC Switch' 0 >/dev/null 2>&1");
        system("tinymix 'RX_MACRO RX0 MUX' 'ZERO' >/dev/null 2>&1");
        system("tinymix 'RX_MACRO RX1 MUX' 'ZERO' >/dev/null 2>&1");
    }
}

static void stop_existing(void) {
    FILE *f = fopen(PID_FILE, "r");
    if (!f) return;
    int pid = 0;
    if (fscanf(f, "%d", &pid) == 1 && pid > 1 && pid != getpid()) {
        kill(pid, SIGTERM);
        for (int i = 0; i < 25 && kill(pid, 0) == 0; i++) usleep(100000);
        if (kill(pid, 0) == 0) kill(pid, SIGKILL);
    }
    fclose(f);
    unlink(PID_FILE);
}

static void write_pid(void) {
    FILE *f = fopen(PID_FILE, "w");
    if (!f) return;
    fprintf(f, "%d\n", getpid());
    fclose(f);
    chmod(PID_FILE, 0644);
}

static int tune_and_measure(int khz, int *out_dbm, int *out_st) {
    pthread_mutex_lock(&g_fm_lock);
    if (!g_iface) { pthread_mutex_unlock(&g_fm_lock); return -1; }
    g_tuned = 0;
    g_stereo = 0;
    pthread_mutex_lock(&g_rds_lock);
    g_rds_ps[0] = 0;
    g_rds_rt[0] = 0;
    pthread_mutex_unlock(&g_rds_lock);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_FREQ, khz);
    for (int i = 0; i < 15 && !g_tuned; i++) usleep(40000);
    if (!g_tuned) { pthread_mutex_unlock(&g_fm_lock); return -1; }
    usleep(60000);
    g_rmssi_ready = 0;
    int dummy = 0;
    g_iface->get_fm_ctrl(HCI_FM_HELIUM_RMSSI, &dummy);
    for (int i = 0; i < 15 && !g_rmssi_ready; i++) usleep(25000);
    *out_dbm = g_rmssi_ready ? g_rmssi : -128;
    *out_st = g_stereo;
    g_freq = khz;
    g_dbm = *out_dbm;
    pthread_mutex_unlock(&g_fm_lock);
    return 0;
}

static void *cmd_thread(void *arg) {
    (void)arg;
    unlink(CMD_FIFO);
    mkfifo(CMD_FIFO, 0600);
    chmod(CMD_FIFO, 0600); // root-only: prevent unprivileged apps injecting commands
    while (!g_stop) {
        int fd = open(CMD_FIFO, O_RDONLY);
        if (fd < 0) { usleep(100000); continue; }
        char buf[512];
        ssize_t n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = 0;
        char *line = strtok(buf, "\r\n");
        while (line) {
            if (strncmp(line, "TUNE ", 5) == 0) {
                int f = atoi(line + 5);
                if (f >= 76000 && f <= 108000) {
                    int dbm = -128, st = 0;
                    tune_and_measure(f, &dbm, &st);
                    write_state(1);
                }
            } else if (strncmp(line, "VOL ", 4) == 0) {
                int v = atoi(line + 4);
                if (v < 0) v = 0;
                if (v > 100) v = 100;
                g_vol_pct = v;
                write_state(1);
            } else if (strncmp(line, "MUTE ", 5) == 0) {
                g_mute = atoi(line + 5) ? 1 : 0;
                pthread_mutex_lock(&g_fm_lock);
                if (g_iface) g_iface->set_fm_ctrl(HCI_FM_HELIUM_AUDIO_MUTE, g_mute);
                pthread_mutex_unlock(&g_fm_lock);
                write_state(1);
            } else if (strncmp(line, "OUT ", 4) == 0) {
                int next = (strncmp(line + 4, "head", 4) == 0) ? 1 : 0;
                if (next != g_output) {
                    g_output = next;
                    g_switch_out = 1;
                }
                write_state(1);
            } else if (strncmp(line, "REC ", 4) == 0) {
                rec_start(line + 4);
                write_state(1);
            } else if (strcmp(line, "RECSTOP") == 0) {
                rec_stop();
                write_state(1);
            } else if (strcmp(line, "RSSI") == 0) {
                pthread_mutex_lock(&g_fm_lock);
                if (g_iface) {
                    g_rmssi_ready = 0;
                    int d = 0;
                    g_iface->get_fm_ctrl(HCI_FM_HELIUM_RMSSI, &d);
                    for (int i = 0; i < 10 && !g_rmssi_ready; i++) usleep(20000);
                    if (g_rmssi_ready) g_dbm = g_rmssi;
                }
                pthread_mutex_unlock(&g_fm_lock);
                write_state(1);
            } else if (strcmp(line, "OFF") == 0 || strcmp(line, "STOP") == 0) {
                g_stop = 1;
            }
            line = strtok(NULL, "\r\n");
        }
    }
    unlink(CMD_FIFO);
    return NULL;
}

static int run_daemon(int freq, int out_mode, int vol_pct, int secs) {
    void *ta = dlopen("/system/lib64/libtinyalsa.so", RTLD_NOW);
    if (!ta) { fprintf(stderr, "dlopen libtinyalsa: %s\n", dlerror()); return -1; }
    pcm_open_fn p_open = dlsym(ta, "pcm_open");
    pcm_is_ready_fn p_ready = dlsym(ta, "pcm_is_ready");
    pcm_get_error_fn p_err = dlsym(ta, "pcm_get_error");
    pcm_read_fn p_read = dlsym(ta, "pcm_read");
    pcm_write_fn p_write = dlsym(ta, "pcm_write");
    pcm_close_fn p_close = dlsym(ta, "pcm_close");
    if (!p_open || !p_ready || !p_err || !p_read || !p_write || !p_close) return -1;

    g_output = out_mode;
    g_vol_pct = (vol_pct < 0) ? 0 : (vol_pct > 100 ? 100 : vol_pct);
    g_mute = 0;

    g_iface->set_fm_ctrl(HCI_FM_HELIUM_AUDIO, 1);
    int dbm = -128, st = 0;
    tune_and_measure(freq, &dbm, &st);
    write_state(1);

    pthread_t ctid;
    pthread_create(&ctid, NULL, cmd_thread, NULL);

    struct pcm_config cfg;
    memset(&cfg, 0, sizeof(cfg));
    cfg.channels = 2;
    cfg.rate = 48000;
    cfg.period_size = 1024;
    cfg.period_count = 4;
    cfg.format = PCM_FORMAT_S16_LE;

    unsigned int frames = cfg.period_size;
    unsigned int bytes = frames * cfg.channels * 2;
    int16_t *buf = malloc(bytes);
    if (!buf) return -4;

    time_t start_t = time(NULL);
    time_t last_state = 0;

    while (!g_stop && (secs <= 0 || (time(NULL) - start_t) < secs)) {
        int cur_out = g_output;
        g_switch_out = 0;
        if (cur_out == 0) setup_speaker_mixer(1); else setup_headphone_mixer(1);

        struct pcm *in = p_open(0, 1, PCM_IN, &cfg);
        struct pcm *out = p_open(0, 0, PCM_OUT, &cfg);
        if (!in || !p_ready(in) || !out || !p_ready(out)) {
            fprintf(stderr, "pcm_open failed\n");
            if (out) p_close(out);
            if (in) p_close(in);
            if (cur_out == 0) setup_speaker_mixer(0); else setup_headphone_mixer(0);
            break;
        }

        while (!g_stop && !g_switch_out && (secs <= 0 || (time(NULL) - start_t) < secs)) {
            if (p_read(in, buf, bytes) != 0) break;

            // Record clean raw FM audio before speaker mute/volume scaling (cap < 4 GiB RIFF limit)
            pthread_mutex_lock(&g_rec_lock);
            if (g_rec_fp && g_rec_bytes <= 0xFFFF0000U - bytes) {
                fwrite(buf, 1, bytes, g_rec_fp);
                g_rec_bytes += bytes;
            }
            pthread_mutex_unlock(&g_rec_lock);

            int mute = g_mute;
            int vol = g_vol_pct;
            int nsamples = (int)(frames * cfg.channels);
            if (mute || vol == 0) {
                memset(buf, 0, bytes);
            } else if (vol != 100) {
                int gain_q10 = (vol * 1024) / 100;
                for (int i = 0; i < nsamples; i++) {
                    int32_t v = ((int32_t)buf[i] * gain_q10) >> 10;
                    if (v > 32767) v = 32767;
                    if (v < -32768) v = -32768;
                    buf[i] = (int16_t)v;
                }
            }
            if (p_write(out, buf, bytes) != 0) break;

            time_t now = time(NULL);
            if (now != last_state) {
                last_state = now;
                write_state(1);
            }
        }

        p_close(out);
        p_close(in);
        if (cur_out == 0) setup_speaker_mixer(0); else setup_headphone_mixer(0);
    }

    rec_stop();
    free(buf);
    pthread_mutex_lock(&g_fm_lock);
    if (g_iface) {
        g_iface->set_fm_ctrl(HCI_FM_HELIUM_AUDIO_MUTE, 1);
        g_iface->set_fm_ctrl(HCI_FM_HELIUM_AUDIO, 0);
    }
    pthread_mutex_unlock(&g_fm_lock);
    return 0;
}

static void usage(const char *p) {
    printf("Usage:\n");
    printf("  %s scan\n", p);
    printf("  %s speaker <freq_khz> [secs=0] [vol_pct=55]\n", p);
    printf("  %s headphones <freq_khz> [secs=0] [vol_pct=55]\n", p);
    printf("  %s cmd \"<TUNE freq|VOL pct|MUTE 0/1|OUT speaker/headphones|REC path|RECSTOP|RSSI|OFF>\"\n", p);
    printf("  %s record <freq_khz> [secs=5] [out.wav]\n", p);
    printf("  %s stop\n", p);
    printf("  %s status\n", p);
}

int main(int argc, char **argv) {
    const char *mode = (argc > 1) ? argv[1] : "scan";

    if (strcmp(mode, "stop") == 0) {
        int fd = open(CMD_FIFO, O_WRONLY | O_NONBLOCK);
        if (fd >= 0) { (void)write(fd, "OFF\n", 4); close(fd); usleep(300000); }
        stop_existing();
        setup_speaker_mixer(0);
        setup_headphone_mixer(0);
        unlink(CMD_FIFO);
        unlink(STATE_FILE);
        printf("Stopped.\n");
        return 0;
    }
    if (strcmp(mode, "cmd") == 0 && argc > 2) {
        int fd = open(CMD_FIFO, O_WRONLY | O_NONBLOCK);
        if (fd < 0) { fprintf(stderr, "FM daemon not running\n"); return 1; }
        char line[512];
        snprintf(line, sizeof(line), "%s\n", argv[2]);
        (void)write(fd, line, strlen(line));
        close(fd);
        return 0;
    }
    if (strcmp(mode, "status") == 0) {
        FILE *f = fopen(STATE_FILE, "r");
        if (!f) { printf("power=0\n"); return 0; }
        char line[256];
        while (fgets(line, sizeof(line), f)) fputs(line, stdout);
        fclose(f);
        return 0;
    }
    if (strcmp(mode, "-h") == 0 || strcmp(mode, "--help") == 0) {
        usage(argv[0]);
        return 0;
    }

    stop_existing();
    signal(SIGINT, on_sig);
    signal(SIGTERM, on_sig);
    write_pid();

    void *h = dlopen("/system_ext/lib64/fm_helium.so", RTLD_NOW | RTLD_GLOBAL);
    if (!h) { fprintf(stderr, "dlopen fm_helium: %s\n", dlerror()); unlink(PID_FILE); return 1; }
    g_iface = dlsym(h, "FM_HELIUM_LIB_INTERFACE");
    if (!g_iface) { fprintf(stderr, "dlsym FM_HELIUM_LIB_INTERFACE: %s\n", dlerror()); unlink(PID_FILE); return 1; }

    fm_hal_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.size = sizeof(cbs);
    for (int i = 0; i < 33; i++) cbs.cbs[i] = (void *)cb_noop;
    cbs.cbs[0]  = (void *)cb_enabled;
    cbs.cbs[1]  = (void *)cb_tune;
    cbs.cbs[5]  = (void *)cb_stereo;
    cbs.cbs[8]  = (void *)cb_rt;
    cbs.cbs[9]  = (void *)cb_ps;
    cbs.cbs[13] = (void *)cb_disabled;
    cbs.cbs[29] = (void *)cb_stn_prm;

    if (g_iface->hal_init(&cbs) != 0) { fprintf(stderr, "hal_init failed\n"); unlink(PID_FILE); return 2; }
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_STATE, 1);
    for (int i = 0; i < 50 && !g_enabled; i++) usleep(100000);
    if (!g_enabled) { fprintf(stderr, "FM enable timeout\n"); unlink(PID_FILE); return 3; }

    g_iface->set_fm_ctrl(HCI_FM_HELIUM_LOWER_BAND, 87500);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_UPPER_BAND, 108000);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_SPACING, 1);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_AUDIO_MUTE, 0);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_RDSON, 1);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_RDSGROUP_PROC, 0xFF);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_RDSGROUP_MASK, 0x3F);
    g_iface->set_fm_ctrl(HCI_FM_HELIUM_PSALL, 1);

    if (strcmp(mode, "scan") == 0) {
        g_scanning = 1;
        stn_t list[220];
        int n = 0;
        for (int f = 87500; f <= 108000 && !g_stop; f += 100) {
            int dbm = -128, st = 0;
            if (tune_and_measure(f, &dbm, &st) == 0) {
                list[n++] = (stn_t){f, dbm, st};
            }
        }
        g_scanning = 0;
        qsort(list, n, sizeof(stn_t), cmp_stn);
        for (int i = 0; i < n && i < 80; i++) {
            if (list[i].dbm >= -108) {
                printf("%d %d %s\n", list[i].freq, list[i].dbm, list[i].stereo ? "STEREO" : "MONO");
            }
        }
        fflush(stdout);
    } else if (strcmp(mode, "speaker") == 0 || strcmp(mode, "headphones") == 0 || strcmp(mode, "play") == 0) {
        int out_mode = (strcmp(mode, "headphones") == 0) ? 1 : 0;
        int freq = (argc > 2) ? atoi(argv[2]) : 102300;
        int secs = (argc > 3) ? atoi(argv[3]) : 0;
        int vol  = (argc > 4) ? atoi(argv[4]) : 55;
        run_daemon(freq, out_mode, vol, secs);
    } else if (strcmp(mode, "record") == 0) {
        int freq = (argc > 2) ? atoi(argv[2]) : 102300;
        int secs = (argc > 3) ? atoi(argv[3]) : 5;
        const char *out = (argc > 4) ? argv[4] : "/data/local/tmp/fm_station.wav";
        rec_start(out);
        run_daemon(freq, 0, 0, secs);
    } else {
        usage(argv[0]);
    }

    pthread_mutex_lock(&g_fm_lock);
    if (g_iface) g_iface->set_fm_ctrl(HCI_FM_HELIUM_STATE, 0);
    pthread_mutex_unlock(&g_fm_lock);
    for (int i = 0; i < 20 && !g_disabled; i++) usleep(100000);
    unlink(CMD_FIFO);
    unlink(STATE_FILE);
    unlink(PID_FILE);
    _exit(0);
}
