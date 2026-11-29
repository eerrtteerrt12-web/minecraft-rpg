package com.isekai.rpg.magic;

public final class TrialSpellRules {
    public static final int TICKS_PER_SECOND = 20;
    private static final double ABSOLUTE_OUTPUT_MULTIPLIER = 1.6;

    private TrialSpellRules() {}

    public static Output evaluate(double intelligence, double mana, int injectionTicks) {
        if (!Double.isFinite(intelligence) || intelligence < 0 || !Double.isFinite(mana)
                || mana <= 0 || injectionTicks <= 0) {
            throw new IllegalArgumentException("Invalid trial casting inputs");
        }
        double stable = 6.0 + 0.04 * intelligence;
        double absolute = stable * ABSOLUTE_OUTPUT_MULTIPLIER;
        double requested = mana * TICKS_PER_SECOND / injectionTicks;
        double overload = Math.max(0.0, requested / stable - 1.0);
        return new Output(requested, stable, absolute, (int) Math.ceil(mana * TICKS_PER_SECOND / absolute),
                requested <= absolute, overload);
    }

    public static double infusedMana(double total, int elapsed, int injectionTicks) {
        return total * Math.min(elapsed, injectionTicks) / injectionTicks;
    }

    public record Output(double requested, double stable, double absolute, int minimumTicks,
                         boolean allowed, double overload) {}
}
