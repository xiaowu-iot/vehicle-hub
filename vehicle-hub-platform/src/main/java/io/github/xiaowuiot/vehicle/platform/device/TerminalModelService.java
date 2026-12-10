package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.video.VideoChannel;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.sensor.SensorTemplateRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 终端型号。型号是全局字典（不分组织）。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TerminalModelService {

    private final TerminalModelRepository models;
    private final TerminalRepository terminals;
    private final SensorTemplateRepository templates;
    private final ApplicationEventPublisher events;

    public record ModelForm(@NotBlank @Size(max = 64) String maker,
                            @NotBlank @Size(max = 64) String model,
                            @Size(max = 16) String protocolVersion,
                            @Size(max = 16) String safetyDialect,
                            @Min(0) @Max(64) Integer videoChannels,
                            Long sensorTemplateId,
                            @Size(max = 255) String remark,
                            @Size(max = VideoChannel.MAX_COUNT) List<VideoChannel> videoChannelList) {
    }

    /**
     * @param videoChannels    通道数，0 表示没配
     * @param videoChannelList 通道列表（只配了数量的老数据按 1~N 给出），没配为空列表
     */
    public record ModelView(long id, String maker, String model, String protocolVersion, String safetyDialect,
                            int videoChannels, Long sensorTemplateId, String remark, List<VideoChannel> videoChannelList) {
    }

    /** 型号改了传感器模板，需要通知按型号缓存模板的地方。 */
    public record ModelChanged(long modelId) {
    }

    @Transactional(readOnly = true)
    public List<ModelView> list() {
        return models.findAll(Sort.by("maker", "model")).stream().map(TerminalModelService::view).toList();
    }

    @Transactional
    public long create(ModelForm form) {
        TerminalModel m = new TerminalModel();
        apply(m, form);
        return models.save(m).getId();
    }

    @Transactional
    public void update(long id, ModelForm form) {
        TerminalModel m = models.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.model")));
        apply(m, form);
        events.publishEvent(new ModelChanged(id));
    }

    @Transactional
    public void delete(long id) {
        TerminalModel m = models.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.model")));
        if (terminals.existsByModelId(id)) {
            throw BizException.i18n(PlatformError.IN_USE, "platform.model.inUse");
        }
        models.delete(m);
        events.publishEvent(new ModelChanged(id));
    }

    private void apply(TerminalModel m, ModelForm form) {
        models.findByMakerAndModel(form.maker().trim(), form.model().trim())
                .filter(o -> !Objects.equals(o.getId(), m.getId()))
                .ifPresent(o -> {
                    throw new BizException(PlatformError.MODEL_EXISTS);
                });
        if (form.sensorTemplateId() != null && !templates.existsById(form.sensorTemplateId())) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.model.templateNotFound");
        }
        m.setMaker(form.maker().trim());
        m.setModel(form.model().trim());
        m.setProtocolVersion(form.protocolVersion());
        m.setSafetyDialect(form.safetyDialect());
        TerminalChannels.apply(form.videoChannels(), form.videoChannelList(),
                n -> m.setVideoChannels(n == null ? 0 : n), m::setVideoChannelList);
        m.setSensorTemplateId(form.sensorTemplateId());
        m.setRemark(form.remark());
    }

    private static ModelView view(TerminalModel m) {
        List<VideoChannel> channels = TerminalChannels.ofModel(m);
        return new ModelView(m.getId(), m.getMaker(), m.getModel(), m.getProtocolVersion(), m.getSafetyDialect(),
                channels == null ? 0 : channels.size(), m.getSensorTemplateId(), m.getRemark(),
                channels == null ? List.of() : channels);
    }
}
