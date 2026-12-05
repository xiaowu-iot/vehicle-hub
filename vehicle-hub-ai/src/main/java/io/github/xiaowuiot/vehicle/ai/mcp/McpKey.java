package io.github.xiaowuiot.vehicle.ai.mcp;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * MCP 访问密钥：只存 SHA-256 哈希，明文只在创建时返回一次。绑定一个平台用户，工具按这个用户的权限和数据权限执行。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ai_mcp_key")
public class McpKey extends BaseEntity {

    private String name;
    /** 明文的开头几位，列表里用来认出是哪把密钥 */
    private String keyPrefix;
    private String keyHash;
    private long userId;
    /** 允许使用写工具（只会生成待确认动作，仍需在后台确认） */
    private boolean allowWrite;
    private boolean enabled = true;
    private Instant expiresAt;
    private Instant lastUsedAt;
    private String createdBy;
    private String remark;
}
