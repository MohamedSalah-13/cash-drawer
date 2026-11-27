package com.hamza.cashdrawer.core;

import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import java.util.Arrays;
import java.util.List;

/** The printers installed on this computer. */
public final class Printers {

    private Printers() {
    }

    /** Every printer's name, as Windows shows it and as a setting keeps it. */
    public static List<String> names() {
        return Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
                .map(PrintService::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** The default printer's name; empty for none. */
    public static String defaultName() {
        PrintService service = PrintServiceLookup.lookupDefaultPrintService();
        return service == null ? "" : service.getName();
    }
}
