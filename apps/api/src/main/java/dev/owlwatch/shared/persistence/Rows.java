package dev.owlwatch.shared.persistence;

import org.springframework.jdbc.core.RowMapper;
import java.sql.*;
import java.util.*;

public final class Rows {
    private Rows() {}

    public static final RowMapper<Map<String, Object>> MAP =
            (rs, index) -> {
                var result = new LinkedHashMap<String, Object>();
                var meta = rs.getMetaData();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    String label = meta.getColumnLabel(i);
                    StringBuilder key = new StringBuilder();
                    boolean upper = false;
                    for (char c : label.toCharArray()) {
                        if (c == '_') {
                            upper = true;
                            continue;
                        }
                        key.append(upper ? Character.toUpperCase(c) : c);
                        upper = false;
                    }
                    Object value = rs.getObject(i);
                    if (value instanceof Timestamp time) value = time.toInstant();
                    result.put(key.toString(), value);
                }
                return result;
            };

    public static Timestamp time(java.time.Instant value) {
        return Timestamp.from(value);
    }
}
