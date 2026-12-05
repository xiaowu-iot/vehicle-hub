package io.github.xiaowuiot.vehicle.platform.tabular;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;

import java.util.Map;

/**
 * 导入文件里的一行。
 *
 * @param line   行号（含表头，从 1 开始，和 Excel 里看到的一致）
 * @param values 表头 → 单元格文本，空单元格为 null
 */
public record ImportRow(int line, Map<String, String> values) {

    /**
     * @param header 列的资源键（{@code platform.col.*}）或不需要翻译的列名（IMEI 之类）。
     *               导入文件里中文表头、英文表头都认，大小写不敏感。
     */
    public String get(String header) {
        String v = values.get(Messages.get(Messages.CHINESE, header));
        if (v == null) {
            v = values.get(Messages.get(Messages.ENGLISH, header));
        }
        return v;
    }

    public String require(String header) {
        String v = get(header);
        if (v == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.import.required", Messages.get(header));
        }
        return v;
    }

    public Integer getInt(String header) {
        String v = get(header);
        if (v == null) {
            return null;
        }
        try {
            // Excel 里的数字读出来可能是 "2.0"
            return (int) Double.parseDouble(v);
        } catch (NumberFormatException e) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.import.notNumber", Messages.get(header), v);
        }
    }
}
