package com.ispf.server.sim;

import com.ispf.server.relational.RelationalDialect;
import org.springframework.jdbc.core.ColumnMapRowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Locale;

final class SimSql {
    private SimSql() {}

    static String page(RelationalDialect dialect, int size) {
        return switch (dialect.kind()) {
            case MSSQL, ORACLE -> "OFFSET ? ROWS FETCH NEXT " + size + " ROWS ONLY";
            default -> "LIMIT " + size + " OFFSET ?";
        };
    }

    static final ColumnMapRowMapper ROW = new ColumnMapRowMapper() {
        @Override
        protected String getColumnKey(String name) {
            return name.toLowerCase(Locale.ROOT);
        }

        @Override
        protected Object getColumnValue(ResultSet rs, int index) throws SQLException {
            return switch (rs.getMetaData().getColumnType(index)) {
                case Types.CLOB, Types.NCLOB -> rs.getString(index);
                default -> super.getColumnValue(rs, index);
            };
        }
    };
}
