package com.interview.prep.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

final class SpacedRepetition {
    record Schedule(double ease, int interval, int repetitions, Instant next) {}

    /** 按百分制评分调整难度和复习间隔。 */
    static Schedule next(double ease, int interval, int repetitions, int score, Instant now) {
        int quality = score >= 90 ? 5 : score >= 80 ? 4 : score >= 70 ? 3 : score >= 60 ? 2 : score >= 40 ? 1 : 0;
        if (quality < 3) return new Schedule(Math.max(1.3, ease - 0.15), 1, 0, now.plus(1, ChronoUnit.DAYS));
        int days = switch (repetitions) {
            case 0 -> 1;
            case 1 -> 6;
            default -> (int) Math.min(36500, Math.round(interval * ease));
        };
        double difference = 5 - quality;
        double adjusted = Math.max(1.3, ease + 0.1 - difference * (0.08 + difference * 0.02));
        return new Schedule(adjusted, days, repetitions + 1, now.plus(days, ChronoUnit.DAYS));
    }
}
