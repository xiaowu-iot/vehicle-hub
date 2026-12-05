package io.github.xiaowuiot.vehicle.ai.agent;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工具参数校验：只覆盖工具定义里用到的那部分 JSON Schema（required、type、enum、minimum / maximum、maxLength），
 * 足以挡住模型给错类型、漏参数、越界的情况。模型给的参数不可信，执行前必须过一遍。
 */
public final class SchemaValidator {

    private SchemaValidator() {
    }

    public static List<String> validate(JsonNode schema, JsonNode args) {
        List<String> errors = new ArrayList<>();
        if (args == null || !args.isObject()) {
            errors.add(Messages.get("ai.schema.notObject"));
            return errors;
        }
        for (JsonNode r : schema.path("required")) {
            String name = r.asString();
            if (!args.hasNonNull(name) || args.get(name).isString() && args.get(name).stringValue().isBlank()) {
                errors.add(Messages.get("ai.schema.missing", name));
            }
        }
        for (Map.Entry<String, JsonNode> e : schema.path("properties").properties()) {
            JsonNode value = args.get(e.getKey());
            if (value == null || value.isNull()) {
                continue;
            }
            check(e.getKey(), e.getValue(), value, errors);
        }
        return errors;
    }

    private static void check(String name, JsonNode spec, JsonNode value, List<String> errors) {
        String type = spec.path("type").asString("");
        boolean ok = switch (type) {
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber() || value.isNumber() && value.asDouble() == Math.rint(value.asDouble());
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> true;
        };
        if (!ok) {
            errors.add(Messages.get("ai.schema.type", name, String.valueOf(type)));
            return;
        }
        if (spec.has("enum")) {
            boolean hit = false;
            for (JsonNode option : spec.get("enum")) {
                hit |= option.equals(value);
            }
            if (!hit) {
                errors.add(Messages.get("ai.schema.enum", name, String.valueOf(spec.get("enum"))));
            }
        }
        if (value.isNumber()) {
            if (spec.has("minimum") && value.asDouble() < spec.get("minimum").asDouble()) {
                errors.add(Messages.get("ai.schema.min", name, String.valueOf(spec.get("minimum"))));
            }
            if (spec.has("maximum") && value.asDouble() > spec.get("maximum").asDouble()) {
                errors.add(Messages.get("ai.schema.max", name, String.valueOf(spec.get("maximum"))));
            }
        }
        if (value.isString() && spec.has("maxLength") && value.stringValue().length() > spec.get("maxLength").asInt()) {
            errors.add(Messages.get("ai.schema.maxLength", name, String.valueOf(spec.get("maxLength"))));
        }
    }
}
