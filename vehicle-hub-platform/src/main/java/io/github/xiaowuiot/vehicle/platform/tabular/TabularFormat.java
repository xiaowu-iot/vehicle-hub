package io.github.xiaowuiot.vehicle.platform.tabular;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

import java.util.Locale;

/**
 * 导入导出的文件格式。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum TabularFormat {

    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    CSV("csv", "text/csv;charset=UTF-8");

    private final String extension;
    private final String mediaType;

    public static TabularFormat of(String value) {
        if (value == null || value.isBlank()) {
            return XLSX;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "xlsx", "excel" -> XLSX;
            case "csv" -> CSV;
            default -> throw BizException.i18n(CommonError.BAD_REQUEST, "platform.import.unsupportedFormat", value);
        };
    }

    /** 按上传的文件名判断格式。 */
    public static TabularFormat ofFileName(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".csv")) {
            return CSV;
        }
        if (name.endsWith(".xlsx")) {
            return XLSX;
        }
        throw BizException.i18n(CommonError.BAD_REQUEST, "platform.import.onlyXlsxCsv");
    }
}
