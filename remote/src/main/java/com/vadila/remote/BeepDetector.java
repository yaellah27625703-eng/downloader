package com.vadila.remote;

/**
 * Detects the short confirmation beep an air conditioner makes when it accepts an infrared command.
 * A beep is a single loud tone (buzzers sound at about 1.8-6 kHz) that stands far above the rest of the spectrum,
 * appears suddenly and keeps exactly the same pitch; speech glides in pitch, and speech, music and fan noise
 * spread their energy over many frequencies.
 * Pure Java (no Android classes) so it can be tested on a computer.
 */
public final class BeepDetector {
    private final int sampleRate;
    private final int n;
    private final double[] window;
    private final double[] re;
    private final double[] im;
    private final double[] power;
    private final int lo;
    private final int hi;

    private double baseEnergy = Double.NaN;
    private double[] base;
    private int frames = 0;
    private int run = 0;
    private int runBin = -1;
    private double runFreq = 0;
    private long runStart = 0;
    private long refractoryUntil = 0;
    private boolean inBeep = false;
    private int quietFrames = 0;

    /** last frame's band level in dB, for a level meter */
    public double level = -120;
    /** features of the last frame (for tuning and tests) */
    public double fProm, fDom, fShare, fJump, fFreq;

    public BeepDetector(int sampleRate, int frameSize) {
        this.sampleRate = sampleRate;
        this.n = frameSize;
        window = new double[n];
        for (int i = 0; i < n; i++) window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1));
        re = new double[n];
        im = new double[n];
        power = new double[n / 2];
        base = new double[n / 2];
        lo = (int) Math.floor(1800.0 * n / sampleRate);
        hi = Math.min(n / 2 - 2, (int) Math.ceil(6000.0 * n / sampleRate));
    }

    /**
     * Feeds one frame of 16-bit mono samples (exactly frameSize long).
     * @param tMs time of the frame's first sample in milliseconds
     * @return the beep's start time in ms, or -1 when this frame does not complete a beep detection
     */
    public long process(short[] pcm, long tMs) {
        for (int i = 0; i < n; i++) {
            re[i] = pcm[i] / 32768.0 * window[i];
            im[i] = 0;
        }
        fft(re, im);
        double sum = 0;
        int peak = lo;
        for (int k = lo; k <= hi; k++) {
            power[k] = re[k] * re[k] + im[k] * im[k];
            sum += power[k];
            if (power[k] > power[peak]) peak = k;
        }
        double energyDb = 10 * Math.log10(sum + 1e-12);
        level = energyDb;
        // spread of the tone over its neighbours (a pure tone with a Hann window covers about 3 bins)
        double tone = 0;
        for (int k = Math.max(lo, peak - 2); k <= Math.min(hi, peak + 2); k++) tone += power[k];
        double median = median(power, lo, hi);
        // strongest other peak, away from the tone and its 2nd/3rd harmonics
        double other = 0;
        for (int k = lo; k <= hi; k++) {
            if (Math.abs(k - peak) <= 4) continue;
            if (near(k, peak * 2) || near(k, peak * 3) || near(k * 2, peak) || near(k * 3, peak)) continue;
            if (power[k] > other) other = power[k];
        }
        double freq = peakFrequency(peak);
        if (peak > lo && peak < hi) {
            double a = Math.log(power[peak - 1] + 1e-15), b = Math.log(power[peak] + 1e-15), c = Math.log(power[peak + 1] + 1e-15);
            double d = a - 2 * b + c;
            if (d < 0) freq = peakFrequency(peak) + 0.5 * (a - c) / d * sampleRate / n;
        }
        double prominence = 10 * Math.log10((power[peak] + 1e-15) / (median + 1e-15));
        double dominance = 10 * Math.log10((power[peak] + 1e-15) / (other + 1e-15));
        double toneShare = tone / (sum + 1e-15);

        frames++;
        if (Double.isNaN(baseEnergy)) {
            baseEnergy = energyDb;
            for (int k = lo; k <= hi; k++) base[k] = power[k];
        }
        // how much louder the tone is than what was normally heard at that frequency
        double was = 1e-15;
        for (int k = Math.max(lo, peak - 2); k <= Math.min(hi, peak + 2); k++) was = Math.max(was, base[k]);
        double jump = 10 * Math.log10((power[peak] + 1e-15) / was);
        fProm = prominence; fDom = dominance; fShare = toneShare; fJump = jump; fFreq = freq;
        boolean warm = frames > 8;
        // a very clean tone needs less of a jump (the beep may land where speech or music was just heard)
        boolean candidate = warm && prominence >= 15 && toneShare >= 0.12 && ((dominance >= 8 && jump >= 12) || (dominance >= 18 && jump >= 6));

        long result = -1;
        double frameMs = 1000.0 * n / sampleRate;
        if (candidate && (run == 0 || Math.abs(freq - runFreq) <= 15)) {
            if (run == 0) {
                runStart = tMs;
                runBin = peak;
                runFreq = freq;
            }
            run++;
            quietFrames = 0;
            if (run == 2 && !inBeep && tMs >= refractoryUntil) {
                inBeep = true;
                result = runStart;
            }
        } else {
            if (inBeep) {
                quietFrames++;
                if (quietFrames >= 2) {
                    inBeep = false;
                    refractoryUntil = tMs + 250;
                    run = 0;
                }
            } else {
                run = candidate ? 1 : 0;
                if (candidate) {
                    runStart = tMs;
                    runBin = peak;
                    runFreq = freq;
                }
            }
            if (!candidate) {
                // follow the background slowly (fast enough to settle within a second or two)
                double a = frames < 30 ? 0.2 : 0.05;
                baseEnergy = baseEnergy + a * (energyDb - baseEnergy);
                for (int k = lo; k <= hi; k++) base[k] = base[k] + a * (power[k] - base[k]);
            }
        }
        if (result < 0 && inBeep && run > 0 && (run * frameMs) > 900) {
            // a long steady tone (music, a kettle) is not a beep: wait for it to end before allowing another
            refractoryUntil = tMs + 400;
        }
        return result;
    }

    public double peakFrequency(int bin) {
        return bin * (double) sampleRate / n;
    }

    private static boolean near(int a, int b) {
        return Math.abs(a - b) <= 3;
    }

    private static double median(double[] v, int lo, int hi) {
        int m = hi - lo + 1;
        double[] c = new double[m];
        System.arraycopy(v, lo, c, 0, m);
        java.util.Arrays.sort(c);
        return c[m / 2];
    }

    /** in-place radix-2 FFT; length must be a power of two */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * cr - im[b] * ci;
                    double xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                    double t = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = t;
                }
            }
        }
    }
}
