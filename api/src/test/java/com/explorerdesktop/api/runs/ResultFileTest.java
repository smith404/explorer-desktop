// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks what ends up in exported files. */
class ResultFileTest {

    private static final List<Column> COLUMNS = List.of(Column.of("name", ColumnType.STRING), new Column("loss", ColumnType.DECIMAL, 2),
            Column.of("day", ColumnType.DATE), Column.of("at", ColumnType.TIMESTAMP), Column.of("ok", ColumnType.BOOLEAN));
    private static final List<List<Object>> ROWS = List.of(
            Arrays.asList("=HYPERLINK(\"http://x\")", new BigDecimal("-1.50"), LocalDate.of(2026, 1, 31), LocalDateTime.of(2026, 1, 31, 9, 30), true),
            Arrays.asList("Caf\u00e9, \"A\"\nB", null, null, null, null));

    @TempDir
    Path work;

    private static byte[] write(ResultFile.Format format) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ResultFile.write(format, COLUMNS, ROWS::forEach, Map.of("Tool", "Stress"), out);
        return out.toByteArray();
    }

    @Test
    void csvCannotHoldFormulas() throws Exception {
        assertThat(new String(write(ResultFile.Format.CSV), StandardCharsets.UTF_8)).isEqualTo("\ufeff\"name\",\"loss\",\"day\",\"at\",\"ok\"\r\n"
                + "\"'=HYPERLINK(\"\"http://x\"\")\",-1.50,2026-01-31,2026-01-31T09:30,true\r\n\"Caf\u00e9, \"\"A\"\"\nB\",,,,\r\n");
    }

    @Test
    void excelKeepsTypes() throws Exception {
        StringBuilder text = new StringBuilder();
        try (ZipFile zip = new ZipFile(Files.write(work.resolve("result.xlsx"), write(ResultFile.Format.XLSX)).toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                text.append(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(text).contains("<v>-1.50</v>", "yyyy-mm-dd", "=HYPERLINK(", "Stress").doesNotContain("<f>");
    }
}
