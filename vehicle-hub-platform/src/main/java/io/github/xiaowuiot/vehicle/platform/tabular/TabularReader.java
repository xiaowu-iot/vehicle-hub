package io.github.xiaowuiot.vehicle.platform.tabular;

import java.util.TreeMap;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 读取导入文件：第一行是表头，之后每行按表头转成 {@link ImportRow}。流式读取，逐行回调。
 */
public final class TabularReader {

    private TabularReader() {
    }

    /**
     * @param maxRows 数据行上限，超过直接报错（导入是同步接口，太大的文件应该拆分）
     */
    public static void read(InputStream in, TabularFormat format, int maxRows, Consumer<ImportRow> consumer)
            throws IOException {
        switch (format) {
            case CSV -> readCsv(in, maxRows, consumer);
            case XLSX -> readXlsx(in, maxRows, consumer);
        }
    }

    private static void readXlsx(InputStream in, int maxRows, Consumer<ImportRow> consumer) throws IOException {
        try (ReadableWorkbook wb = new ReadableWorkbook(in);
             var rows = wb.getFirstSheet().openStream()) {
            List<String> headers = null;
            int count = 0;
            for (Row row : (Iterable<Row>) rows::iterator) {
                List<String> cells = new ArrayList<>(row.getCellCount());
                for (int i = 0; i < row.getCellCount(); i++) {
                    cells.add(row.getCellText(i));
                }
                if (headers == null) {
                    headers = cells;
                    continue;
                }
                if (cells.stream().allMatch(String::isBlank)) {
                    continue;
                }
                if (++count > maxRows) {
                    throw BizException.of(PlatformError.IMPORT_INVALID, "platform.import.tooManyRows", maxRows);
                }
                consumer.accept(toRow(row.getRowNum(), headers, cells));
            }
        } catch (RuntimeException e) {
            if (e instanceof BizException) {
                throw e;
            }
            throw new BizException(PlatformError.IMPORT_INVALID, Messages.get("platform.import.excelUnreadable"), e);
        }
    }

    private static void readCsv(InputStream in, int maxRows, Consumer<ImportRow> consumer) throws IOException {
        var reader = new PushbackReader(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), 1);
        int bom = reader.read();
        if (bom != '﻿' && bom != -1) {
            reader.unread(bom);
        }
        List<String> headers = null;
        int line = 0;
        int count = 0;
        List<String> cells;
        while ((cells = nextRecord(reader)) != null) {
            line++;
            if (headers == null) {
                headers = cells;
                continue;
            }
            if (cells.stream().allMatch(String::isBlank)) {
                continue;
            }
            if (++count > maxRows) {
                throw BizException.of(PlatformError.IMPORT_INVALID, "platform.import.tooManyRows", maxRows);
            }
            consumer.accept(toRow(line, headers, cells));
        }
    }

    /** 读一条 CSV 记录（引号内可以有逗号、换行，"" 表示一个引号）。文件结束返回 null。 */
    static List<String> nextRecord(PushbackReader r) throws IOException {
        int c = r.read();
        if (c == -1) {
            return null;
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        while (true) {
            if (c == -1) {
                cells.add(cell.toString());
                return cells;
            }
            if (quoted) {
                if (c == '"') {
                    int next = r.read();
                    if (next == '"') {
                        cell.append('"');
                    } else {
                        quoted = false;
                        if (next != -1) {
                            r.unread(next);
                        }
                    }
                } else {
                    cell.append((char) c);
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true;
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r') {
                    int next = r.read();
                    if (next != '\n' && next != -1) {
                        r.unread(next);
                    }
                }
                cells.add(cell.toString());
                return cells;
            } else {
                cell.append((char) c);
            }
            c = r.read();
        }
    }

    private static ImportRow toRow(int line, List<String> headers, List<String> cells) {
        Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i).trim();
            if (h.isEmpty()) {
                continue;
            }
            String v = i < cells.size() ? cells.get(i).trim() : "";
            // 导出时为防公式注入加的单引号，导入时去掉
            if (v.length() > 1 && v.charAt(0) == '\'' && "=+-@".indexOf(v.charAt(1)) >= 0) {
                v = v.substring(1);
            }
            values.put(h, v.isEmpty() ? null : v);
        }
        return new ImportRow(line, values);
    }
}
