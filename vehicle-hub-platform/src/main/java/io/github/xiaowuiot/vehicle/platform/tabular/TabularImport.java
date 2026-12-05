package io.github.xiaowuiot.vehicle.platform.tabular;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Function;

/**
 * 导入入口：读上传文件，逐行交给处理函数，汇总结果。
 */
public final class TabularImport {

    /** 同步导入的行数上限；更多的请拆分文件。 */
    public static final int MAX_ROWS = 20_000;

    private TabularImport() {
    }

    public static ImportResult run(MultipartFile file, Function<ImportRow, ImportResult.Outcome> handler) {
        if (file == null || file.isEmpty()) {
            throw new BizException(PlatformError.IMPORT_INVALID, Messages.get("platform.import.noFile"));
        }
        TabularFormat format = TabularFormat.ofFileName(file.getOriginalFilename());
        ImportResult.Collector collector = new ImportResult.Collector();
        try (InputStream in = file.getInputStream()) {
            TabularReader.read(in, format, MAX_ROWS, row -> collector.accept(row, handler));
        } catch (IOException e) {
            throw new BizException(PlatformError.IMPORT_INVALID, Messages.get("platform.import.readFailed"), e);
        }
        return collector.result();
    }
}
