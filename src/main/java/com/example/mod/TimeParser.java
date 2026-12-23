package com.example.mod;

import java.util.Locale;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads times like 20, 20s, s20, s.20, 2m, m2, 2m30s, 1h5m, 1:30 and formats clocks. */
public final class TimeParser {
    private TimeParser() {}

    private static final Pattern CLOCK = Pattern.compile("^(\\d+):(\\d{1,2})(?::(\\d{1,2}))?$");
    private static final Pattern PREFIX = Pattern.compile("^([a-z]+)\\.?(\\d+(?:\\.\\d+)?)$");
    private static final Pattern NUMBERS_SPLIT_BY_SPACE = Pattern.compile("\\d\\s+\\d");
    private static final Pattern PART = Pattern.compile("(\\d+(?:\\.\\d+)?)([a-z]*)");

    private static double unitSeconds(String unit) {
        return switch (unit) {
            case "s", "sec", "secs", "second", "seconds" -> 1.0;
            case "m", "min", "mins", "minute", "minutes" -> 60.0;
            case "h", "hr", "hrs", "hour", "hours" -> 3600.0;
            default -> -1.0;
        };
    }

    /** @return the time in seconds, or empty if the text is not a time. */
    public static OptionalDouble parseSeconds(String input) {
        if (input == null) return OptionalDouble.empty();
        // "20 30" is two numbers, not 2030 seconds
        if (NUMBERS_SPLIT_BY_SPACE.matcher(input.trim()).find()) return OptionalDouble.empty();
        String s = input.toLowerCase(Locale.ROOT).replaceAll("\\s+", "").replace(',', '.');
        if (s.isEmpty()) return OptionalDouble.empty();

        Matcher clock = CLOCK.matcher(s);
        if (clock.matches()) {
            long a = Long.parseLong(clock.group(1));
            long b = Long.parseLong(clock.group(2));
            if (clock.group(3) != null) {
                long c = Long.parseLong(clock.group(3));
                if (b >= 60 || c >= 60) return OptionalDouble.empty();
                return OptionalDouble.of(a * 3600.0 + b * 60.0 + c);
            }
            if (b >= 60) return OptionalDouble.empty();
            return OptionalDouble.of(a * 60.0 + b);
        }

        Matcher prefix = PREFIX.matcher(s);
        if (prefix.matches()) {
            double unit = unitSeconds(prefix.group(1));
            if (unit < 0) return OptionalDouble.empty();
            return OptionalDouble.of(Double.parseDouble(prefix.group(2)) * unit);
        }

        Matcher part = PART.matcher(s);
        double total = 0.0;
        int end = 0;
        boolean any = false;
        while (part.find()) {
            if (part.start() != end) return OptionalDouble.empty();
            String unitText = part.group(2);
            double unit = unitText.isEmpty() ? 1.0 : unitSeconds(unitText);
            if (unit < 0) return OptionalDouble.empty();
            if (unitText.isEmpty() && part.end() != s.length()) return OptionalDouble.empty();
            total += Double.parseDouble(part.group(1)) * unit;
            end = part.end();
            any = true;
        }
        if (!any || end != s.length()) return OptionalDouble.empty();
        return OptionalDouble.of(total);
    }

    /** 85.2 -> "1:26", 3700 -> "1:01:40" (rounds up so the clock never ends early). */
    public static String format(double seconds) {
        long total = (long) Math.ceil(Math.max(0.0, seconds));
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%d:%02d", m, s);
    }
}
