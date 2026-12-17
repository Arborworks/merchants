package dev.danielstephenson.arbor.merchants;

import java.util.regex.Pattern;

/** Merchant names: one word of letters, digits, '_' and '-', 1 to 24 characters, matched ignoring case. */
final class Names {
    private Names() {
    }

    static final int MAX = 24;
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX + "}");

    static boolean valid(String name) {
        return name != null && VALID.matcher(name).matches();
    }

    /** What floats above the villager: underscores read as spaces. */
    static String display(String name) {
        return name.replace('_', ' ');
    }

    /** Text from a player or an answer, cut to {@code max} characters with control characters dropped. */
    static String clean(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length() && sb.length() < max; i++) {
            char c = text.charAt(i);
            if (!Character.isISOControl(c) && c != '§') {
                sb.append(c);
            }
        }
        return sb.toString().strip();
    }
}
