package io.github.xiaowuiot.vehicle.ai.agent.action;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.log.AiLogRecorder;
import io.github.xiaowuiot.vehicle.ai.log.AiToolLog;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 待确认动作：生成、确认、拒绝、过期。人在环里的关键环节：
 * <ul>
 *   <li>生成时只存参数，不执行</li>
 *   <li>确认时重新检查：动作归属（本人，或有 agent:manage）、工具要求的权限点（角色可能已经变了）、
 *       数据权限（执行时平台服务按确认人身份再查一遍）</li>
 *   <li>先把状态从 PENDING 抢占成 EXECUTING（乐观锁），并发确认只有一次生效</li>
 * </ul>
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ActionService {

    public static final String MANAGE = "agent:manage";
    private static final Set<PendingAction.Status> OPEN = EnumSet.of(PendingAction.Status.PENDING,
            PendingAction.Status.EXECUTING);

    private final PendingActionRepository repository;
    private final ToolRegistry registry;
    private final AccessGuard guard;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final AiProperties props;
    private final AiLogRecorder logs;
    private final Clock clock;

    public ActionView create(AgentTool tool, ToolResult.Proposal proposal, ToolContext ctx, String refKey) {
        PendingAction a = new PendingAction();
        a.setTool(tool.name());
        a.setTitle(abbreviate(proposal.title(), 250));
        a.setDetail(proposal.detail());
        a.setPayload(json.writeValueAsString(proposal.payload()));
        a.setPermission(tool.permission());
        a.setSource(ctx.source());
        a.setUserId(ctx.userId());
        a.setUsername(ctx.username());
        a.setConversationId(ctx.conversationId());
        a.setRefKey(refKey);
        a.setExpiresAt(clock.instant().plus(props.getAction().getTtl()));
        PendingAction saved = tx.execute(s -> repository.save(a));
        log.info("生成待确认动作 #{}（{}）：{}，发起人 {}", saved.getId(), tool.name(), saved.getTitle(), ctx.username());
        return view(saved);
    }

    /** 同一业务键还有没处理完的动作。 */
    public Optional<ActionView> openByRef(String refKey) {
        return repository.findByRefKeyAndStatusIn(refKey, OPEN).stream().findFirst().map(this::view);
    }

    public boolean existsByRef(String refKey) {
        return repository.existsByRefKey(refKey);
    }

    public PageResult<ActionView> page(PendingAction.Status status, String tool, PageQuery page) {
        Specification<PendingAction> spec = Specification.<PendingAction>unrestricted()
                .and(Specs.eq("status", status)).and(Specs.eq("tool", tool));
        if (!guard.hasPermission(MANAGE)) {
            spec = spec.and(Specs.eq("userId", SecurityContexts.requirePrincipal().userId()));
        }
        return PageQuery.result(repository.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "id"))), this::view);
    }

    public ActionView get(long id) {
        PendingAction a = find(id);
        checkOwner(a, SecurityContexts.requirePrincipal());
        return view(a);
    }

    /**
     * 确认并执行。
     *
     * @param overrides 确认人修改的字段，只能改工具声明可编辑的
     */
    public ActionView confirm(long id, JsonNode overrides) {
        AuthPrincipal user = SecurityContexts.requirePrincipal();
        PendingAction a = find(id);
        checkOwner(a, user);
        checkOpen(a);
        ConfirmableTool tool = registry.find(a.getTool()).filter(ConfirmableTool.class::isInstance)
                .map(ConfirmableTool.class::cast)
                .orElseThrow(() -> BizException.i18n(AiError.TOOL_NOT_FOUND, "ai.action.toolMissing", a.getTool()));
        if (!tool.available()) {
            throw BizException.i18n(AiError.INTEGRATION_UNAVAILABLE, "ai.action.featureOff");
        }
        if (!guard.hasPermission(a.getPermission()) || !guard.hasPermission(tool.permission())) {
            throw BizException.i18n(AiError.ACTION_FORBIDDEN, "ai.action.permissionRecheck", tool.permission());
        }
        JsonNode payload = merge(json.readTree(a.getPayload()), overrides, tool.editableFields());
        claim(a.getId(), payload);

        ToolContext ctx = new ToolContext(a.getSource(), user.userId(), user.username(), a.getConversationId(), true);
        long start = System.nanoTime();
        ActionOutcome outcome;
        try {
            outcome = tool.perform(payload, ctx);
        } catch (BizException e) {
            outcome = ActionOutcome.failed(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("待确认动作 #{}（{}）执行出错", id, a.getTool(), e);
            outcome = ActionOutcome.failed(Messages.get("ai.action.execFailed", e.getClass().getSimpleName()));
        }
        ActionOutcome done = outcome;
        PendingAction finished = tx.execute(s -> {
            PendingAction x = find(id);
            x.setStatus(done.success() ? PendingAction.Status.SUCCEEDED : PendingAction.Status.FAILED);
            x.setSuccess(done.success());
            x.setResult(json.writeValueAsString(Map.of("message", nz(done.message()),
                    "data", done.data() == null ? Map.of() : done.data())));
            x.setDecidedBy(user.username());
            x.setDecidedAt(clock.instant());
            return repository.save(x);
        });
        record(a, ctx, done, (System.nanoTime() - start) / 1_000_000);
        log.info("待确认动作 #{}（{}）由 {} 确认执行：{} {}", id, a.getTool(), user.username(),
                done.success() ? "成功" : "失败", nz(done.message()));
        return view(finished);
    }

    public ActionView reject(long id, String reason) {
        AuthPrincipal user = SecurityContexts.requirePrincipal();
        PendingAction a = find(id);
        checkOwner(a, user);
        checkOpen(a);
        try {
            PendingAction saved = tx.execute(s -> {
                PendingAction x = find(id);
                if (x.getStatus() != PendingAction.Status.PENDING) {
                    throw new BizException(AiError.ACTION_STATE);
                }
                x.setStatus(PendingAction.Status.REJECTED);
                x.setDecidedBy(user.username());
                x.setDecidedAt(clock.instant());
                x.setResult(json.writeValueAsString(Map.of("message", reason == null || reason.isBlank() ? Messages.get("ai.action.rejected") : reason)));
                return repository.saveAndFlush(x);
            });
            return view(saved);
        } catch (OptimisticLockingFailureException e) {
            throw new BizException(AiError.ACTION_STATE);
        }
    }

    /** 每分钟把过期的动作作废。 */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void expire() {
        Integer n = tx.execute(s -> repository.expire(clock.instant(), PendingAction.Status.PENDING,
                PendingAction.Status.EXPIRED));
        if (n != null && n > 0) {
            log.info("{} 个待确认动作已过期", n);
        }
    }

    // ---------------- 内部 ----------------

    private void checkOwner(PendingAction a, AuthPrincipal user) {
        boolean own = a.getUserId() != null && a.getUserId() == user.userId();
        if (!own && !guard.hasPermission(MANAGE)) {
            throw new BizException(AiError.ACTION_FORBIDDEN);
        }
    }

    private void checkOpen(PendingAction a) {
        if (a.getStatus() != PendingAction.Status.PENDING) {
            throw BizException.i18n(AiError.ACTION_STATE, "ai.action.state", String.valueOf(a.getStatus()));
        }
        if (a.getExpiresAt().isBefore(clock.instant())) {
            tx.executeWithoutResult(s -> repository.findById(a.getId()).ifPresent(x -> {
                x.setStatus(PendingAction.Status.EXPIRED);
                repository.save(x);
            }));
            throw new BizException(AiError.ACTION_EXPIRED);
        }
    }

    /** 抢占：PENDING → EXECUTING，同时写回确认人改过的参数。并发确认时只有一个能成功。 */
    private void claim(long id, JsonNode payload) {
        try {
            tx.executeWithoutResult(s -> {
                PendingAction x = find(id);
                if (x.getStatus() != PendingAction.Status.PENDING) {
                    throw new BizException(AiError.ACTION_STATE);
                }
                x.setStatus(PendingAction.Status.EXECUTING);
                x.setPayload(json.writeValueAsString(payload));
                repository.saveAndFlush(x);
            });
        } catch (OptimisticLockingFailureException e) {
            throw new BizException(AiError.ACTION_STATE);
        }
    }

    static JsonNode merge(JsonNode payload, JsonNode overrides, Set<String> editable) {
        if (overrides == null || overrides.isNull() || overrides.isMissingNode() || overrides.isEmpty()) {
            return payload;
        }
        if (!overrides.isObject() || !payload.isObject()) {
            throw BizException.badRequest(Messages.get("ai.action.editNotObject"));
        }
        ObjectNode merged = (ObjectNode) payload.deepCopy();
        for (Map.Entry<String, JsonNode> e : overrides.properties()) {
            if (!editable.contains(e.getKey())) {
                throw BizException.badRequest(Messages.get("ai.action.fieldLocked", e.getKey()));
            }
            merged.set(e.getKey(), e.getValue());
        }
        return merged;
    }

    private void record(PendingAction a, ToolContext ctx, ActionOutcome outcome, long durationMs) {
        AiToolLog l = new AiToolLog();
        l.setSource(a.getSource() == null ? ToolSource.AGENT.name() : a.getSource().name());
        l.setConversationId(a.getConversationId());
        l.setUserId(ctx.userId());
        l.setUsername(ctx.username());
        l.setTool(a.getTool());
        l.setArguments(abbreviate("确认动作 #" + a.getId(), 2000));
        l.setOutcome(outcome.success() ? "CONFIRMED" : "FAILED");
        l.setSummary(abbreviate(nz(outcome.message()), 480));
        l.setDurationMs(durationMs);
        l.setOccurredAt(clock.instant());
        logs.tool(l);
    }

    private PendingAction find(long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(AiError.ACTION_NOT_FOUND));
    }

    public ActionView view(PendingAction a) {
        JsonNode payload = json.readTree(a.getPayload());
        Set<String> editable = registry.find(a.getTool()).filter(ConfirmableTool.class::isInstance)
                .map(t -> ((ConfirmableTool) t).editableFields(payload)).orElse(Set.of());
        return new ActionView(a.getId(), a.getTool(), a.getTitle(), a.getDetail(), payload, editable,
                a.getPermission(), a.getStatus(), a.getSource(), a.getUserId(), a.getUsername(), a.getConversationId(),
                a.getRefKey(), a.getExpiresAt(), a.getDecidedBy(), a.getDecidedAt(), a.getSuccess(),
                a.getResult() == null ? null : json.readTree(a.getResult()), a.getCreatedAt());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String abbreviate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
