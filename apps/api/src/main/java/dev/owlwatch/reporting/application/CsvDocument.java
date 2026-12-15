package dev.owlwatch.reporting.application;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

/** CSV UTF-8 com BOM, RFC 4180 e neutralização de fórmulas em texto não confiável. */
public final class CsvDocument {
    private CsvDocument() {}

    public static byte[] encode(List<String> headers, List<List<Object>> rows) {
        var output = new StringBuilder("\uFEFF");
        output.append(line(headers)).append("\r\n");
        for (var row : rows) output.append(line(row)).append("\r\n");
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String line(List<?> values) {
        return values.stream().map(CsvDocument::cell).collect(Collectors.joining(","));
    }

    static String cell(Object value) {
        if (value == null) return "\"\"";
        String text =
                (value instanceof java.sql.Timestamp timestamp
                                ? timestamp.toInstant().toString()
                                : value.toString())
                        .replace("\u0000", "");
        if (!(value instanceof Number)
                && (text.matches("(?s)^[\\s\\p{Z}\\p{Cc}\\p{Cf}]*[=+@-].*")
                        || text.startsWith("\t")
                        || text.startsWith("\r")
                        || text.startsWith("\n"))) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
