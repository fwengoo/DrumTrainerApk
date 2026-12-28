package com.drumtrainer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Lines a recording of a song up with the MIDI-based chart, one drum hit at a time.
 *
 * Input: the "reference" audio (Songsterr's synth render, which matches the MIDI exactly) and the real recording,
 * both as 16-bit stereo 44.1 kHz, plus every drum note of the chart (time on the reference timeline, lane).
 * Output: for every note, the moment that hit actually happens in the recording, and a smooth time map for the rest
 * (beats for the metronome, etc).
 *
 * Stages (each one measured against a known answer, see docs/ALIGNMENT.md):
 *  1. offset track:   a smooth "recording minus reference" offset found by Viterbi over windowed cross-correlation of band onsets
 *  2. local fix:      2 s windows of drum/guitar onset envelopes nudge the map by up to 60 ms
 *  3. per-hit match:  each drum hit's own onset pattern (in the bands its lane lives in) is located in the recording, +-80 ms
 *  4. second pass:    notes pull the map to them, then each hit is measured again +-50 ms from the improved map
 * Pure Java, no Android classes, so it can be tested on a desktop.
 */
public final class AlignCore {
    public interface Progress { void update(float p); }

    public static final class Result {
        public double step = 0.05;
        /** orig time of reference time i*step */
        public double[] map;
        /** orig time of each input note */
        public double[] noteOrig;
        /** 0..1 how well each note's hit pattern matched */
        public float[] noteConf;
        public double matched;          // share of notes with confidence >= 0.6
        public double meanOffsetMs;     // median(orig - ref) over notes
    }

    static final double MIN_CONF = Double.parseDouble(System.getProperty("align.minConf", "0.4"));
    static final int SR = 22050, N = 1024, HOP = 128;
    static final double FH = (double) HOP / SR, H2 = 2.0 * FH;

    // ---------------------------------------------------------------- audio -> mono 22.05 kHz
    static float[] mono22(short[] st, int frames) {
        final int T = 31, C = T / 2;
        double[] h = new double[T];
        double fc = 10000.0 / 44100.0, sum = 0;
        for (int k = 0; k < T; k++) {
            double x = k - C;
            double s = x == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * x) / (Math.PI * x);
            h[k] = s * (0.54 - 0.46 * Math.cos(2 * Math.PI * k / (T - 1)));
            sum += h[k];
        }
        for (int k = 0; k < T; k++) h[k] /= sum;
        float[] m = new float[frames];
        for (int i = 0; i < frames; i++) m[i] = (st[2 * i] + st[2 * i + 1]) * (0.5f / 32768f);
        int n = frames / 2;
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            int c = 2 * i;
            double a = 0;
            for (int k = 0; k < T; k++) {
                int j = c + k - C;
                if (j >= 0 && j < frames) a += h[k] * m[j];
            }
            out[i] = (float) a;
        }
        return out;
    }

    // ---------------------------------------------------------------- spectral features
    static final class Feat {
        float[][] flux = new float[4][];   // low, mid, snr, hi onset strength per HOP frame
        float[][] f32;                     // 32 log bands flux, every second frame
        int n;
    }

    private static final int[][] BAND_BINS = new int[4][2];
    private static int[][] B32;
    static {
        double[][] rng = {{30, 150}, {150, 1500}, {1500, 6000}, {6000, 10500}};
        for (int b = 0; b < 4; b++) { BAND_BINS[b][0] = firstBin(rng[b][0]); BAND_BINS[b][1] = firstBin(rng[b][1]); }
        B32 = new int[33][1];
        double r = Math.pow(10000.0 / 60.0, 1.0 / 32);
        for (int k = 0; k <= 32; k++) B32[k][0] = firstBin(60.0 * Math.pow(r, k));
    }
    private static int firstBin(double f) { return (int) Math.ceil(f * N / SR - 1e-9); }   // first k with k*SR/N >= f

    /** in-place radix-2 complex FFT */
    static void fft(double[] re, double[] im, double[] cs, double[] sn) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int i = 0; i < n; i += len) {
                for (int k = 0; k < half; k++) {
                    double wr = cs[k * step], wi = -sn[k * step];
                    int a = i + k, b = a + half;
                    double xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                }
            }
        }
    }

    static Feat features(float[] x) {
        int nfr = x.length / HOP + 1;
        Feat F = new Feat();
        F.n = nfr;
        double[] w = new double[N];
        double wsum = 0;
        for (int i = 0; i < N; i++) { w[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N); wsum += w[i]; }
        double[] cs = new double[N / 2], sn = new double[N / 2];
        for (int i = 0; i < N / 2; i++) { cs[i] = Math.cos(2 * Math.PI * i / N); sn[i] = Math.sin(2 * Math.PI * i / N); }
        float[][] L = new float[4][nfr];
        int n32 = (nfr + 1) / 2;
        float[][] L32 = new float[32][n32];
        double[] re = new double[N], im = new double[N];
        double scale = 1.0 / (wsum * wsum);
        for (int f0 = 0; f0 < nfr; f0 += 2) {
            // two real frames in one complex FFT
            for (int i = 0; i < N; i++) {
                int a = f0 * HOP - N / 2 + i, b = (f0 + 1) * HOP - N / 2 + i;
                re[i] = (a >= 0 && a < x.length) ? x[a] * w[i] : 0;
                im[i] = (f0 + 1 < nfr && b >= 0 && b < x.length) ? x[b] * w[i] : 0;
            }
            fft(re, im, cs, sn);
            double[] p1 = new double[N / 2 + 1], p2 = new double[N / 2 + 1];
            for (int k = 0; k <= N / 2; k++) {
                int m = (N - k) & (N - 1);
                double ar = 0.5 * (re[k] + re[m]), ai = 0.5 * (im[k] - im[m]);
                double br = 0.5 * (im[k] + im[m]), bi = -0.5 * (re[k] - re[m]);
                p1[k] = (ar * ar + ai * ai) * scale; p2[k] = (br * br + bi * bi) * scale;
            }
            for (int pass = 0; pass < 2; pass++) {
                int f = f0 + pass;
                if (f >= nfr) break;
                double[] p = pass == 0 ? p1 : p2;
                for (int b = 0; b < 4; b++) {
                    double s = 0;
                    for (int k = BAND_BINS[b][0]; k < BAND_BINS[b][1]; k++) s += p[k];
                    L[b][f] = (float) Math.log1p(1e4 * s);
                }
                if (pass == 0) {
                    int j = f / 2;
                    for (int b = 0; b < 32; b++) {
                        double s = 0; int lo = B32[b][0], hi = B32[b + 1][0];
                        for (int k = lo; k < hi; k++) s += p[k];
                        L32[b][j] = hi > lo ? (float) Math.log1p(1e4 * s) : 0f;
                    }
                }
            }
        }
        for (int b = 0; b < 4; b++) {
            F.flux[b] = new float[nfr];
            for (int f = 1; f < nfr; f++) F.flux[b][f] = Math.max(0f, L[b][f] - L[b][f - 1]);
        }
        F.f32 = new float[32][n32];
        for (int b = 0; b < 32; b++) for (int j = 1; j < n32; j++) F.f32[b][j] = Math.max(0f, L32[b][j] - L32[b][j - 1]);
        return F;
    }

    // ---------------------------------------------------------------- small numeric helpers
    static double interp(double[] xs, double[] ys, double x) {
        int n = xs.length;
        if (x <= xs[0]) return ys[0];
        if (x >= xs[n - 1]) return ys[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) { int m = (lo + hi) >>> 1; if (xs[m] <= x) lo = m; else hi = m; }
        double t = (x - xs[lo]) / (xs[hi] - xs[lo]);
        return ys[lo] + t * (ys[hi] - ys[lo]);
    }
    /** evenly spaced samples (spacing dx, first at x0) */
    static double interpU(double[] y, double x0, double dx, double x) {
        double p = (x - x0) / dx;
        if (p <= 0) return y[0];
        if (p >= y.length - 1) return y[y.length - 1];
        int i = (int) p; double t = p - i;
        return y[i] + t * (y[i + 1] - y[i]);
    }
    static float[] gauss(float[] a, double sigma) {
        int r = (int) (4 * sigma + 0.5), n = a.length;
        double[] k = new double[2 * r + 1]; double s = 0;
        for (int i = -r; i <= r; i++) { k[i + r] = Math.exp(-0.5 * i * i / (sigma * sigma)); s += k[i + r]; }
        float[] o = new float[n];
        for (int i = 0; i < n; i++) {
            double acc = 0;
            for (int j = -r; j <= r; j++) {
                int idx = i + j;                    // 'reflect' (scipy default): d c b a | a b c d | d c b a
                if (idx < 0) idx = -idx - 1;
                if (idx >= n) idx = 2 * n - idx - 1;
                if (idx < 0) idx = 0; if (idx >= n) idx = n - 1;
                acc += k[j + r] * a[idx];
            }
            o[i] = (float) (acc / s);
        }
        return o;
    }
    static double[] gaussD(double[] a, double sigma) {
        float[] f = new float[a.length];
        for (int i = 0; i < a.length; i++) f[i] = (float) a[i];
        float[] g = gauss(f, sigma);
        double[] o = new double[a.length];
        for (int i = 0; i < a.length; i++) o[i] = g[i];
        return o;
    }
    static double std(float[] a) {
        double m = 0; for (float v : a) m += v; m /= a.length;
        double s = 0; for (float v : a) s += (v - m) * (v - m);
        return Math.sqrt(s / a.length);
    }

    // ---------------------------------------------------------------- stage 0/1: smooth offset track
    /** coarse whole-song lag (orig - ref) in seconds from the envelope cross-correlation */
    static double coarseLag(Feat s, Feat o) {
        double[] es = envelope(s), eo = envelope(o);
        int maxLag = (int) (20.0 / (4 * H2));
        double best = -1e18; int bl = 0;
        for (int l = -maxLag; l <= maxLag; l++) {
            double acc = 0; int cnt = 0;
            for (int i = 0; i < es.length; i++) {
                int j = i + l;
                if (j < 0 || j >= eo.length) continue;
                acc += es[i] * eo[j]; cnt++;
            }
            if (cnt < es.length / 2) continue;
            acc /= Math.sqrt(cnt);
            if (acc > best) { best = acc; bl = l; }
        }
        return bl * 4 * H2;
    }
    private static double[] envelope(Feat f) {
        int n = f.f32[0].length / 4;
        double[] e = new double[n]; double mean = 0;
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (int j = 0; j < 4; j++) for (int b = 0; b < 32; b++) s += f.f32[b][4 * i + j];
            e[i] = s; mean += s;
        }
        mean /= Math.max(1, n);
        for (int i = 0; i < n; i++) e[i] -= mean;
        return e;
    }

    /** Viterbi over windowed normalised cross-correlation. Returns {centers, offsets} in seconds. */
    static double[][] offsetTrack(final Feat s, final Feat o, double center, final double[] noteT, final int[] cls, final float[][] pes, final float[][] peo) {
        final int nf = (int) (4.0 / H2), hf = (int) (1.0 / H2), ml = (int) (1.5 / H2), c0 = (int) Math.round(center / H2);
        final int n = s.f32[0].length, m = o.f32[0].length, K = 2 * ml + 1;
        final int nw = Math.max(1, (n - nf + hf - 1) / hf);
        final double[] Eo = new double[m + 1];
        for (int i = 0; i < m; i++) { double e = 0; for (int b = 0; b < 32; b++) { double v = o.f32[b][i]; e += v * v; } Eo[i + 1] = Eo[i] + e; }
        final float[][] S = new float[nw][K];
        int th = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        final int[] next = {0};
        Thread[] ts = new Thread[th];
        for (int t = 0; t < th; t++) {
            ts[t] = new Thread(new Runnable() { public void run() {
                while (true) {
                    int wi; synchronized (next) { wi = next[0]++; }
                    if (wi >= nw) return;
                    int s0 = wi * hf;
                    if (s0 + nf > n) continue;
                    double na = 0;
                    for (int b = 0; b < 32; b++) for (int i = 0; i < nf; i++) { double v = s.f32[b][s0 + i]; na += v * v; }
                    na = Math.sqrt(na);
                    if (na < 1e-6) continue;
                    for (int q = 0; q < K; q++) {
                        int lag = c0 - ml + q, base = s0 + lag;
                        double cc = 0;
                        for (int b = 0; b < 32; b++) {
                            float[] a = s.f32[b], r = o.f32[b];
                            int i0 = Math.max(0, -base), i1 = Math.min(nf, m - base);
                            double acc = 0;
                            for (int i = i0; i < i1; i++) acc += a[s0 + i] * r[base + i];
                            cc += acc;
                        }
                        int lo = Math.min(Math.max(base, 0), m), hi = Math.min(Math.max(base + nf, 0), m);
                        double E = Eo[hi] - Eo[lo];
                        S[wi][q] = (float) (cc / (na * Math.sqrt(E) + 1e-9));
                    }
                    addNoteEvidence(S[wi], s0 * H2, (s0 + nf) * H2, c0 - ml, noteT, cls, pes, peo);
                }
            }});
            ts[t].start();
        }
        for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { } }
        // Viterbi, max sum S - lam*(dlag/0.04)^2
        int dm = (int) (0.1 / H2); double lam = 0.6;
        double[] pen = new double[2 * dm + 1];
        for (int j = 0; j < pen.length; j++) { double d = (j - dm) * H2 / 0.04; pen[j] = lam * d * d; }
        double[][] V = new double[nw][K]; int[][] Bk = new int[nw][K];
        for (int q = 0; q < K; q++) V[0][q] = S[0][q];
        for (int t = 1; t < nw; t++) {
            for (int q = 0; q < K; q++) {
                double best = -1e18; int arg = q;
                for (int j = 0; j < pen.length; j++) {
                    int src = q - (j - dm);
                    if (src < 0 || src >= K) continue;
                    double c = V[t - 1][src] - pen[j];
                    if (c > best) { best = c; arg = src; }
                }
                V[t][q] = best + S[t][q]; Bk[t][q] = arg;
            }
        }
        int[] path = new int[nw];
        int bq = 0; for (int q = 1; q < K; q++) if (V[nw - 1][q] > V[nw - 1][bq]) bq = q;
        path[nw - 1] = bq;
        for (int t = nw - 1; t > 0; t--) path[t - 1] = Bk[t][path[t]];
        double[] cen = new double[nw], off = new double[nw];
        for (int t = 0; t < nw; t++) { cen[t] = (t * hf + nf / 2.0) * H2; off[t] = (c0 - ml + path[t]) * H2; }
        return new double[][]{cen, off};
    }

    /** Drum hits in a window vote for the offsets at which their own onset pattern shows up in the recording (resolves beat-sized look-alikes). */
    static void addNoteEvidence(float[] row, double t0, double t1, int lag0, double[] noteT, int[] cls, float[][] es, float[][] eo) {
        final double alpha = 2.0, half = 0.06;
        int n = (int) (2 * half / FH) + 1, L = eo[0].length, K = row.length;
        double wsum = 0; double[] acc = new double[K];
        for (int k = 0; k < noteT.length; k++) {
            double t = noteT[k];
            if (t < t0 || t >= t1) continue;
            int c = cls[k]; int[] bands = LANEB[c]; int nb = bands.length, len = nb * n;
            int is = (int) Math.round((t - half) / FH);
            if (is < 0 || is + n > es[0].length) continue;
            double[] a = new double[len]; double ma = 0;
            for (int q = 0; q < nb; q++) for (int i = 0; i < n; i++) { a[q * n + i] = es[bands[q]][is + i]; ma += a[q * n + i]; }
            ma /= len; double na = 0;
            for (int i = 0; i < len; i++) { a[i] -= ma; na += a[i] * a[i]; }
            na = Math.sqrt(na);
            if (na < 1e-6) continue;
            double w = LANEW[c]; wsum += w;
            double[] v = new double[len];
            for (int q = 0; q < K; q++) {
                int io = is + (int) Math.round((lag0 + q) * H2 / FH);
                if (io < 0 || io + n > L) continue;
                double mv = 0;
                for (int b = 0; b < nb; b++) for (int i = 0; i < n; i++) { double x = eo[bands[b]][io + i]; v[b * n + i] = x; mv += x; }
                mv /= len; double nv = 0, dot = 0;
                for (int i = 0; i < len; i++) { double x = v[i] - mv; nv += x * x; dot += x * a[i]; }
                acc[q] += w * dot / (na * Math.sqrt(nv) + 1e-9);
            }
        }
        if (wsum > 0) for (int q = 0; q < K; q++) row[q] += (float) (alpha * acc[q] / wsum);
    }

    // ---------------------------------------------------------------- stage 2: local onset-envelope refinement
    /** map as samples every 0.01 s of reference time: orig time */
    static double[] sampleMap(MapFn f, double dur) {
        int n = (int) ((dur + 5) / 0.01) + 1; double[] a = new double[n];
        for (int i = 0; i < n; i++) a[i] = f.at(i * 0.01);
        return a;
    }
    interface MapFn { double at(double t); }

    static double[][] refine(final double[] mapArr, Feat s, Feat o, double dur, int iters) {
        // returns the refined map samples (0.01 s grid)
        int[] sel = {0, 1, 2};
        int nfo = o.n;
        float[] eo = new float[nfo], esFull = new float[s.n];
        for (int b : sel) {
            double so = std(o.flux[b]), ss = std(s.flux[b]);
            for (int i = 0; i < nfo; i++) eo[i] += o.flux[b][i] / so;
            for (int i = 0; i < s.n; i++) esFull[i] += s.flux[b][i] / ss;
        }
        eo = gauss(eo, 1.0);
        double[] cur = mapArr.clone();
        double win = 2.0, hop = 1.0, maxlag = 0.06, smooth = 1.0;
        for (int it = 0; it < iters; it++) {
            int ng = cur.length;
            double[] sg = new double[ng], og = new double[ng];
            double mx = -1e18;
            for (int i = 0; i < ng; i++) { sg[i] = i * 0.01; mx = Math.max(mx, cur[i]); og[i] = mx; }
            float[] es = new float[nfo];
            for (int i = 0; i < nfo; i++) {
                double st = interp(og, sg, i * FH);
                es[i] = (float) interpU(toD(esFull), 0, FH, st);
            }
            es = gauss(es, 1.0);
            int ml = (int) (maxlag / FH);
            int nc = 0; for (double c = win / 2; c < dur - win / 2; c += hop) nc++;
            double[] centers = new double[nc], lag = new double[nc], wt = new double[nc];
            for (int ci = 0; ci < nc; ci++) {
                double c = win / 2 + ci * hop; centers[ci] = c;
                int i0 = (int) ((c - win / 2) / FH), i1 = (int) ((c + win / 2) / FH);
                if (i1 > nfo) i1 = nfo;
                int len = i1 - i0;
                double ma = 0, mb = 0;
                for (int i = i0; i < i1; i++) { ma += eo[i]; mb += es[i]; }
                ma /= len; mb /= len;
                double na = 0, nb = 0;
                for (int i = i0; i < i1; i++) { na += (eo[i] - ma) * (eo[i] - ma); nb += (es[i] - mb) * (es[i] - mb); }
                if (na < 1e-9 || nb < 1e-9) continue;
                na = Math.sqrt(na); nb = Math.sqrt(nb);
                double[] cc = new double[2 * ml + 1];
                for (int k = -ml; k <= ml; k++) {
                    double acc = 0;
                    for (int i = 0; i < len; i++) { int j = i + k; if (j < 0 || j >= len) continue; acc += (eo[i0 + j] - ma) * (es[i0 + i] - mb); }
                    cc[k + ml] = acc / (na * nb + 1e-9);
                }
                int j = 0; for (int q = 1; q < cc.length; q++) if (cc[q] > cc[j]) j = q;
                double d = 0;
                if (j > 0 && j < cc.length - 1) { double den = cc[j - 1] - 2 * cc[j] + cc[j + 1]; d = den != 0 ? 0.5 * (cc[j - 1] - cc[j + 1]) / den : 0; }
                lag[ci] = (j - ml + d) * FH; wt[ci] = Math.max(cc[j], 0);
            }
            double[] lw = new double[nc]; for (int i = 0; i < nc; i++) lw[i] = lag[i] * wt[i];
            double sgm = smooth / hop;
            double[] num = gaussD(lw, sgm), den = gaussD(wt, sgm), sm = new double[nc];
            for (int i = 0; i < nc; i++) sm[i] = num[i] / (den[i] + 1e-9);
            double[] nxt = new double[ng];
            for (int i = 0; i < ng; i++) nxt[i] = cur[i] + interp(centers, sm, cur[i]);
            cur = nxt;
        }
        return new double[][]{cur};
    }
    private static double[] toD(float[] a) { double[] d = new double[a.length]; for (int i = 0; i < a.length; i++) d[i] = a[i]; return d; }

    // ---------------------------------------------------------------- stage 3/4: per-hit matching
    static final int KICK = 0, SNARE = 1, HAT = 2, TOM = 3, CYM = 4;
    // band indices: 0 low, 1 mid, 2 snr, 3 hi
    static final int[][] LANEB = {{0}, {2, 1}, {3, 2}, {1, 0}, {3, 2}};
    static final double[] LANEW = {1.0, 1.0, 0.4, 0.7, 0.4};
    static int laneClass(int lane) {      // chart lanes: 0 kick,1 snare,2 hat,3..5 toms,6 crash,7 ride
        switch (lane) { case 0: return KICK; case 1: return SNARE; case 2: return HAT; case 3: case 4: case 5: return TOM; default: return CYM; }
    }

    /** robust local-linear smoother of (t, off) with weights */
    static final class Smoother {
        final double[] tt, oo, ww; final double win;
        Smoother(double[] t, double[] o, double[] w, double win) {
            int c = 0; for (int i = 0; i < t.length; i++) if (!Double.isNaN(o[i]) && w[i] > 0) c++;
            tt = new double[c]; oo = new double[c]; ww = new double[c]; c = 0;
            for (int i = 0; i < t.length; i++) if (!Double.isNaN(o[i]) && w[i] > 0) { tt[c] = t[i]; oo[c] = o[i]; ww[c] = w[i]; c++; }
            this.win = win;
        }
        double at(double x) {
            int n = tt.length;
            if (n == 0) return 0;
            int lo = lowerBound(x - win), hi = lowerBound(x + win);
            int cnt = hi - lo;
            if (cnt < 4) return interp(tt, oo, x);
            double[] k = new double[cnt], dx = new double[cnt], y = new double[cnt];
            for (int i = 0; i < cnt; i++) {
                double d = Math.abs(tt[lo + i] - x) / win; double a = 1 - d * d * d;
                k[i] = a * a * a * ww[lo + i]; dx[i] = tt[lo + i] - x; y[i] = oo[lo + i];
            }
            double b0 = 0;
            for (int rep = 0; rep < 2; rep++) {
                double s0 = 0, s1 = 0, s2 = 0, t0 = 0, t1 = 0;
                for (int i = 0; i < cnt; i++) { s0 += k[i]; s1 += k[i] * dx[i]; s2 += k[i] * dx[i] * dx[i]; t0 += k[i] * y[i]; t1 += k[i] * dx[i] * y[i]; }
                s0 += 1e-9; s2 += 1e-9;
                double det = s0 * s2 - s1 * s1;
                b0 = (s2 * t0 - s1 * t1) / det; double b1 = (s0 * t1 - s1 * t0) / det;
                double[] res = new double[cnt];
                for (int i = 0; i < cnt; i++) res[i] = Math.abs(y[i] - b0 - b1 * dx[i]);
                double[] sr = res.clone(); Arrays.sort(sr);
                double med = cnt % 2 == 1 ? sr[cnt / 2] : 0.5 * (sr[cnt / 2 - 1] + sr[cnt / 2]);
                double sc = 1.4826 * med + 1e-4;
                for (int i = 0; i < cnt; i++) { double r = res[i] / (2.5 * sc); k[i] *= 1.0 / (1 + r * r); }
            }
            return b0;
        }
        private int lowerBound(double v) {
            int lo = 0, hi = tt.length;
            while (lo < hi) { int m = (lo + hi) >>> 1; if (tt[m] < v) lo = m + 1; else hi = m; }
            return lo;
        }
    }

    /**
     * How strongly this audio has onsets exactly where the chart has drum hits (about 10 for Songsterr's own render of the MIDI,
     * about 3 for a real recording, about 1.5 when the timing is off). Used to tell the two audio files apart.
     */
    public static double drumFit(short[] st, int frames, double[] times) {
        Feat f = features(mono22(st, frames));
        int n = f.n; float[] env = new float[n];
        for (int b = 0; b < 3; b++) { double sd = std(f.flux[b]); if (sd < 1e-9) continue; for (int i = 0; i < n; i++) env[i] += f.flux[b][i] / sd; }
        float[] sm = new float[n];
        for (int i = 0; i < n; i++) { double a = 0; int c = 0; for (int j = Math.max(0, i - 1); j <= Math.min(n - 1, i + 1); j++) { a += env[j]; c++; } sm[i] = (float) (a / c); }
        double mean = 0; for (float v : sm) mean += v; mean /= n;
        if (mean < 1e-9 || times.length == 0) return 0;
        int w = (int) (0.03 / FH); double acc = 0; int cnt = 0;
        for (double t : times) {
            int i = (int) (t / FH); if (i < 0 || i >= n) continue;
            float m = 0; for (int j = Math.max(0, i - w); j <= Math.min(n - 1, i + w); j++) m = Math.max(m, sm[j]);
            acc += m; cnt++;
        }
        return cnt == 0 ? 0 : acc / cnt / mean;
    }

    public static Result align(short[] syn, int synFrames, short[] org, int orgFrames, double[] noteT, int[] noteLane, Progress pr) {
        if (pr == null) pr = new Progress() { public void update(float p) { } };
        float[] ms = mono22(syn, synFrames), mo = mono22(org, orgFrames);
        pr.update(0.03f);
        Feat fs = features(ms); pr.update(0.20f);
        Feat fo = features(mo); pr.update(0.38f);
        double dur = ms.length / (double) SR;
        final double center = coarseLag(fs, fo);
        if (System.getProperty("align.debug") != null) System.err.println("coarse lag " + center);
        int nN = noteT.length;
        int[] cls = new int[nN]; for (int i = 0; i < nN; i++) cls[i] = laneClass(noteLane[i]);
        float[][] es = new float[4][], eo = new float[4][];
        for (int b = 0; b < 4; b++) {
            float[] a = fs.flux[b].clone(); double sd = std(a); for (int i = 0; i < a.length; i++) a[i] /= sd; es[b] = gauss(a, 1.0);
            float[] c = fo.flux[b].clone(); sd = std(c); for (int i = 0; i < c.length; i++) c[i] /= sd; eo[b] = gauss(c, 1.0);
        }
        double[][] tr = offsetTrack(fs, fo, center, noteT, cls, es, eo);
        final double[] cen = tr[0], off = tr[1];
        pr.update(0.75f);
        if (System.getProperty("align.debug") != null) for (int i = 0; i < cen.length; i += 20) System.err.println("track " + cen[i] + " " + off[i]);
        double[] m0 = sampleMap(new MapFn() { public double at(double t) { return t + interp(cen, off, t); } }, dur);
        double[] m1 = refine(m0, fs, fo, dur, 2)[0];
        pr.update(0.82f);
        final double[] map = m1;
        // ---- per-hit
        int n = noteT.length;
        if (n < 4) {                         // nothing to measure: the smooth map is all there is
            Result r0 = new Result();
            int mn0 = (int) ((dur + 2) / r0.step) + 1; r0.map = new double[mn0];
            double pv = -1e18;
            for (int i = 0; i < mn0; i++) { double v = Math.max(pv, interpU(map, 0, 0.01, i * r0.step)); r0.map[i] = pv = v; }
            r0.noteOrig = new double[n]; r0.noteConf = new float[n];
            for (int i = 0; i < n; i++) r0.noteOrig[i] = interpU(map, 0, 0.01, noteT[i]);
            pr.update(1f);
            return r0;
        }
        Integer[] ord = new Integer[n]; for (int i = 0; i < n; i++) ord[i] = i;
        final double[] nt = noteT;
        Arrays.sort(ord, new java.util.Comparator<Integer>() { public int compare(Integer a, Integer b) { return Double.compare(nt[a], nt[b]); } });
        List<int[]> groups = new ArrayList<int[]>();
        for (int i = 0; i < n; ) {
            int j = i;
            while (j + 1 < n && noteT[ord[j + 1]] - noteT[ord[i]] <= 0.008) j++;
            int[] g = new int[j - i + 1]; for (int q = i; q <= j; q++) g[q - i] = ord[q];
            groups.add(g); i = j + 1;
        }
        int ng = groups.size();
        double[] gt = new double[ng];
        for (int gi = 0; gi < ng; gi++) { double s = 0; int[] g = groups.get(gi); for (int k : g) s += noteT[k]; gt[gi] = s / g.length; }
        MapFn baseFn = new MapFn() { public double at(double t) { return interpU(map, 0, 0.01, t); } };
        MapFn base = baseFn;
        double[] d = new double[ng]; double[] conf = new double[ng];
        double maxTime = 0; for (double t : noteT) maxTime = Math.max(maxTime, t);
        for (int ps = 0; ps < 2; ps++) {
            double maxd = ps == 0 ? 0.08 : 0.05;
            measure(es, eo, noteT, cls, groups, gt, base, 0.06, maxd, d, conf);
            pr.update(0.82f + 0.09f * (ps + 1));
            if (ps == 0) {
                double[] offs = new double[ng], w = new double[ng];
                for (int gi = 0; gi < ng; gi++) { offs[gi] = base.at(gt[gi]) + d[gi] - gt[gi]; double c = Math.min(Math.max(conf[gi], 0), 1); w[gi] = c * c; }
                Smoother sm = new Smoother(gt, offs, w, 1.5);
                int gn = (int) ((maxTime + 30) / 0.05) + 1;
                final double[] gs = new double[gn], so = new double[gn];
                for (int i = 0; i < gn; i++) { gs[i] = i * 0.05; so[i] = sm.at(gs[i]); }
                final MapFn prev = base;
                base = new MapFn() { public double at(double s) { return s + interp(gs, so, s); } };
            }
        }
        Result r = new Result();
        double[] noteOrig = new double[n]; float[] nc = new float[n];
        int good = 0;
        for (int gi = 0; gi < ng; gi++) {
            double b = base.at(gt[gi]);
            for (int k : groups.get(gi)) {
                noteOrig[k] = base.at(noteT[k]) + (conf[gi] >= MIN_CONF ? d[gi] : 0.0); nc[k] = (float) conf[gi];
                if (conf[gi] >= 0.6) good++;
            }
        }
        r.noteOrig = noteOrig; r.noteConf = nc; r.matched = n == 0 ? 0 : (double) good / n;
        // the time map: note-fitted inside the notes' range, the refined map outside it
        double first = Double.MAX_VALUE, last = 0; for (double t : noteT) { first = Math.min(first, t); last = Math.max(last, t); }
        final double c0 = base.at(first) - baseFn.at(first), c1 = base.at(last) - baseFn.at(last);
        final double f0 = first, l0 = last; final MapFn bb = base, ref = baseFn;
        int mn = (int) ((dur + 2) / r.step) + 1; double[] mp = new double[mn];
        double prevv = -1e18;
        for (int i = 0; i < mn; i++) {
            double t = i * r.step, v;
            if (t < f0) v = ref.at(t) + c0; else if (t > l0) v = ref.at(t) + c1; else v = bb.at(t);
            if (v < prevv) v = prevv;              // never run backwards
            mp[i] = prevv = v;
        }
        r.map = mp;
        double[] diffs = new double[n]; for (int i = 0; i < n; i++) diffs[i] = noteOrig[i] - noteT[i];
        double[] sd = diffs.clone(); Arrays.sort(sd);
        r.meanOffsetMs = n == 0 ? 0 : sd[n / 2] * 1000;
        pr.update(1f);
        return r;
    }

    /** per group: the shift (recording relative to base(t)) whose band-onset pattern best matches the reference's */
    static void measure(float[][] es, float[][] eo, double[] noteT, int[] cls, List<int[]> groups, double[] gt, MapFn base,
                        double half, double maxd, double[] d, double[] conf) {
        int n = (int) (2 * half / FH) + 1, md = (int) (maxd / FH), K = 2 * md + 1, L = eo[0].length;
        double[] E = new double[K];
        for (int gi = 0; gi < groups.size(); gi++) {
            int[] g = groups.get(gi);
            Arrays.fill(E, 0); double wsum = 0;
            for (int k : g) {
                int c = cls[k]; int[] bands = LANEB[c]; double t = noteT[k];
                int is = (int) Math.round((t - half) / FH), io = (int) Math.round((base.at(t) - half) / FH);
                if (is < 0 || io - md < 0 || io + md + n > L || is + n > es[0].length) continue;
                int nb = bands.length, len = nb * n;
                double[] a = new double[len]; double ma = 0;
                for (int q = 0; q < nb; q++) for (int i = 0; i < n; i++) { a[q * n + i] = es[bands[q]][is + i]; ma += a[q * n + i]; }
                ma /= len; double na = 0;
                for (int i = 0; i < len; i++) { a[i] -= ma; na += a[i] * a[i]; }
                na = Math.sqrt(na);
                if (na < 1e-6) continue;
                double[] v = new double[len];
                double w = LANEW[c];
                for (int s = 0; s < K; s++) {
                    double mv = 0;
                    for (int q = 0; q < nb; q++) for (int i = 0; i < n; i++) { double x = eo[bands[q]][io - md + s + i]; v[q * n + i] = x; mv += x; }
                    mv /= len; double nv = 0, dot = 0;
                    for (int i = 0; i < len; i++) { double x = v[i] - mv; nv += x * x; dot += x * a[i]; }
                    E[s] += w * dot / (na * Math.sqrt(nv) + 1e-9);
                }
                wsum += w;
            }
            if (wsum > 0) for (int s = 0; s < K; s++) E[s] /= wsum;
            int bj = 0; double bv = -1e18;
            for (int s = 0; s < K; s++) {
                double dl = (s - md) * FH, sc = E[s] - 0.05 * (dl / 0.05) * (dl / 0.05);
                if (sc > bv) { bv = sc; bj = s; }
            }
            double dd = 0;
            if (bj > 0 && bj < K - 1) { double den = E[bj - 1] - 2 * E[bj] + E[bj + 1]; if (den < 0) dd = Math.max(-1, Math.min(1, 0.5 * (E[bj - 1] - E[bj + 1]) / den)); }
            d[gi] = (bj - md + dd) * FH; conf[gi] = E[bj];
        }
    }
}
