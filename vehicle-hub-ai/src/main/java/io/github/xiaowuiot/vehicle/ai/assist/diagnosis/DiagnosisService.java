package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.ai.tool.VehicleLocator;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.PendingRegistrationRepository;
import io.github.xiaowuiot.vehicle.platform.device.TerminalRepository;
import io.github.xiaowuiot.vehicle.platform.setting.SettingService;
import io.github.xiaowuiot.vehicle.platform.shadow.OnlineLog;
import io.github.xiaowuiot.vehicle.platform.shadow.OnlineLogRepository;
import io.github.xiaowuiot.vehicle.platform.shadow.ShadowService;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;
import io.github.xiaowuiot.vehicle.platform.track.TrackStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 接入诊断：「这台车为什么不在线 / 鉴权失败 / 定位漂移」。先收集事实、用规则得出确定结论，
 * 再（可选）让模型把结论和处理建议写成现场人员看得懂的话。没配模型时只返回规则结论。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DiagnosisService {

    private static final Duration TRACK_WINDOW = Duration.ofHours(2);
    private static final String SYSTEM = """
            你是车载终端接入平台的现场支持工程师。下面是平台用规则诊断出的结论（JSON），每条有级别、标题、依据和建议。
            请把它整理成给现场安装 / 运维人员看的说明：先一句话说明最可能的原因，再按优先级列出处理步骤。
            只能使用 JSON 里给出的事实和建议，不要补充 JSON 里没有的原因或数字；不确定就说需要进一步排查。
            纯文本，不超过 300 字。
            """;

    private final VehicleLocator locator;
    private final ObjectProvider<SessionRegistry> sessions;
    private final ObjectProvider<RawMessageLog> rawLogs;
    private final ShadowService shadows;
    private final OnlineLogRepository onlineLogs;
    private final PendingRegistrationRepository pending;
    private final TerminalRepository terminals;
    private final TrackStore tracks;
    private final SettingService settings;
    private final PlatformProperties platform;
    private final ModelGateway gateway;
    private final JsonMapper json;
    private final Clock clock;

    /**
     * @param explanation 模型写的说明，没配模型或调用失败时为空
     * @param modelError  模型调用失败的原因（规则结论照常返回）
     */
    public record DiagnosisResult(String terminalId, Long vehicleId, String plateNo, Diagnosis.Kind kind,
                                  String conclusion, List<Diagnosis.Finding> findings, String explanation,
                                  String modelError, Instant diagnosedAt) {
    }

    public DiagnosisResult diagnose(VehicleLocator.Target target, Diagnosis.Kind kind, boolean explain) {
        if (target.terminalId() == null) {
            throw BizException.badRequest(Messages.get("ai.diag.noTerminal", target.display()));
        }
        AccessFacts facts = collect(target);
        Diagnosis d = DiagnosisRules.diagnose(facts, kind == null ? Diagnosis.Kind.AUTO : kind,
                platform.getTrack().getDriftSpeedKmh());
        String explanation = null;
        String modelError = null;
        if (explain && gateway.available(ModelRole.CHAT)) {
            try {
                explanation = gateway.call(ChatRequest.simple(CallPurpose.DIAGNOSE, SYSTEM,
                        "终端：" + target.display() + "\n问题类型：" + d.kind() + "\n诊断结论：" + json.writeValueAsString(d.findings()),
                        false), null).text().strip();
            } catch (BizException e) {
                modelError = e.getMessage();
            }
        }
        return new DiagnosisResult(target.terminalId(), target.vehicleId(), target.plateNo(), d.kind(), d.conclusion(),
                d.findings(), explanation, modelError, clock.instant());
    }

    AccessFacts collect(VehicleLocator.Target t) {
        String terminalId = t.terminalId();
        Instant now = clock.instant();
        var shadow = shadows.get(terminalId).map(s -> new AccessFacts.ShadowFacts(s.online(), s.activeAt(),
                s.onlineChangedAt(), s.position(), s.locatedAt())).orElse(null);
        List<AccessFacts.OnlineEvent> logs = onlineLogs.findAll(Specs.<OnlineLog>eq("terminalId", terminalId),
                        PageRequest.of(0, 30, Sort.by(Sort.Direction.DESC, "occurredAt"))).getContent().stream()
                .map(o -> new AccessFacts.OnlineEvent(o.isOnline(), o.getReason(), o.getOccurredAt())).toList();
        var pendingFacts = pending.findByTerminalId(terminalId).map(p -> new AccessFacts.PendingFacts(
                p.getStatus().name(), p.getAttempts(), p.getLastAttemptAt())).orElse(null);
        String status = terminals.findByTerminalId(terminalId).map(x -> x.getStatus().name()).orElse(null);
        List<TrackPoint> track = t.vehicleId() == null ? List.of()
                : tracks.query(t.vehicleId(), now.minus(TRACK_WINDOW), now, 5000);
        SessionRegistry registry = sessions.getIfAvailable();
        return new AccessFacts(terminalId, t.device(), status, registry == null ? null : registry.find(terminalId).orElse(null),
                shadow, rawLogs.getIfAvailable(() -> RawMessageLog.NONE).recent(terminalId, 200), logs, pendingFacts, track,
                settings.registrationPolicy().name(), now);
    }
}
