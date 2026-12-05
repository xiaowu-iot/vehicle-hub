package io.github.xiaowuiot.vehicle.platform.notify;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消息模板：{@code {占位符}} 替换成报警字段，不认识的占位符原样保留。
 * <p>
 * 可用占位符：plateNo terminalId type typeName level levelName source time endTime detail lng lat speed event status
 */
public final class MessageTemplate {

    /** 默认标题模板，按当前语言（后台线程里是平台默认语言）。 */
    public static String defaultTitle() {
        return Messages.get("platform.notify.defaultTitle");
    }

    public static String defaultContent() {
        return Messages.get("platform.notify.defaultContent");
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z]+)}");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private MessageTemplate() {
    }

    public static String render(String template, AlarmInfo alarm, boolean closed, ZoneId zone) {
        Map<String, String> values = values(alarm, closed, zone);
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder(template.length() + 64);
        while (m.find()) {
            String v = values.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(v != null ? v : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    static Map<String, String> values(AlarmInfo a, boolean closed, ZoneId zone) {
        Map<String, String> v = new HashMap<>();
        Position p = a.position();
        v.put("plateNo", a.device().displayName());
        v.put("terminalId", a.device().terminalId());
        v.put("type", a.type());
        v.put("typeName", a.typeName());
        v.put("level", String.valueOf(a.level()));
        v.put("levelName", AlarmCatalog.levelName(a.level()));
        v.put("source", a.source().name());
        v.put("time", a.startedAt() == null ? "" : TIME.format(a.startedAt().atZone(zone)));
        v.put("endTime", closed && a.endedAt() != null ? " ~ " + TIME.format(a.endedAt().atZone(zone)) : "");
        v.put("detail", a.detail() == null ? "-" : a.detail());
        v.put("lng", p == null ? "-" : "%.6f".formatted(p.lng()));
        v.put("lat", p == null ? "-" : "%.6f".formatted(p.lat()));
        v.put("speed", p == null ? "-" : "%.1f".formatted(p.speed()));
        v.put("event", closed ? "alarm.closed" : "alarm.raised");
        v.put("status", closed ? Messages.get("platform.notify.closedSuffix") : "");
        return v;
    }
}
