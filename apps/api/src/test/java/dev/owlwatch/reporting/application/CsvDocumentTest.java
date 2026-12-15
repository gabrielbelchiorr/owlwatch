package dev.owlwatch.reporting.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;

class CsvDocumentTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "=1+1",
                "+cmd",
                "-cmd",
                "@SUM(A1)",
                " \t=1",
                "\r=1",
                "\nhello",
                "\ttext",
                "\u00a0=1",
                "\uFEFF=1"
            })
    void neutralizesSpreadsheetFormulasAndControlPrefixes(String text) {
        assertThat(CsvDocument.cell(text)).startsWith("\"'");
    }

    @Test
    void timestampsAreUtcIso8601() {
        assertThat(
                        CsvDocument.cell(
                                java.sql.Timestamp.from(
                                        java.time.Instant.parse("2026-11-04T12:30:00Z"))))
                .isEqualTo("\"2026-11-04T12:30:00Z\"");
    }

    @Test
    void preservesNumbersUnicodeQuotesAndLineBreaks() {
        var cells =
                new ArrayList<Object>(Arrays.asList("São Paulo, \"API\"\nrecuperada", -2, null));
        var document =
                new String(
                        CsvDocument.encode(List.of("text", "number", "empty"), List.of(cells)),
                        StandardCharsets.UTF_8);
        assertThat(document)
                .isEqualTo(
                        "\uFEFF\"text\",\"number\",\"empty\"\r\n\"São Paulo, \"\"API\"\"\nrecuperada\",\"-2\",\"\"\r\n");
    }
}
