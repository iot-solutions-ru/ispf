package com.ispf.plugin.sim.io;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/** Picks a {@link TabularSource} from a file name and applies an optional caller-supplied rename. */
public final class TabularSources {

    private static final CsvTabularSource CSV = new CsvTabularSource();
    private static final XlsxTabularSource XLSX = new XlsxTabularSource();

    private TabularSources() {
    }

    public static TabularTable read(String filename, byte[] bytes, String sheet, Map<String, String> rename)
            throws IOException {
        if (bytes == null) {
            return TabularTable.empty(filename, "empty body");
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        TabularTable table;
        if (name.endsWith(".xlsx")) {
            table = XLSX.read(new ByteArrayInputStream(bytes), sheet);
        } else if (name.endsWith(".csv") || name.endsWith(".txt") || name.isBlank()) {
            table = CSV.read(new ByteArrayInputStream(bytes), sheet);
        } else {
            return TabularTable.empty(filename, "unsupported table type (csv or xlsx)");
        }
        return table.rename(rename);
    }
}
