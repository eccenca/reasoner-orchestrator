package com.eccenca.reasoner.orchestrator.util;

import java.util.Locale;
import java.util.Map;

/**
 * Helper methods for option handling.
 */
public class OptionsHelper {

    /**
     * Get an option value from a map.
     */
    public static String getOption(Map<String, String> options, String key) {
        return getOption(options, key, null);
    }

    /**
     * Get an option value with default.
     */
    public static String getOption(Map<String, String> options, String key, String defaultValue) {
        if (options == null) {
            return defaultValue;
        }
        if (!options.containsKey(key)) {
            return defaultValue;
        }
        return options.get(key);
    }

    /**
     * Check if an option is true.
     */
    public static boolean optionIsTrue(Map<String, String> options, String key) {
        String value = getOption(options, key);
        if (value == null) {
            return false;
        }
        value = value.trim().toLowerCase(Locale.ROOT);
        return value.equals("true") || value.equals("yes");
    }
}
