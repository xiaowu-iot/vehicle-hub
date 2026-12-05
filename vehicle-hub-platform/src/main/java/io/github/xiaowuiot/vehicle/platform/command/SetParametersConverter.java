package io.github.xiaowuiot.vehicle.platform.command;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.util.StdConverter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code SET_PARAMETERS} 的 JSON → {@link DeviceCommand.SetParameters}：参数值按参数 ID 还原成 core 里的类型。
 * <pre>
 * {"type":"SET_PARAMETERS","parameters":{
 *     "1": 60,                                  数字
 *     "19": "jt.example.com",                   字符串
 *     "117": {"live": {...}, "storage": {...}, "osd": 7, "audioOutput": true},   1078 结构化参数
 *     "61441": {"hex": "0A0B"}}}                原始字节
 * </pre>
 * 键是十进制参数 ID，也接受 {@code 0x0075} 这种十六进制写法。和终端查询应答（0x0104）序列化出来的格式一致，
 * 读出来的值改完可以原样提交。
 */
class SetParametersConverter extends StdConverter<JsonNode, DeviceCommand.SetParameters> {

    /** 结构化参数只有数字、字符串、布尔和列表，用默认配置的 Mapper 就够，不依赖容器。 */
    private static final JsonMapper VALUES = JsonMapper.builder().build();

    @Override
    public DeviceCommand.SetParameters convert(JsonNode node) {
        JsonNode params = node.get("parameters");
        if (params == null || !params.isObject()) {
            throw new IllegalArgumentException("parameters 必须是对象");
        }
        Map<Long, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : params.properties()) {
            long id = parseId(e.getKey());
            values.put(id, value(id, e.getValue()));
        }
        return new DeviceCommand.SetParameters(values);
    }

    static long parseId(String key) {
        String k = key.trim();
        long id = k.regionMatches(true, 0, "0x", 0, 2) ? Long.parseLong(k.substring(2), 16) : Long.parseLong(k);
        if (id < 0 || id > ParameterValue.MAX_DWORD) {
            throw new IllegalArgumentException("参数 ID 超出范围：" + key);
        }
        return id;
    }

    static Object value(long id, JsonNode v) {
        var structured = ParameterValue.Structured.typeOf(id);
        if (structured.isPresent() && v.isObject()) {
            return VALUES.treeToValue(v, structured.get());
        }
        if (v.isIntegralNumber()) {
            return v.asLong();
        }
        if (v.isString()) {
            return v.asString();
        }
        if (v.isBoolean()) {
            return v.asBoolean();
        }
        if (v.isObject() && v.has("hex")) {
            return new ParameterValue.Bytes(v.get("hex").asString());
        }
        throw new IllegalArgumentException("参数 0x%04X 的值格式不支持".formatted(id));
    }
}
