package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import javafx.geometry.NodeOrientation;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/**
 * The words the windows show, Arabic or English as the settings say. The command line speaks English: a Windows console
 * does not shape Arabic.
 */
public final class Messages {

    private static final String BUNDLE = "com.hamza.cashdrawer.app.messages";
    /** Windows' own language, read before anything changes it. */
    private static final Locale WINDOWS = Locale.getDefault(Locale.Category.DISPLAY);

    private static volatile boolean arabic = true;
    private static volatile ResourceBundle bundle = bundle(true);

    private Messages() {
    }

    /** The words of one language. The Arabic ones have no language in their file's name: they are the bundle's root. */
    static ResourceBundle bundle(boolean arabic) {
        // No fallback to the computer's language: it would answer the root's words for English, or English for Arabic.
        return ResourceBundle.getBundle(BUNDLE, arabic ? Locale.ROOT : Locale.ENGLISH,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
    }

    /** Speaks {@code language} from now on: windows already open keep their words. */
    static void use(Language language) {
        arabic = language.arabic(WINDOWS);
        bundle = bundle(arabic);
    }

    static boolean arabic() {
        return arabic;
    }

    /** The side a window's text starts on. */
    static NodeOrientation orientation() {
        return arabic ? NodeOrientation.RIGHT_TO_LEFT : NodeOrientation.LEFT_TO_RIGHT;
    }

    public static String text(String key, Object... values) {
        try {
            String pattern = bundle.getString(key);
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
