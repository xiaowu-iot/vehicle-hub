package io.github.xiaowuiot.vehicle.ai.mcp;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * MCP 访问密钥管理。
 */
@Tag(name = "AI MCP 密钥")
@RestController
@RequestMapping("/api/v1/ai/mcp-keys")
@ConditionalOnHubRole(HubRole.PLATFORM)
@PreAuthorize("hasAuthority('agent:manage')")
@RequiredArgsConstructor
public class McpKeyController {

    private final McpKeyService service;

    @Operation(summary = "密钥列表（超级管理员看全部，其他人看自己的）")
    @GetMapping
    public ApiResponse<List<McpKeyService.KeyView>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "创建密钥（明文只在这次返回）")
    @Audited(module = "ai", action = "创建 MCP 密钥", target = "#form.name")
    @PostMapping
    public ApiResponse<McpKeyService.CreatedKey> create(@Valid @RequestBody McpKeyService.KeyForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "启用")
    @Audited(module = "ai", action = "启用 MCP 密钥", target = "#id")
    @PostMapping("/{id}/enable")
    public ApiResponse<McpKeyService.KeyView> enable(@PathVariable long id) {
        return ApiResponse.ok(service.setEnabled(id, true));
    }

    @Operation(summary = "停用")
    @Audited(module = "ai", action = "停用 MCP 密钥", target = "#id")
    @PostMapping("/{id}/disable")
    public ApiResponse<McpKeyService.KeyView> disable(@PathVariable long id) {
        return ApiResponse.ok(service.setEnabled(id, false));
    }

    @Operation(summary = "删除")
    @Audited(module = "ai", action = "删除 MCP 密钥", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }
}
