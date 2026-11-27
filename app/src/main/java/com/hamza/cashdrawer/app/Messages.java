package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;

import java.util.MissingResourceException;
import java.util.ResourceBundle;

/** The words the windows show, Arabic. The command line speaks English: a Windows console does not shape Arabic. */
public final class Messages {

    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle("com.hamza.cashdrawer.app.messages");

    private Messages() {
    }

    public static String text(String key, Object... values) {
        try {
            String pattern = BUNDLE.getString(key);
            return values.length == 0 ? pattern : String.format(pattern, values);
        } catch (MissingResourceException e) {
            return key;
        }
    }

    /** Why a drawer did not open, for a person. */
    public static String of(DrawerException failure) {
        return text("error." + failure.reason().name(), failure.target());
    }
}
