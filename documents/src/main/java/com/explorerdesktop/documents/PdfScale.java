// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Locale;
import java.util.stream.DoubleStream;
import java.util.stream.LongStream;

/** An axis with round numbers. */
record PdfScale(double from, double to, double step) {

    private static final List<String> UNITS = List.of("", "K", "M", "B", "T");
    private static final int THOUSAND = 1_000;

    /** @param fromZero true if the axis has to include zero, as bars do */
    static PdfScale of(DoubleStream values, boolean fromZero, int steps) {
        DoubleSummaryStatistics range = values.summaryStatistics();
        double low = range.getCount() == 0 ? 0 : range.getMin();
        double high = range.getCount() == 0 ? 1 : range.getMax();
        if (fromZero) {
            low = Math.min(0, low);
            high = Math.max(0, high);
        }
        if (low == high) {
            high = low + Math.max(1, Math.abs(low));
        }
        double step = round((high - low) / steps);
        return new PdfScale(Math.floor(low / step) * step, Math.ceil(high / step) * step, step);
    }

    /** The next larger of 1, 2, 2.5 and 5, ten times those, and so on. */
    private static double round(double rough) {
        double power = Math.pow(10, Math.floor(Math.log10(rough)));
        return DoubleStream.of(1, 2, 2.5, 5, 10).map(n -> n * power).filter(n -> n >= rough * 0.999_999).findFirst().orElse(10 * power);
    }

    List<Double> ticks() {
        return LongStream.rangeClosed(0, Math.round((to - from) / step)).mapToObj(i -> from + i * step).toList();
    }

    /** How far along the axis a value is, from 0 to 1. */
    float part(double value) {
        return (float) ((value - from) / (to - from));
    }

    /** A value on the axis, with enough decimals to tell it from the next. */
    String text(double value) {
        double shown = Math.abs(value) < step / THOUSAND ? 0 : value;
        double largest = Math.max(Math.abs(from), Math.abs(to));
        int unit = unit(largest);
        double size = Math.pow(THOUSAND, unit);
        int decimals = Math.max(0, (int) Math.ceil(-Math.log10(step / size) + 0.31));
        return shown == 0 ? "0" : format(shown / size, Math.min(decimals, 6)) + UNITS.get(unit);
    }

    /** A value with three digits, such as 1.25M. */
    static String compact(double value) {
        int unit = unit(value);
        double scaled = value / Math.pow(THOUSAND, unit);
        double size = Math.abs(scaled);
        int decimals = size >= 100 || scaled == Math.rint(scaled) ? 0 : 2;
        return format(scaled, size >= 10 && decimals > 0 ? 1 : decimals) + UNITS.get(unit);
    }

    private static int unit(double value) {
        double size = Math.abs(value);
        int unit = 0;
        while (size >= THOUSAND && unit < UNITS.size() - 1) {
            size /= THOUSAND;
            unit++;
        }
        return unit;
    }

    private static String format(double value, int decimals) {
        DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.UK));
        format.setMaximumFractionDigits(decimals);
        return format.format(value);
    }
}
