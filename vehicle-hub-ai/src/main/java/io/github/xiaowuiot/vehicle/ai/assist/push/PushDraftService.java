package io.github.xiaowuiot.vehicle.ai.assist.push;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.agent.Invocation;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolInvoker;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.JsonOutputs;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.ai.tool.CreatePushSubscriptionTool;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos;
import io.github.xiaowuiot.vehicle.integration.push.PushSubscriptionService;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * 推送配置助手：一句话描述 → 推送订阅草稿。草稿按互联模块的数据结构生成、校验、用样例事件预览，
 * 合格的变成待确认动作，用户确认后才保存。模型只负责把自然语言翻译成配置，能不能存由校验决定。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class PushDraftService {

    private static final String SYSTEM = """
            你是车辆平台数据推送的配置助手。用户用一句话描述要把什么数据推到哪里，你把它翻译成一个推送订阅草稿。
            标准推送报文结构：{"id", "type": 事件类型编码, "occurredAt", "device": {"terminalId", "vehicleId", "plateNo",
            "plateColor", "vin", "orgId"}, "data": {按事件类型不同}}。
            订阅草稿字段：
            - name：简短名称
            - targetId：从「可用推送目标」里选一个 ID；用户没说清楚就选最合适的，并在 explanation 里说明
            - eventTypes：事件类型编码数组，只能从「事件类型」里选
            - scope：车辆范围 {"type": "ALL" | "ORG" | "VEHICLE", "ids": [], "includeUnregistered": false}；
              用户按车牌前缀（如「粤B 的车」）限定时，scope 用 ALL，再加过滤条件 {"field": "device.plateNo", "op": "CONTAINS", "value": "粤B"}
            - filters：过滤条件数组，多个条件是「并且」，{"field": 报文字段路径, "op": EQ|NE|GT|GE|LT|LE|IN|NOT_IN|CONTAINS|EXISTS|NOT_EXISTS, "value": 值}；
              字段路径只能用标准报文里存在的字段（参考各事件类型的 data 字段）
            - template：字段模板 {"fields": [{"source": 标准报文字段路径, "target": 输出字段名}]}，用户没要求改字段名时不要填
            - enabled：true
            输出 JSON：{"subscription": {...订阅草稿}, "explanation": "用一两句话说明你是怎么理解需求的、做了哪些假设"}。
            """;

    private final ModelGateway gateway;
    private final PushDraftValidator validator;
    private final ObjectProvider<PushTargetService> targets;
    private final ObjectProvider<PushSubscriptionService> subscriptions;
    private final ToolInvoker invoker;
    private final JsonMapper json;

    /**
     * @param subscription 模型生成的订阅草稿
     * @param errors       校验问题；为空表示已生成待确认动作
     * @param preview      样例事件预览
     * @param action       生成的待确认动作，校验不通过时为空
     */
    public record PushDraft(JsonNode subscription, String explanation, List<String> errors, PushDtos.PreviewResult preview,
                            ActionView action) {
    }

    public PushDraft draft(String description) {
        if (!validator.available()) {
            throw new BizException(AiError.INTEGRATION_UNAVAILABLE);
        }
        if (!gateway.available(ModelRole.CHAT)) {
            throw BizException.i18n(AiError.MODEL_NOT_CONFIGURED, "ai.model.chatMissingShort");
        }
        String reply = gateway.call(ChatRequest.simple(CallPurpose.PUSH_ASSIST, SYSTEM, context() + "\n用户需求：" + description,
                true), null).text();
        JsonNode out = JsonOutputs.object(json, reply).orElseThrow(() -> new BizException(AiError.MODEL_OUTPUT_INVALID));
        JsonNode subscription = out.path("subscription");
        String explanation = out.path("explanation").asString("");
        if (!subscription.isObject()) {
            return new PushDraft(null, explanation, List.of(Messages.get("ai.push.noDraft")), null, null);
        }
        PushDraftValidator.Checked checked = validator.check(subscription);
        if (!checked.valid()) {
            return new PushDraft(subscription, explanation, checked.errors(), checked.preview(), null);
        }
        ObjectNode args = json.createObjectNode();
        args.set("subscription", subscription);
        Invocation inv = invoker.invoke(CreatePushSubscriptionTool.NAME, args, ToolContext.current(ToolSource.ASSIST, null, true));
        List<String> errors = inv.error() ? List.of(inv.summary()) : List.of();
        return new PushDraft(subscription, explanation, errors, checked.preview(), inv.action());
    }

    /** 给模型的上下文：可选的推送目标、事件类型和各自 data 里的字段。 */
    private String context() {
        ObjectNode ctx = json.createObjectNode();
        ArrayNode t = ctx.putArray("可用推送目标");
        for (PushDtos.TargetView v : targets.getObject().list()) {
            t.addObject().put("id", v.id()).put("name", v.name()).put("type", v.type()).put("enabled", v.enabled());
        }
        ArrayNode e = ctx.putArray("事件类型");
        for (PushDtos.EventTypeInfo i : subscriptions.getObject().eventTypes()) {
            ObjectNode n = e.addObject().put("code", i.code()).put("label", i.label());
            ArrayNode fields = n.putArray("dataFields");
            if (i.sampleData() != null) {
                i.sampleData().keySet().forEach(fields::add);
            }
        }
        return json.writeValueAsString(ctx);
    }
}
