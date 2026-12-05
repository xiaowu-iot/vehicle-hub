package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.assist.push.PushDraftValidator;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos;
import io.github.xiaowuiot.vehicle.integration.push.PushSubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 写工具：新建推送订阅。草稿先过 {@link PushDraftValidator}，合格的才生成待确认动作；确认后再校验一遍再保存。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class CreatePushSubscriptionTool implements ConfirmableTool {

    public static final String NAME = "create_push_subscription";

    private static final JsonNode SCHEMA = Schemas.object()
            .object("subscription", """
                    推送订阅，字段：name 名称；targetId 推送目标 ID（先用 push_target_status 查）；eventTypes 事件类型编码数组，\
                    如 ["location","alarm.raised","safety.alarm"]；scope 车辆范围 {type: ALL|ORG|VEHICLE, ids: [...], \
                    includeUnregistered: false}；filters 过滤条件数组 [{field: "data.speed", op: "GT", value: 80}]，\
                    field 是标准报文字段路径（device.plateNo、device.orgId、data.xxx），op 取 EQ NE GT GE LT LE IN NOT_IN \
                    CONTAINS EXISTS NOT_EXISTS；template 字段模板 {fields: [{source: "device.plateNo", target: "plate"}]}，\
                    不填推送标准报文；enabled 是否启用""", Schemas.anyObject())
            .require("subscription")
            .build();

    private final PushDraftValidator validator;
    private final ObjectProvider<PushSubscriptionService> subscriptions;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "新建一个数据推送订阅（把哪些车的哪些事件、按什么条件和字段格式推给哪个目标）。会先校验草稿，"
                + "校验通过后生成待确认动作，用户确认后才保存。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "push:manage";
    }

    @Override
    public boolean available() {
        return validator.available();
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        JsonNode draft = args.get("subscription");
        PushDraftValidator.Checked checked = validator.check(draft);
        if (!checked.valid()) {
            return ToolResult.error(Messages.get("ai.tool.pushSub.invalid", String.join(Messages.isChinese() ? "；" : "; ", checked.errors())));
        }
        PushDtos.SubscriptionForm f = checked.form();
        return new ToolResult.Proposal(Messages.get("ai.tool.pushSub.title").formatted(f.name(), String.join(Messages.get("ai.report.listSep"), f.eventTypes()),
                f.targetId()), Messages.get("ai.tool.pushSub.detail").formatted(f.scope().type(), f.filters() == null ? 0 : f.filters().size(),
                Messages.get(f.template() == null || f.template().isStandard() ? "ai.tool.pushSub.standard" : "ai.tool.pushSub.custom")), draft);
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        PushDraftValidator.Checked checked = validator.check(payload);
        if (!checked.valid()) {
            return ActionOutcome.failed(Messages.get("ai.tool.pushSub.invalidNow", String.join(Messages.isChinese() ? "；" : "; ", checked.errors())));
        }
        PushDtos.SubscriptionView view = subscriptions.getObject().create(checked.form());
        return ActionOutcome.ok(Messages.get("ai.tool.pushSub.created", String.valueOf(view.id())), view);
    }
}
