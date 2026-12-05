package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.tool.VehicleLocator;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Agent 工具：接入诊断。只返回规则结论，由对话模型自己组织语言，不再嵌套调用一次模型。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DiagnoseAccessTool implements AgentTool {

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .enumeration("kind", "问题类型：OFFLINE 不在线 / AUTH 鉴权失败 / DRIFT 定位漂移 / AUTO 全面检查（默认）",
                    "AUTO", "OFFLINE", "AUTH", "DRIFT")
            .build();

    private final VehicleLocator locator;
    private final DiagnosisService diagnosis;

    @Override
    public String name() {
        return "diagnose_access";
    }

    @Override
    public String description() {
        return "诊断终端接入问题（为什么不在线 / 鉴权失败 / 定位漂移）：检查档案、注册审核、在线会话、原始报文、上下线记录和最近轨迹，"
                + "返回按严重程度排序的结论、依据和处理建议。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public String permission() {
        return "monitor:view";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        Diagnosis.Kind kind = args.hasNonNull("kind") ? Diagnosis.Kind.valueOf(args.get("kind").asString()) : Diagnosis.Kind.AUTO;
        DiagnosisService.DiagnosisResult r = diagnosis.diagnose(locator.locate(args), kind, false);
        return ToolResult.data(r, r.conclusion());
    }
}
