package io.github.xiaowuiot.vehicle.ai.setting;

import io.github.xiaowuiot.vehicle.ai.model.ChatProtocol;
import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 模型档案。apiKey 存密文。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ai_model")
public class AiModel extends BaseEntity {

    private String name;
    @Enumerated(EnumType.STRING)
    private ChatProtocol protocol;
    private String baseUrl;
    private String apiKey;
    private String model;
    private Double temperature;
    private int timeoutSeconds;
    private int maxTokens;
    private boolean useForChat;
    private boolean useForVision;
    private boolean enabled = true;
    private String remark;
}
