package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 远程升级：升级包上传（边存边算摘要）、按车辆批量建任务、取消、重试失败项、进度查询。下发由 {@link UpgradeRunner} 执行。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class OtaService {

    private static final int MAX_VEHICLES = 5000;

    private final FirmwarePackageRepository packages;
    private final UpgradeTaskRepository tasks;
    private final UpgradeTaskItemRepository items;
    private final UpgradeRunner runner;
    private final FileStore files;
    private final CachedDeviceDirectory directory;
    private final VehicleIndex vehicles;
    private final ObjectProvider<CommandGateway> gateways;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final TransactionTemplate tx;
    private final PlatformProperties props;
    private final Clock clock;

    /**
     * @param upgradeType 0 终端 12 IC 卡读卡器 52 北斗模块
     * @param makerId     制造商 ID（终端注册时上报的）
     * @param sha256      可选：文件的 SHA-256，填了就校验，防止传输损坏
     */
    public record PackageForm(@NotBlank @Size(max = 64) String name, @NotNull Integer upgradeType,
                              @NotBlank @Size(max = 16) String makerId, @NotBlank @Size(max = 64) String version,
                              String sha256, @Size(max = 255) String remark) {
    }

    public record PackageView(long id, String name, int upgradeType, String makerId, String version, String fileName,
                              long size, String sha256, long ownerOrgId, String remark, String createdBy,
                              Instant createdAt) {
    }

    /**
     * 升级对象按车辆（发给车辆的主终端）或直接按终端号给，两者至少一项；同一台终端只发一次。
     *
     * @param terminalIds 终端号，可以是没绑车的终端（终端运维面板里给单台终端升级用）
     * @param concurrency 同时下发几台，默认见配置
     */
    public record TaskForm(@NotBlank @Size(max = 64) String name, @NotNull Long packageId,
                           @Size(max = MAX_VEHICLES) List<Long> vehicleIds,
                           @Size(max = MAX_VEHICLES) List<String> terminalIds,
                           @Min(1) @Max(1000) Integer concurrency) {
        public TaskForm {
            vehicleIds = vehicleIds == null ? List.of() : vehicleIds;
            terminalIds = terminalIds == null ? List.of() : terminalIds;
        }

        public int targetCount() {
            return vehicleIds.size() + terminalIds.size();
        }
    }

    public record TaskView(long id, String name, long packageId, String packageName, String version,
                           UpgradeTask.Status status, int concurrency, int total, Map<UpgradeTaskItem.Status, Integer> progress,
                           String createdBy, Instant startedAt, Instant finishedAt) {
    }

    /** @param vehicleId 按终端号建的任务里，没绑车的终端为空 */
    public record ItemView(long id, Long vehicleId, String plateNo, String terminalId, UpgradeTaskItem.Status status,
                           int attempts, String error, Instant sentAt, Instant finishedAt) {
    }

    /** 一台终端的升级记录（跨任务），终端运维面板用。 */
    public record TerminalItemView(long id, long taskId, String taskName, String packageName, String version,
                                   UpgradeTask.Status taskStatus, UpgradeTaskItem.Status status, int attempts,
                                   String error, Instant sentAt, Instant finishedAt) {
    }

    // ---------------- 升级包 ----------------

    public long upload(MultipartFile file, PackageForm form) {
        if (file == null || file.isEmpty()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.ota.noFile");
        }
        long max = props.getOta().getMaxPackageBytes();
        if (file.getSize() > max) {
            throw BizException.i18n(PlatformError.OTA_PACKAGE_TOO_LARGE, "platform.ota.packageTooLarge", max / 1024 / 1024);
        }
        long owner = SecurityContexts.requirePrincipal().orgId();
        String key;
        String digest;
        try (InputStream raw = file.getInputStream();
             DigestInputStream in = new DigestInputStream(raw, MessageDigest.getInstance("SHA-256"))) {
            key = files.put("firmware", file.getOriginalFilename(), in, file.getSize());
            digest = HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (IOException e) {
            log.warn("保存升级包失败：{}", e.toString());
            throw BizException.i18n(PlatformError.FILE_MISSING, "platform.ota.saveFailed");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (form.sha256() != null && !form.sha256().isBlank()
                && !form.sha256().trim().toLowerCase(Locale.ROOT).equals(digest)) {
            deleteQuietly(key);
            throw new BizException(PlatformError.OTA_DIGEST_MISMATCH);
        }
        FirmwarePackage p = new FirmwarePackage();
        p.setName(form.name().trim());
        p.setUpgradeType(form.upgradeType());
        p.setMakerId(form.makerId().trim());
        p.setFirmwareVersion(form.version().trim());
        p.setFileKey(key);
        p.setFileName(file.getOriginalFilename());
        p.setSize(file.getSize());
        p.setSha256(digest);
        p.setOwnerOrgId(owner);
        p.setRemark(form.remark());
        p.setCreatedBy(SecurityContexts.operatorName());
        return tx.execute(s -> packages.save(p)).getId();
    }

    public PageResult<PackageView> packages(String keyword, PageQuery page) {
        var spec = scopes.current().<FirmwarePackage>spec("ownerOrgId").and(Specs.keyword(keyword, "name", "firmwareVersion"));
        return PageQuery.result(packages.findAll(spec, page.pageable()), OtaService::view);
    }

    public void deletePackage(long id) {
        FirmwarePackage p = loadPackage(id);
        if (tasks.existsByPackageIdAndStatus(id, UpgradeTask.Status.RUNNING)) {
            throw new BizException(PlatformError.OTA_PACKAGE_IN_USE);
        }
        tx.executeWithoutResult(s -> packages.delete(p));
        deleteQuietly(p.getFileKey());
    }

    // ---------------- 任务 ----------------

    public long createTask(TaskForm form) {
        if (form.targetCount() == 0) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.ota.noTarget");
        }
        if (form.targetCount() > MAX_VEHICLES) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.ota.tooManyTargets", MAX_VEHICLES);
        }
        FirmwarePackage pkg = loadPackage(form.packageId());
        if (gateways.getIfAvailable() == null) {
            throw new BizException(PlatformError.COMMAND_UNAVAILABLE);
        }
        int concurrency = Math.clamp(form.concurrency() == null ? props.getOta().getDefaultConcurrency()
                : form.concurrency(), 1, props.getOta().getMaxConcurrency());
        List<UpgradeTaskItem> list = vehicleItems(form.vehicleIds());
        Set<String> included = list.stream().map(UpgradeTaskItem::getTerminalId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        for (String terminalId : form.terminalIds()) {
            String id = terminalId == null ? "" : terminalId.trim();
            if (!id.isEmpty() && included.add(id)) {
                list.add(terminalItem(id));
            }
        }
        UpgradeTask task = new UpgradeTask();
        task.setName(form.name().trim());
        task.setPackageId(pkg.getId());
        task.setStatus(UpgradeTask.Status.RUNNING);
        task.setConcurrency(concurrency);
        task.setTotal(list.size());
        task.setOwnerOrgId(SecurityContexts.requirePrincipal().orgId());
        task.setCreatedBy(SecurityContexts.operatorName());
        task.setStartedAt(clock.instant());
        long id = tx.execute(s -> {
            long taskId = tasks.save(task).getId();
            list.forEach(i -> i.setTaskId(taskId));
            items.saveAll(list);
            return taskId;
        });
        runner.start(id);
        return id;
    }

    /** 按车辆：发给车辆的主终端，没绑终端的直接记失败。 */
    private List<UpgradeTaskItem> vehicleItems(List<Long> vehicleIds) {
        List<UpgradeTaskItem> list = new ArrayList<>();
        for (Long vehicleId : vehicleIds.stream().distinct().toList()) {
            guard.checkVehicle(vehicleId);
            UpgradeTaskItem item = new UpgradeTaskItem();
            item.setVehicleId(vehicleId);
            var brief = vehicles.get(vehicleId);
            item.setPlateNo(brief == null ? null : brief.plateNo());
            item.setOrgId(brief == null ? null : brief.orgId());
            DeviceRef ref = directory.findByVehicle(vehicleId).orElse(null);
            if (ref == null) {
                item.setStatus(UpgradeTaskItem.Status.FAILED);
                item.setError(Messages.get("platform.ota.vehicleNoTerminal"));
            } else {
                item.setTerminalId(ref.terminalId());
                item.setStatus(UpgradeTaskItem.Status.WAITING);
            }
            list.add(item);
        }
        return list;
    }

    /** 按终端号：没绑车也能升级；平台里没登记的终端记失败。 */
    private UpgradeTaskItem terminalItem(String terminalId) {
        guard.checkTerminal(terminalId);
        DeviceRef ref = directory.resolve(terminalId);
        UpgradeTaskItem item = new UpgradeTaskItem();
        item.setTerminalId(terminalId);
        item.setVehicleId(ref.vehicleId());
        item.setPlateNo(ref.plateNo());
        item.setOrgId(ref.orgId());
        if (ref.registered()) {
            item.setStatus(UpgradeTaskItem.Status.WAITING);
        } else {
            item.setStatus(UpgradeTaskItem.Status.FAILED);
            item.setError(Messages.get("platform.ota.terminalNotRegistered"));
        }
        return item;
    }

    /** 一台终端最近的升级记录，新的在前。 */
    public PageResult<TerminalItemView> terminalItems(String terminalId, PageQuery page) {
        guard.checkTerminal(terminalId);
        var result = items.findByTerminalId(terminalId, page.pageable(Sort.by(Sort.Direction.DESC, "id")));
        Map<Long, UpgradeTask> taskById = tasks.findAllById(result.getContent().stream()
                .map(UpgradeTaskItem::getTaskId).distinct().toList()).stream()
                .collect(Collectors.toMap(UpgradeTask::getId, t -> t));
        Map<Long, FirmwarePackage> packageById = packages.findAllById(taskById.values().stream()
                .map(UpgradeTask::getPackageId).distinct().toList()).stream()
                .collect(Collectors.toMap(FirmwarePackage::getId, p -> p));
        return PageQuery.result(result, i -> {
            UpgradeTask t = taskById.get(i.getTaskId());
            FirmwarePackage p = t == null ? null : packageById.get(t.getPackageId());
            return new TerminalItemView(i.getId(), i.getTaskId(), t == null ? null : t.getName(),
                    p == null ? null : p.getName(), p == null ? null : p.getFirmwareVersion(),
                    t == null ? null : t.getStatus(), i.getStatus(), i.getAttempts(), i.getError(), i.getSentAt(),
                    i.getFinishedAt());
        });
    }

    public PageResult<TaskView> tasks(PageQuery page) {
        var result = tasks.findAll(scopes.current().<UpgradeTask>spec("ownerOrgId"),
                page.pageable(Sort.by(Sort.Direction.DESC, "id")));
        return PageQuery.result(result, this::view);
    }

    public TaskView task(long id) {
        return view(loadTask(id));
    }

    public PageResult<ItemView> items(long taskId, UpgradeTaskItem.Status status, PageQuery page) {
        loadTask(taskId);
        var pageable = page.pageable(Sort.by("id"));
        var result = status == null ? items.findByTaskId(taskId, pageable)
                : items.findByTaskIdAndStatus(taskId, status, pageable);
        return PageQuery.result(result, i -> new ItemView(i.getId(), i.getVehicleId(), i.getPlateNo(),
                i.getTerminalId(), i.getStatus(), i.getAttempts(), i.getError(), i.getSentAt(), i.getFinishedAt()));
    }

    public void cancel(long id) {
        UpgradeTask t = loadTask(id);
        if (t.getStatus() != UpgradeTask.Status.RUNNING) {
            throw new BizException(PlatformError.OTA_TASK_FINISHED);
        }
        if (!runner.cancel(id)) {
            // 没在跑（比如刚重启还没恢复）：直接收尾
            tx.executeWithoutResult(s -> {
                items.moveStatus(id, List.of(UpgradeTaskItem.Status.WAITING), UpgradeTaskItem.Status.CANCELLED);
                tasks.findById(id).ifPresent(x -> {
                    x.setStatus(UpgradeTask.Status.CANCELLED);
                    x.setFinishedAt(clock.instant());
                });
            });
        }
    }

    /** 失败、离线的重新排队再发一遍（任务结束后也可以重试）。 */
    public int retry(long id) {
        UpgradeTask t = loadTask(id);
        if (runner.isRunning(id)) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.ota.taskRunning");
        }
        loadPackage(t.getPackageId());
        Integer n = tx.execute(s -> {
            int moved = items.moveStatus(id, List.of(UpgradeTaskItem.Status.FAILED, UpgradeTaskItem.Status.OFFLINE),
                    UpgradeTaskItem.Status.WAITING);
            // 没绑终端的车重试也没用，保持失败
            List<UpgradeTaskItem> unbound = items.findByTaskIdAndStatus(id, UpgradeTaskItem.Status.WAITING).stream()
                    .filter(i -> i.getTerminalId() == null).toList();
            unbound.forEach(i -> i.setStatus(UpgradeTaskItem.Status.FAILED));
            tasks.findById(id).ifPresent(x -> {
                x.setStatus(UpgradeTask.Status.RUNNING);
                x.setFinishedAt(null);
            });
            return moved - unbound.size();
        });
        runner.start(id);
        return n == null ? 0 : n;
    }

    // ---------------- 内部 ----------------

    private FirmwarePackage loadPackage(long id) {
        FirmwarePackage p = packages.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.otaPackage")));
        scopes.checkOrg(p.getOwnerOrgId());
        return p;
    }

    private UpgradeTask loadTask(long id) {
        UpgradeTask t = tasks.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.otaTask")));
        scopes.checkOrg(t.getOwnerOrgId());
        return t;
    }

    private void deleteQuietly(String key) {
        try {
            files.delete(key);
        } catch (IOException e) {
            log.warn("删除升级包文件 {} 失败：{}", key, e.toString());
        }
    }

    private TaskView view(UpgradeTask t) {
        Map<UpgradeTaskItem.Status, Integer> progress = new EnumMap<>(UpgradeTaskItem.Status.class);
        for (Object[] row : items.countByStatus(t.getId())) {
            progress.put((UpgradeTaskItem.Status) row[0], ((Number) row[1]).intValue());
        }
        FirmwarePackage p = packages.findById(t.getPackageId()).orElse(null);
        return new TaskView(t.getId(), t.getName(), t.getPackageId(), p == null ? null : p.getName(),
                p == null ? null : p.getFirmwareVersion(), t.getStatus(), t.getConcurrency(), t.getTotal(), progress,
                t.getCreatedBy(), t.getStartedAt(), t.getFinishedAt());
    }

    private static PackageView view(FirmwarePackage p) {
        return new PackageView(p.getId(), p.getName(), p.getUpgradeType(), p.getMakerId(), p.getFirmwareVersion(),
                p.getFileName(), p.getSize(), p.getSha256(), p.getOwnerOrgId(), p.getRemark(), p.getCreatedBy(),
                p.getCreatedAt());
    }
}
