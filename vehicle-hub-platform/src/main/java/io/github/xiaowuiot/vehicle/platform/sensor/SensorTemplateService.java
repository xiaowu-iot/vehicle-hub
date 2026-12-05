package io.github.xiaowuiot.vehicle.platform.sensor;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.Forms;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.device.TerminalModelRepository;
import io.github.xiaowuiot.vehicle.platform.device.TerminalModelService;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 传感器模板管理，以及上行链路上「终端型号 → 模板字段」的缓存（解析每条透传都要用）。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class SensorTemplateService {

    private static final TypeReference<List<SensorField>> FIELDS = new TypeReference<>() {
    };

    private final SensorTemplateRepository templates;
    private final TerminalModelRepository models;
    private final JsonMapper json;
    private final Validator validator;
    private final LoadingCache<Long, List<SensorField>> byModel;

    public SensorTemplateService(SensorTemplateRepository templates, TerminalModelRepository models, JsonMapper json,
                                 Validator validator) {
        this.templates = templates;
        this.models = models;
        this.json = json;
        this.validator = validator;
        this.byModel = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(10))
                .build(this::loadForModel);
    }

    public record TemplateForm(@NotBlank @Size(max = 64) String name, @NotEmpty @Size(max = 200) List<@Valid SensorField> fields,
                               @Size(max = 255) String remark) {
    }

    public record TemplateView(long id, String name, List<SensorField> fields, String remark) {
    }

    /** 上行链路调用：没有型号或型号没配模板返回空列表。 */
    public List<SensorField> fieldsForModel(Long modelId) {
        return modelId == null ? List.of() : byModel.get(modelId);
    }

    @Transactional(readOnly = true)
    public List<TemplateView> list() {
        return templates.findAll().stream().map(this::view).toList();
    }

    @Transactional
    public long create(TemplateForm form) {
        SensorTemplate t = new SensorTemplate();
        apply(t, form);
        return templates.save(t).getId();
    }

    @Transactional
    public void update(long id, TemplateForm form) {
        SensorTemplate t = templates.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.sensorTemplate")));
        apply(t, form);
        byModel.invalidateAll();
    }

    @Transactional
    public void delete(long id) {
        SensorTemplate t = templates.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.sensorTemplate")));
        if (models.existsBySensorTemplateId(id)) {
            throw BizException.i18n(PlatformError.IN_USE, "platform.sensor.inUse");
        }
        templates.delete(t);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onModelChanged(TerminalModelService.ModelChanged e) {
        byModel.invalidate(e.modelId());
    }

    private void apply(SensorTemplate t, TemplateForm form) {
        Set<String> keys = new HashSet<>();
        for (SensorField f : form.fields()) {
            Forms.validate(validator, f);
            if (!keys.add(f.key())) {
                throw BizException.i18n(PlatformError.SENSOR_TEMPLATE_INVALID, "platform.sensor.duplicateKey", f.key());
            }
            if (f.byteLength() <= 0) {
                throw BizException.i18n(PlatformError.SENSOR_TEMPLATE_INVALID, "platform.sensor.lengthRequired", f.key());
            }
        }
        t.setName(form.name().trim());
        t.setFields(json.writeValueAsString(form.fields()));
        t.setRemark(form.remark());
    }

    private List<SensorField> loadForModel(Long modelId) {
        return models.findById(modelId)
                .map(m -> m.getSensorTemplateId())
                .flatMap(templates::findById)
                .map(this::fields)
                .orElse(List.of());
    }

    private List<SensorField> fields(SensorTemplate t) {
        try {
            return List.copyOf(json.readValue(t.getFields(), FIELDS));
        } catch (JacksonException e) {
            log.warn("传感器模板 {} 的字段定义无法解析：{}", t.getId(), e.getOriginalMessage());
            return List.of();
        }
    }

    private TemplateView view(SensorTemplate t) {
        return new TemplateView(t.getId(), t.getName(), fields(t), t.getRemark());
    }
}
