package com.watchwise.watchwise_api.common.http;

import java.util.ArrayList;
import java.util.List;

public final class PreferHeaderParser {

    private PreferHeaderParser() {
    }

    public static boolean prefersMinimalRepresentation(List<String> preferHeaders) {
        if (preferHeaders == null) {
            return false;
        }

        for (String header : preferHeaders) {
            if (header == null || header.isBlank()) {
                continue;
            }
            for (String preference : splitAtTopLevel(header, ',')) {
                String head = firstTopLevelSegment(preference, ';').trim();
                int equalsIndex = head.indexOf('=');
                String name = (equalsIndex < 0 ? head : head.substring(0, equalsIndex)).trim();
                if (!name.equalsIgnoreCase("return")) {
                    continue;
                }

                if (equalsIndex < 0) {
                    return false;
                }
                String value = unquote(head.substring(equalsIndex + 1).trim());
                return value.equalsIgnoreCase("minimal");
            }
        }
        return false;
    }

    private static List<String> splitAtTopLevel(String value, char delimiter) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        boolean escaped = false;
        int start = 0;

        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (quoted && escaped) {
                escaped = false;
            } else if (quoted && current == '\\') {
                escaped = true;
            } else if (current == '"') {
                quoted = !quoted;
            } else if (current == delimiter && !quoted) {
                parts.add(value.substring(start, index));
                start = index + 1;
            }
        }
        parts.add(value.substring(start));
        return parts;
    }

    private static String firstTopLevelSegment(String value, char delimiter) {
        return splitAtTopLevel(value, delimiter).get(0);
    }

    private static String unquote(String value) {
        if (value.length() < 2 || value.charAt(0) != '"' || value.charAt(value.length() - 1) != '"') {
            return value;
        }

        String quotedValue = value.substring(1, value.length() - 1);
        StringBuilder unescaped = new StringBuilder(quotedValue.length());
        for (int index = 0; index < quotedValue.length(); index++) {
            char current = quotedValue.charAt(index);
            if (current == '\\' && index + 1 < quotedValue.length()) {
                char next = quotedValue.charAt(index + 1);
                if (next == '\\' || next == '"') {
                    unescaped.append(next);
                    index++;
                    continue;
                }
            }
            unescaped.append(current);
        }
        return unescaped.toString();
    }
}
