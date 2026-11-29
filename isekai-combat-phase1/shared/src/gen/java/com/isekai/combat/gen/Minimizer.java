package com.isekai.combat.gen;

import java.util.Arrays;
import java.util.function.ToDoubleFunction;

/** Nelder-Mead 최소화(모션 생성기의 관절각 풀이용, 게임 실행에는 쓰지 않음). */
final class Minimizer {
    private Minimizer() {}

    static double[] minimize(ToDoubleFunction<double[]> f, double[] start, double step, int iterations, int restarts) {
        double[] best = start.clone();
        double bestV = f.applyAsDouble(best);
        for (int r = 0; r <= restarts; r++) {
            double s = step / (1 + r);
            double[] res = nm(f, best, s, iterations);
            double v = f.applyAsDouble(res);
            if (v < bestV) { bestV = v; best = res; }
        }
        return best;
    }

    private static double[] nm(ToDoubleFunction<double[]> f, double[] x0, double step, int iters) {
        int n = x0.length;
        double[][] p = new double[n + 1][];
        double[] y = new double[n + 1];
        p[0] = x0.clone();
        for (int i = 0; i < n; i++) {
            p[i + 1] = x0.clone();
            p[i + 1][i] += step;
        }
        for (int i = 0; i <= n; i++) y[i] = f.applyAsDouble(p[i]);
        for (int it = 0; it < iters; it++) {
            Integer[] idx = new Integer[n + 1];
            for (int i = 0; i <= n; i++) idx[i] = i;
            final double[] yy = y;
            Arrays.sort(idx, (a, b) -> Double.compare(yy[a], yy[b]));
            double[][] ps = new double[n + 1][];
            double[] ys = new double[n + 1];
            for (int i = 0; i <= n; i++) { ps[i] = p[idx[i]]; ys[i] = y[idx[i]]; }
            p = ps; y = ys;
            if (Math.abs(y[n] - y[0]) < 1e-14) break;
            double[] c = new double[n];
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) c[j] += p[i][j] / n;
            double[] xr = comb(c, p[n], -1);
            double yr = f.applyAsDouble(xr);
            if (yr < y[0]) {
                double[] xe = comb(c, p[n], -2);
                double ye = f.applyAsDouble(xe);
                if (ye < yr) { p[n] = xe; y[n] = ye; } else { p[n] = xr; y[n] = yr; }
            } else if (yr < y[n - 1]) {
                p[n] = xr; y[n] = yr;
            } else {
                double[] xc = comb(c, p[n], 0.5);
                double yc = f.applyAsDouble(xc);
                if (yc < y[n]) { p[n] = xc; y[n] = yc; }
                else {
                    for (int i = 1; i <= n; i++) {
                        for (int j = 0; j < n; j++) p[i][j] = p[0][j] + 0.5 * (p[i][j] - p[0][j]);
                        y[i] = f.applyAsDouble(p[i]);
                    }
                }
            }
        }
        int bi = 0;
        for (int i = 1; i <= n; i++) if (y[i] < y[bi]) bi = i;
        return p[bi];
    }

    /** c + t·(c − x) */
    private static double[] comb(double[] c, double[] x, double t) {
        double[] r = new double[c.length];
        for (int i = 0; i < c.length; i++) r[i] = c[i] + t * (c[i] - x[i]) * -1 * -1;
        // t=-1: 반사 2c−x, t=-2: 확장, t=0.5: 수축 c+0.5(x−c)
        for (int i = 0; i < c.length; i++) {
            if (t == -1) r[i] = 2 * c[i] - x[i];
            else if (t == -2) r[i] = 3 * c[i] - 2 * x[i];
            else r[i] = c[i] + t * (x[i] - c[i]);
        }
        return r;
    }
}
