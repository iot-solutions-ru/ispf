package com.ispf.plugin.sim.io;

import java.io.IOException;
import java.io.InputStream;

/**
 * Reads a rectangular file or stream into a {@link TabularTable}.
 * Implementations are generic (CSV, XLSX). Industry column maps stay in the caller.
 */
public interface TabularSource {

    String id();

    TabularTable read(InputStream in, String sheet) throws IOException;
}
