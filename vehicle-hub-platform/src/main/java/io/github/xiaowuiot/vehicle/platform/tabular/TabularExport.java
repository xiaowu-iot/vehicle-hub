package io.github.xiaowuiot.vehicle.platform.tabular;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.i18n.LocaleContext;
import java.util.Locale;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * 导出：表头 + 每列取值函数 + 数据源（按批推送行），直接流式写进响应体。
 * <p>
 * 数据源用键集分页一批批查，不开长事务、不一次性装进内存；数据权限要在请求线程里先算好再传进来，
 * 写响应时已经在异步线程里了。
 */
public final class TabularExport {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private TabularExport() {
    }

    public record Column<T>(String header, Function<? super T, ?> value) {
    }

    public static <T> Column<T> column(String header, Function<? super T, ?> value) {
        return new Column<>(header, value);
    }

    /** 列定义 + 数据源，列里需要按批预取的关联数据时用它一起返回。 */
    public record Plan<T>(List<Column<T>> columns, Consumer<Consumer<T>> source) {
    }

    /**
     * 键集分页数据源：每次取 id 大于游标的一批，直到取空。
     *
     * @param fetch 游标 → 一批数据（按 id 升序）
     */
    public static <T> Consumer<Consumer<T>> keyset(Function<Long, List<T>> fetch, ToLongFunction<T> id) {
        return sink -> {
            long cursor = Long.MIN_VALUE;
            while (true) {
                List<T> batch = fetch.apply(cursor);
                if (batch.isEmpty()) {
                    return;
                }
                batch.forEach(sink);
                cursor = id.applyAsLong(batch.getLast());
            }
        };
    }

    /**
     * @param source 数据源：把每一行交给传入的 Consumer
     */
    public static <T> ResponseEntity<StreamingResponseBody> response(String baseName, TabularFormat format, ZoneId zone,
                                                                     List<Column<T>> columns,
                                                                     Consumer<Consumer<T>> source) {
        String fileName = baseName + "-" + STAMP.format(LocalDateTime.now(zone)) + "." + format.extension();
        // 写响应在异步线程里，语言要在请求线程里取好，再带过去（单元格里的枚举显示名也按它翻译）
        Locale locale = Messages.locale();
        StreamingResponseBody body = out -> {
            LocaleContext previous = LocaleContextHolder.getLocaleContext();
            LocaleContextHolder.setLocale(locale);
            try (TabularWriter writer = TabularWriter.open(format, out, zone)) {
                writer.header(columns.stream().map(c -> Messages.get(locale, c.header())).toList());
                source.accept(item -> writer.row(columns.stream().map(c -> (Object) c.value().apply(item)).toList()));
            } finally {
                LocaleContextHolder.setLocaleContext(previous);
            }
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(format.mediaType()))
                .body(body);
    }
}
