package io.github.xiaowuiot.vehicle.platform.tabular;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 导入结果：逐行处理，一行出错不影响其他行，错误按行号返回给前端展示。
 *
 * @param errors 出错的行，最多返回 {@link #MAX_ERRORS} 条
 */
public record ImportResult(int total, int created, int updated, int failed, List<RowError> errors) {

    public static final int MAX_ERRORS = 200;

    public record RowError(int line, String message) {
    }

    public enum Outcome {CREATED, UPDATED, SKIPPED}

    /** 收集器：逐行调用 handler，按结果计数。 */
    public static final class Collector {
        private int total;
        private int created;
        private int updated;
        private int failed;
        private final List<RowError> errors = new ArrayList<>();

        public void accept(ImportRow row, Function<ImportRow, Outcome> handler) {
            total++;
            try {
                switch (handler.apply(row)) {
                    case CREATED -> created++;
                    case UPDATED -> updated++;
                    case SKIPPED -> {
                    }
                }
            } catch (BizException | ConstraintViolationException e) {
                fail(row, e.getMessage());
            } catch (DataIntegrityViolationException e) {
                fail(row, Messages.get("platform.import.conflict"));
            }
        }

        private void fail(ImportRow row, String message) {
            failed++;
            if (errors.size() < MAX_ERRORS) {
                errors.add(new RowError(row.line(), message));
            }
        }

        public ImportResult result() {
            return new ImportResult(total, created, updated, failed, List.copyOf(errors));
        }
    }
}
