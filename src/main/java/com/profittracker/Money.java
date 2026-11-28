package com.profittracker;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and writes money amounts like $1,250  1.5k  $2.3M */
public final class Money {

    private Money() {}

    private static final Pattern DOLLAR = Pattern.compile(
            "\\$\\s?(\\d{1,3}(?:,\\d{3})+|\\d+(?:\\.\\d+)?)\\s?([kKmMbBtTqQ])?(?![a-zA-Z])");
    private static final Pattern PLAIN = Pattern.compile(
            "(?<![\\w.])(\\d{1,3}(?:,\\d{3})+|\\d+(?:\\.\\d+)?)\\s?([kKmMbBtTqQ])?(?![a-zA-Z\\d])");

    /** First amount with a $ sign, or -1. */
    public static double findDollar(String text) {
        Matcher m = DOLLAR.matcher(text);
        return m.find() ? toNumber(m.group(1), m.group(2)) : -1;
    }

    /** First amount with a $ sign, else the first plain number, or -1. */
    public static double findAny(String text) {
        double d = findDollar(text);
        if (d >= 0) return d;
        Matcher m = PLAIN.matcher(text);
        return m.find() ? toNumber(m.group(1), m.group(2)) : -1;
    }

    /** "1.5m" -> 1500000, "$2,000" -> 2000. Returns -1 if it isn't a number. */
    public static double parse(String s) {
        if (s == null) return -1;
        s = s.trim().replace("$", "").replace(",", "");
        if (s.isEmpty()) return -1;
        char last = Character.toLowerCase(s.charAt(s.length() - 1));
        String suffix = Character.isLetter(last) ? String.valueOf(last) : null;
        if (suffix != null) s = s.substring(0, s.length() - 1);
        return toNumber(s, suffix);
    }

    private static double toNumber(String num, String suffix) {
        try {
            double v = Double.parseDouble(num.replace(",", ""));
            if (suffix != null) {
                switch (Character.toLowerCase(suffix.charAt(0))) {
                    case 'k' -> v *= 1e3;
                    case 'm' -> v *= 1e6;
                    case 'b' -> v *= 1e9;
                    case 't' -> v *= 1e12;
                    case 'q' -> v *= 1e15;
                    default -> { return -1; }
                }
            }
            return v;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 1500 -> "$1.5K", 2000000 -> "$2M", 950 -> "$950" */
    public static String fmt(double v) {
        String sign = v < 0 ? "-" : "";
        v = Math.abs(v);
        String[] u = {"", "K", "M", "B", "T", "Q"};
        int i = 0;
        while (v >= 1000 && i < u.length - 1) { v /= 1000; i++; }
        String n;
        if (i == 0) n = String.format(Locale.ROOT, "%.0f", v);
        else {
            n = String.format(Locale.ROOT, v >= 100 ? "%.0f" : (v >= 10 ? "%.1f" : "%.2f"), v);
            if (n.contains(".")) n = n.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return sign + "$" + n + u[i];
    }
}
