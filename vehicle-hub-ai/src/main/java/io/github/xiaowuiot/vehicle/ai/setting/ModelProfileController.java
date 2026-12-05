package io.github.xiaowuiot.vehicle.ai.setting;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型设置：多套档案，对话、看图各选一个。
 */
@Tag(name = "AI 模型设置")
@RestController
@RequestMapping("/api/v1/ai/models")
@ConditionalOnHubRole(HubRole.PLATFORM)
@PreAuthorize("hasAuthority('ai:manage')")
@RequiredArgsConstructor
public class ModelProfileController {

    private final ModelProfileService service;
    private final ModelGateway gateway;

    /**
     * @param reply 模型回答的开头
     */
    public record TestResult(boolean success, long latencyMs, String model, String reply, String error) {
    }

    @Operation(summary = "模型档案列表（key 打码）")
    @GetMapping
    public ApiResponse<List<ModelProfileService.ModelView>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "填写示例（各家接口地址、模型名）")
    @GetMapping("/examples")
    public ApiResponse<List<ModelExamples>> examples() {
        return ApiResponse.ok(ModelExamples.all());
    }

    @Operation(summary = "新增模型档案")
    @Audited(module = "ai", action = "新增模型档案", target = "#form.name")
    @PostMapping
    public ApiResponse<ModelProfileService.ModelView> create(@Valid @RequestBody ModelProfileService.ModelForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改模型档案（apiKey 传空或 ****** 表示不改）")
    @Audited(module = "ai", action = "修改模型档案", target = "#id")
    @PutMapping("/{id}")
    public ApiResponse<ModelProfileService.ModelView> update(@PathVariable long id,
                                                             @Valid @RequestBody ModelProfileService.ModelForm form) {
        return ApiResponse.ok(service.update(id, form));
    }

    @Operation(summary = "删除模型档案")
    @Audited(module = "ai", action = "删除模型档案", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "连通测试：发一句话看能不能回答")
    @PostMapping("/{id}/test")
    public ApiResponse<TestResult> test(@PathVariable long id) {
        long start = System.nanoTime();
        try {
            ChatResponse resp = gateway.call(service.profile(id), ChatRequest.simple(CallPurpose.TEST,
                    Messages.get("ai.test.system"), Messages.get("ai.test.user"), false), null);
            String reply = resp.text().strip();
            return ApiResponse.ok(new TestResult(true, (System.nanoTime() - start) / 1_000_000, resp.model(),
                    reply.length() > 100 ? reply.substring(0, 100) : reply, null));
        } catch (BizException e) {
            return ApiResponse.ok(new TestResult(false, (System.nanoTime() - start) / 1_000_000, null, null,
                    e.getMessage()));
        }
    }
}
