package com.hamza.cashdrawer.core;

/** Reads a stored enum's name back. */
final class Named {

    private Named() {
    }

    /** The value {@code name} means, whatever its case; {@code otherwise} for none or an unknown one. */
    static <T extends Enum<T>> T of(T[] values, String name, T otherwise) {
        if (name != null) {
            for (T value : values) {
                if (value.name().equalsIgnoreCase(name.strip())) {
                    return value;
                }
            }
        }
        return otherwise;
    }
}
