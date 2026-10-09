package com.example.erp.config;

import java.util.regex.Pattern;

/**
 * Masks credentials before text reaches an error message or the console: the
 * {@code user/password@} part of an Oracle thin URL, the {@code user:password@} part of a
 * URL authority, and {@code password=} / {@code pwd=} properties.
 */
public final class Redaction {

    public static final String MASK = "<redacted>";

    private static final Pattern ORACLE_THIN = Pattern.compile("(?i)(jdbc:oracle:thin:)[^@\\s]+@");
    private static final Pattern USER_INFO = Pattern.compile("(//)[^/@\\s]+@");
    private static final Pattern PASSWORD_PROPERTY = Pattern.compile("(?i)\\b(password|pwd)(\\s*=\\s*)[^;&\\s\"']*");

    private Redaction() {
    }

    /** The URL with any embedded credentials replaced by {@value #MASK}. */
    public static String url(String url) {
        if (url == null) {
            return null;
        }
        String r = ORACLE_THIN.matcher(url).replaceAll("$1" + MASK + "@");
        r = USER_INFO.matcher(r).replaceAll("$1" + MASK + "@");
        return PASSWORD_PROPERTY.matcher(r).replaceAll("$1$2" + MASK);
    }

    /**
     * The text with embedded URL credentials masked and every non-empty {@code secrets}
     * value replaced by {@value #MASK}.
     */
    public static String scrub(String text, String... secrets) {
        if (text == null) {
            return null;
        }
        String r = text;
        for (String secret : secrets) {
            if (secret != null && !secret.isEmpty()) {
                r = r.replace(secret, MASK);
            }
        }
        return url(r);
    }
}
