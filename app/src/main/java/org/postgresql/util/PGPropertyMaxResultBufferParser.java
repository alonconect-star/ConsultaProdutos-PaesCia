package org.postgresql.util;

/**
 * Android-compatible replacement for the pgJDBC parser.
 * The upstream implementation calls java.lang.management.ManagementFactory,
 * which is not available on Android's runtime.
 */
public final class PGPropertyMaxResultBufferParser {
    private PGPropertyMaxResultBufferParser() {}

    public static long parseProperty(String value) throws PSQLException {
        long result = -1L;
        if (value != null && !value.isEmpty()) {
            String lower = value.toLowerCase(java.util.Locale.ROOT);
            if (lower.endsWith("percent")) {
                result = percent(value.substring(0, value.length() - 7));
            } else if (lower.endsWith("pct")) {
                result = percent(value.substring(0, value.length() - 3));
            } else if (lower.endsWith("p")) {
                result = percent(value.substring(0, value.length() - 1));
            } else {
                result = bytes(value);
            }
        }
        long maxHeap = Runtime.getRuntime().maxMemory();
        if (result > 0.9d * maxHeap) {
            result = (long) (0.9d * maxHeap);
        }
        return result;
    }

    private static long percent(String text) throws PSQLException {
        try {
            double pct = Double.parseDouble(text) / 100.0d;
            if (pct < 0.0d || pct > 1.0d) {
                throw new NumberFormatException("percent outside 0..100");
            }
            return (long) (pct * Runtime.getRuntime().maxMemory());
        } catch (NumberFormatException ex) {
            throw new PSQLException("Invalid maxResultBuffer percentage: " + text,
                    PSQLState.SYNTAX_ERROR);
        }
    }

    private static long bytes(String text) throws PSQLException {
        try {
            String value = text.trim();
            if (value.isEmpty()) return -1L;
            char last = value.charAt(value.length() - 1);
            long multiplier = 1L;
            if (Character.isLetter(last)) {
                switch (Character.toUpperCase(last)) {
                    case 'K': multiplier = 1000L; break;
                    case 'M': multiplier = 1000000L; break;
                    case 'G': multiplier = 1000000000L; break;
                    case 'T': multiplier = 1000000000000L; break;
                    default: throw new NumberFormatException("unknown unit");
                }
                value = value.substring(0, value.length() - 1);
            }
            return Math.multiplyExact(Long.parseLong(value), multiplier);
        } catch (Exception ex) {
            throw new PSQLException("Invalid maxResultBuffer value: " + text,
                    PSQLState.SYNTAX_ERROR);
        }
    }
}
