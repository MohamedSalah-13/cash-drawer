package com.hamza.cashdrawer.app;

import java.util.Locale;

/** The language of the windows and the tray. The command line and the log's columns are English in either. */
public enum Language {
    /** Windows' own: Arabic on an Arabic Windows, English on any other. */
    AUTO,
    ARABIC,
    ENGLISH;

    /** The language a stored name means; Arabic for none or an unknown one: what every version before had. */
    static Language named(String name) {
        for (Language language : values()) {
            if (name != null && language.name().equalsIgnoreCase(name.strip())) {
                return language;
            }
        }
        return ARABIC;
    }

    /** Whether the words are Arabic, on a computer whose Windows speaks {@code windows}. */
    boolean arabic(Locale windows) {
        return this == ARABIC || this == AUTO && "ar".equals(windows.getLanguage());
    }
}
