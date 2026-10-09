package com.example.erp.config;

/**
 * Raised when the configuration file cannot be read, a required key is missing
 * or a value cannot be converted to the requested type.
 */
public class ConfigException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConfigException(String message) {
        super(message);
    }

    public ConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
