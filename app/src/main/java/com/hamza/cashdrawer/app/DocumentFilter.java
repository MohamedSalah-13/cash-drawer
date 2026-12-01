package com.hamza.cashdrawer.app;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Which print jobs open the drawer, by their document's name: patterns such as {@code Receipt*; فاتورة*}, where
 * {@code *} is anything and {@code ?} one character, whatever the case. With no pattern every job does.
 */
record DocumentFilter(String patterns) {

    DocumentFilter {
        patterns = patterns == null ? "" : patterns.strip();
    }

    boolean accepts(String document) {
        List<String> wanted = Arrays.stream(patterns.split("[;؛\\n]")).map(String::strip).filter(p -> !p.isEmpty()).toList();
        if (wanted.isEmpty()) {
            return true;
        }
        String name = document == null ? "" : document.strip();
        return wanted.stream().anyMatch(pattern -> matches(pattern, name));
    }

    private static boolean matches(String pattern, String name) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            // Stars in a row mean what one does, and cost the matcher no more.
            if (c == '*') {
                if (i == 0 || pattern.charAt(i - 1) != '*') {
                    regex.append(".*");
                }
            } else {
                regex.append(c == '?' ? "." : Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(name).matches();
    }
}
