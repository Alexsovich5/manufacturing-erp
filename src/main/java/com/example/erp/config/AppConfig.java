package com.example.erp.config;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Typed, read-only view of {@code application.properties}.
 *
 * <p>A key set as a system property ({@code -Dkey=value}) overrides the file.
 * {@code ${NAME}} placeholders in values are replaced with the environment
 * variable {@code NAME}, or with an empty string when it is not set.
 */
public final class AppConfig {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)\\}");

    private final Properties file;
    private final Properties overrides;
    private final Map<String, String> env;

    private AppConfig(Properties file, Properties overrides, Map<String, String> env) {
        this.file = file;
        this.overrides = overrides;
        this.env = env;
    }

    /** Loads the file using the process environment and system properties. */
    public static AppConfig load(Path path) {
        return load(path, System.getenv(), System.getProperties());
    }

    /** Loads the file with an explicit environment and override properties. */
    public static AppConfig load(Path path, Map<String, String> env, Properties overrides) {
        Properties props = new Properties();
        try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            props.load(r);
        } catch (IOException e) {
            throw new ConfigException("Cannot read configuration file " + path + ": " + e, e);
        }
        Properties copy = new Properties();
        copy.putAll(overrides);
        return new AppConfig(props, copy, env);
    }

    /** Returns the resolved value of a required key. */
    public String get(String key) {
        String value = lookup(key);
        if (value == null) {
            throw new ConfigException("Missing required configuration key: " + key);
        }
        return value;
    }

    /** Returns the resolved value of a key, or {@code defaultValue} when it is not set. */
    public String get(String key, String defaultValue) {
        String value = lookup(key);
        return value == null ? defaultValue : value;
    }

    public int getInt(String key) {
        String value = get(key);
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigException("Configuration key " + key + " is not an integer: '" + value + "'", e);
        }
    }

    /** The integer value of a key, or {@code defaultValue} when it is not set. */
    public int getInt(String key, int defaultValue) {
        return lookup(key) == null ? defaultValue : getInt(key);
    }

    public BigDecimal getDecimal(String key) {
        String value = get(key);
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigException("Configuration key " + key + " is not a decimal: '" + value + "'", e);
        }
    }

    private String lookup(String key) {
        String raw = overrides.getProperty(key);
        if (raw == null) {
            raw = file.getProperty(key);
        }
        return raw == null ? null : resolve(raw.trim());
    }

    private String resolve(String raw) {
        Matcher m = PLACEHOLDER.matcher(raw);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String value = env.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
