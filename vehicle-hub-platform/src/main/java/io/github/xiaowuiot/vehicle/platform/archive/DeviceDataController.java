package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.storage.FileKeys;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 终端上来的多媒体、主动安全报警及附件、新能源数据、插拔卡记录。文件下载校验数据权限后走 FileStore
 * （对象存储返回预签名地址重定向，本地存储由这里代理输出）。
 * <p>
 * 页面用 {@code /link} 先取直连地址：对象存储时浏览器直接从存储下载，不经过平台、不需要桶开跨域；
 * 本地存储时地址为空，页面再带令牌走 {@code /content} 代理下载。
 */
@Tag(name = "终端数据记录")
@RestController
@RequestMapping("/api/v1")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DeviceDataController {

    private final MediaFileRepository media;
    private final AttachmentFileRepository attachments;
    private final SafetyAlarmRecordRepository safetyAlarms;
    private final EnergyRecordRepository energy;
    private final DriverEventRepository driverEvents;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final FileStore files;
    private final HubProperties hub;

    /** 文件直连地址：对象存储时是预签名地址（{@code expiresAt} 后失效），本地存储时 {@code url} 为空 */
    public record FileLink(String url, Instant expiresAt) {
    }

    private record StoredFile(String key, String fileName) {
    }

    public record RecordQuery(Long vehicleId, String terminalId, Instant from, Instant to) {
    }

    public record MediaView(long id, String terminalId, Long vehicleId, long mediaId, int mediaType, int format,
                            int eventCode, int channel, Double lng, Double lat, Instant occurredAt) {
    }

    public record SafetyAlarmView(long id, String terminalId, Long vehicleId, SafetyAlarm.Category category,
                                  int typeCode, String typeName, int level, int status, long alarmId, String alarmKey,
                                  int attachmentCount, String dialect, Double lng, Double lat, Double speed,
                                  String details, Instant occurredAt) {
    }

    public record AttachmentView(long id, String terminalId, Long vehicleId, String alarmKey, String alarmNo,
                                 String fileName, long size, Instant occurredAt) {
    }

    public record EnergyView(long id, String terminalId, Long vehicleId, String protocol, String vin, int command,
                             String data, Instant collectedAt, Instant occurredAt) {
    }

    public record DriverEventView(long id, String terminalId, Long vehicleId, Long driverId, int cardState,
                                  int readResult, String driverName, String certificateNo, Instant eventTime,
                                  Instant occurredAt) {
    }

    @Operation(summary = "多媒体记录", description = "终端上传的照片、录音、录像（0x0801）")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/media-files")
    public ApiResponse<PageResult<MediaView>> mediaFiles(RecordQuery q, PageQuery page) {
        return ApiResponse.ok(PageQuery.result(media.findAll(spec(q), page.pageable(byTime())), f ->
                new MediaView(f.getId(), f.getTerminalId(), f.getVehicleId(), f.getMediaId(), f.getMediaType(),
                        f.getFormat(), f.getEventCode(), f.getChannel(), f.getLng(), f.getLat(), f.getOccurredAt())));
    }

    @Operation(summary = "下载多媒体文件")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/media-files/{id}/content")
    public ResponseEntity<?> mediaContent(@PathVariable long id) throws IOException {
        return download(mediaFile(id));
    }

    @Operation(summary = "多媒体文件直连地址", description = "对象存储时返回预签名地址，本地存储时 url 为空（改用 /content）")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/media-files/{id}/link")
    public ApiResponse<FileLink> mediaLink(@PathVariable long id) {
        return ApiResponse.ok(link(mediaFile(id)));
    }

    private StoredFile mediaFile(long id) {
        MediaFile f = media.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.mediaRecord")));
        guard.checkTerminal(f.getTerminalId());
        return new StoredFile(f.getFileKey(), "media-" + f.getMediaId() + extension(f.getFileKey()));
    }

    @Operation(summary = "主动安全报警记录", description = "终端上报的原始记录；平台报警与处置见报警接口")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/safety-alarms")
    public ApiResponse<PageResult<SafetyAlarmView>> safetyAlarms(RecordQuery q, SafetyAlarm.Category category,
                                                                 PageQuery page) {
        Specification<SafetyAlarmRecord> spec = this.<SafetyAlarmRecord>spec(q).and(Specs.eq("category", category));
        return ApiResponse.ok(PageQuery.result(safetyAlarms.findAll(spec, page.pageable(byTime())), r ->
                new SafetyAlarmView(r.getId(), r.getTerminalId(), r.getVehicleId(), r.getCategory(), r.getTypeCode(),
                        r.getTypeName(), r.getLevel(), r.getStatus(), r.getAlarmId(), r.getAlarmKey(),
                        r.getAttachmentCount(), r.getDialect(), r.getLng(), r.getLat(), r.getSpeed(), r.getDetails(),
                        r.getOccurredAt())));
    }

    @Operation(summary = "报警的附件列表")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/safety-alarms/{id}/attachments")
    public ApiResponse<List<AttachmentView>> alarmAttachments(@PathVariable long id) {
        SafetyAlarmRecord r = safetyAlarms.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.alarmRecord")));
        guard.checkTerminal(r.getTerminalId());
        if (r.getAlarmKey() == null) {
            return ApiResponse.ok(List.of());
        }
        return ApiResponse.ok(attachments.findByAlarmKeyOrderByOccurredAtAsc(r.getAlarmKey()).stream()
                .filter(a -> a.getTerminalId().equals(r.getTerminalId()))
                .map(DeviceDataController::view).toList());
    }

    @Operation(summary = "报警附件记录")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/attachments")
    public ApiResponse<PageResult<AttachmentView>> attachments(RecordQuery q, PageQuery page) {
        return ApiResponse.ok(PageQuery.result(attachments.findAll(spec(q), page.pageable(byTime())),
                DeviceDataController::view));
    }

    @Operation(summary = "下载报警附件")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/attachments/{id}/content")
    public ResponseEntity<?> attachmentContent(@PathVariable long id) throws IOException {
        return download(attachmentFile(id));
    }

    @Operation(summary = "报警附件直连地址", description = "对象存储时返回预签名地址，本地存储时 url 为空（改用 /content）")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/attachments/{id}/link")
    public ApiResponse<FileLink> attachmentLink(@PathVariable long id) {
        return ApiResponse.ok(link(attachmentFile(id)));
    }

    private StoredFile attachmentFile(long id) {
        AttachmentFile f = attachments.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.attachment")));
        guard.checkTerminal(f.getTerminalId());
        return new StoredFile(f.getFileKey(), FileKeys.safeTerminalFileName(f.getFileName()));
    }

    @Operation(summary = "新能源 / 排放数据", description = "GB/T 32960、HJ 1239 数据包，data 为按信息类型解析后的 JSON")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/energy-records")
    public ApiResponse<PageResult<EnergyView>> energyRecords(RecordQuery q, PageQuery page) {
        return ApiResponse.ok(PageQuery.result(energy.findAll(spec(q), page.pageable(byTime())), r ->
                new EnergyView(r.getId(), r.getTerminalId(), r.getVehicleId(),
                        r.getProtocol() == null ? null : r.getProtocol().name(), r.getVin(), r.getCommand(),
                        r.getData(), r.getCollectedAt(), r.getOccurredAt())));
    }

    @Operation(summary = "驾驶员插拔卡记录")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping("/driver-events")
    public ApiResponse<PageResult<DriverEventView>> driverEvents(RecordQuery q, Long driverId, PageQuery page) {
        Specification<DriverEvent> spec = this.<DriverEvent>spec(q).and(Specs.eq("driverId", driverId));
        return ApiResponse.ok(PageQuery.result(driverEvents.findAll(spec, page.pageable(byTime())), r ->
                new DriverEventView(r.getId(), r.getTerminalId(), r.getVehicleId(), r.getDriverId(), r.getCardState(),
                        r.getReadResult(), r.getDriverName(), r.getCertificateNo(), r.getEventTime(),
                        r.getOccurredAt())));
    }

    private <T> Specification<T> spec(RecordQuery q) {
        return scopes.current().<T>spec("orgId")
                .and(Specs.eq("vehicleId", q.vehicleId()))
                .and(Specs.eq("terminalId", q.terminalId()))
                .and(Specs.between("occurredAt", q.from(), q.to()));
    }

    private static Sort byTime() {
        return Sort.by(Sort.Direction.DESC, "occurredAt");
    }

    /** 对象存储：预签名地址；本地存储：url 为空 */
    private FileLink link(StoredFile f) {
        Duration ttl = hub.getStorage().getPresignTtl();
        return presign(f, ttl).map(url -> new FileLink(url, Instant.now().plus(ttl)))
                .orElseGet(() -> new FileLink(null, null));
    }

    private Optional<String> presign(StoredFile f, Duration ttl) {
        return files.presignedUrl(f.key(), ttl, f.fileName(), inlineSafe(mediaType(f.fileName())));
    }

    private static MediaType mediaType(String fileName) {
        return fileName == null ? MediaType.APPLICATION_OCTET_STREAM
                : MediaTypeFactory.getMediaType(fileName).orElse(MediaType.APPLICATION_OCTET_STREAM);
    }

    private ResponseEntity<?> download(StoredFile f) throws IOException {
        var presigned = presign(f, hub.getStorage().getPresignTtl());
        if (presigned.isPresent()) {
            return ResponseEntity.status(302).location(URI.create(presigned.get())).build();
        }
        String key = f.key();
        String fileName = f.fileName();
        InputStream in = files.open(key).orElseThrow(() -> new BizException(PlatformError.FILE_MISSING));
        MediaType guessed = mediaType(fileName);
        boolean inline = inlineSafe(guessed);
        var disposition = inline ? ContentDisposition.inline() : ContentDisposition.attachment();
        var builder = ResponseEntity.ok().contentType(inline ? guessed : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        disposition.filename(fileName, StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "sandbox; default-src 'none'; img-src 'self'; media-src 'self'");
        files.size(key).ifPresent(builder::contentLength);
        return builder.body(new InputStreamResource(in));
    }

    /**
     * 文件名来自终端（附件名由终端上报），不可信：只有图片、音视频按原类型在浏览器里直接打开；
     * HTML、SVG 之类能带脚本的一律当二进制下载，否则终端就能往平台域名下塞脚本（存储型 XSS）。
     */
    static boolean inlineSafe(MediaType type) {
        String main = type.getType();
        return ("image".equals(main) && !type.getSubtype().contains("svg")) || "video".equals(main) || "audio".equals(main);
    }

    private static String extension(String key) {
        int dot = key == null ? -1 : key.lastIndexOf('.');
        return dot < 0 ? "" : key.substring(dot);
    }

    private static AttachmentView view(AttachmentFile a) {
        return new AttachmentView(a.getId(), a.getTerminalId(), a.getVehicleId(), a.getAlarmKey(), a.getAlarmNo(),
                a.getFileName(), a.getSize(), a.getOccurredAt());
    }
}
