package io.github.xiaowuiot.vehicle.ai.assist.push;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.integration.push.FilterCondition;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos;
import io.github.xiaowuiot.vehicle.integration.push.PushSubscriptionService;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import io.github.xiaowuiot.vehicle.integration.push.SubscriptionIndex;
import io.github.xiaowuiot.vehicle.integration.support.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 推送订阅草稿的校验：按互联模块的数据结构解析，再逐项检查（目标存在、事件类型合法、过滤条件和字段模板能编译、
 * 车辆范围不超出当前用户的数据权限），最后用样例事件预览一遍。不合格的草稿不会变成待确认动作。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class PushDraftValidator {

    private final ObjectProvider<PushTargetService> targets;
    private final ObjectProvider<PushSubscriptionService> subscriptions;
    private final ObjectProvider<ScopeGuard> scopeGuard;
    private final JsonMapper json;

    /**
     * @param form    解析出的订阅表单，解析失败为空
     * @param errors  校验问题，空表示可以保存
     * @param preview 用样例事件预览的结果
     */
    public record Checked(PushDtos.SubscriptionForm form, List<String> errors, PushDtos.PreviewResult preview) {

        public boolean valid() {
            return form != null && errors.isEmpty();
        }
    }

    public boolean available() {
        return targets.getIfAvailable() != null && subscriptions.getIfAvailable() != null;
    }

    public Checked check(JsonNode draft) {
        List<String> errors = new ArrayList<>();
        PushDtos.SubscriptionForm form;
        try {
            form = json.treeToValue(draft, PushDtos.SubscriptionForm.class);
        } catch (JacksonException | IllegalArgumentException e) {
            errors.add(Messages.get("ai.push.badDraft", rootMessage(e)));
            return new Checked(null, errors, null);
        }
        if (form.name() == null || form.name().isBlank()) {
            errors.add(Messages.get("ai.push.noName"));
        } else if (form.name().length() > 64) {
            errors.add(Messages.get("ai.push.nameTooLong"));
        }
        if (form.targetId() == null) {
            errors.add(Messages.get("ai.push.noTarget"));
        } else {
            try {
                targets.getObject().get(form.targetId());
            } catch (BizException e) {
                errors.add(Messages.get("ai.push.targetMissing", String.valueOf(form.targetId())));
            }
        }
        if (form.eventTypes() == null || form.eventTypes().isEmpty()) {
            errors.add(Messages.get("ai.push.noEventType"));
        } else {
            for (String code : form.eventTypes()) {
                try {
                    if (EventType.ofCode(code) == EventType.RAW_FRAME) {
                        errors.add(Messages.get("ai.push.rawNotSupported"));
                    }
                } catch (IllegalArgumentException e) {
                    errors.add(Messages.get("ai.push.unknownEvent", code));
                }
            }
        }
        if (form.scope() == null) {
            errors.add(Messages.get("ai.push.noScope"));
        } else {
            try {
                scopeGuard.getObject().check(form.scope());
            } catch (BizException e) {
                errors.add(e.getMessage());
            }
        }
        List<FilterCondition> filters = form.filters() == null ? List.of() : form.filters();
        try {
            SubscriptionIndex.allOf(filters);
        } catch (BizException | IllegalArgumentException e) {
            errors.add(Messages.get("ai.push.badFilter", String.valueOf(e.getMessage())));
        }
        if (form.template() != null) {
            try {
                form.template().compile();
            } catch (BizException | IllegalArgumentException e) {
                errors.add(Messages.get("ai.push.badTemplate", String.valueOf(e.getMessage())));
            }
        }
        PushDtos.PreviewResult preview = null;
        if (errors.isEmpty()) {
            try {
                preview = subscriptions.getObject().preview(new PushDtos.PreviewRequest(
                        form.eventTypes().iterator().next(), filters, form.template()));
            } catch (BizException e) {
                errors.add(Messages.get("ai.push.previewFailed", String.valueOf(e.getMessage())));
            }
        }
        return new Checked(form, errors, preview);
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return m.length() > 200 ? m.substring(0, 200) : m;
    }
}
