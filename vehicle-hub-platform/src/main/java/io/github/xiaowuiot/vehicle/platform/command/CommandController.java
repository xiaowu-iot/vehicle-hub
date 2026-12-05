package io.github.xiaowuiot.vehicle.platform.command;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.List;

@Tag(name = "指令")
@RestController
@RequestMapping("/api/v1/commands")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class CommandController {

    private final CommandService service;
    private final CommandJson commandJson;

    public record TypeView(String type, String recordType) {
    }

    @Operation(summary = "下发指令", description = """
            command.type 取值见 /api/v1/commands/types，其余字段对应 core 里同名 record 的分量，例如：
            {"terminalId":"13800000000","command":{"type":"SEND_TEXT","flags":12,"textType":1,"text":"请注意安全"}}
            async=true 立即返回记录，应答回来后更新；否则等应答（默认 10 秒）。视频类指令请用视频接口。""")
    @PreAuthorize("hasAuthority('command:send')")
    @Audited(module = "command", action = "下发指令", target = "#result.data().terminalId() + ' ' + #result.data().commandType()")
    @PostMapping
    public ApiResponse<CommandService.CommandView> send(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    schema = @Schema(implementation = CommandService.SendRequest.class)))
            @RequestBody JsonNode body) {
        CommandService.SendRequest req;
        try {
            req = commandJson.read(body, CommandService.SendRequest.class);
        } catch (JacksonException e) {
            // 不把解析细节（含内部类名）返回给前端
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.command.badFormat");
        }
        return ApiResponse.ok(service.send(req));
    }

    @Operation(summary = "可下发的指令类型")
    @PreAuthorize("hasAuthority('command:send')")
    @GetMapping("/types")
    public ApiResponse<List<TypeView>> types() {
        return ApiResponse.ok(Arrays.stream(CommandJson.Type.values())
                .map(t -> new TypeView(t.name(), t.recordType.getSimpleName())).toList());
    }

    @Operation(summary = "指令记录")
    @PreAuthorize("hasAuthority('command:send')")
    @GetMapping
    public ApiResponse<PageResult<CommandService.CommandView>> page(CommandService.CommandQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "指令记录详情", description = "异步下发后用它查结果")
    @PreAuthorize("hasAuthority('command:send')")
    @GetMapping("/{id}")
    public ApiResponse<CommandService.CommandView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }
}
