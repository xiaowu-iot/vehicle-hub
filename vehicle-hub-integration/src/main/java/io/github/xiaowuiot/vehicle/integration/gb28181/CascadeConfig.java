package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;

/**
 * 一个上级的配置快照（密码已解密），运行时用。
 *
 * @param tree       目录按组织树（否则平铺）
 * @param codePrefix 编码前缀 10 位（配置为空时已换成本平台编码前 10 位）
 */
public record CascadeConfig(long id, String name, String serverId, String serverDomain, String serverHost,
                            int serverPort, String transport, String localId, String password, int expires,
                            int keepaliveInterval, int keepaliveMaxMisses, VehicleScope scope, boolean tree,
                            String codePrefix, String groupType, String orgType, String channelType,
                            int catalogPerPacket, String rootName, boolean subStream) {

    /** 根节点（业务分组）的编码 */
    public String rootCode() {
        return GbCascadeCodes.code(codePrefix, groupType, 1);
    }

    public String key() {
        return String.valueOf(id);
    }

    static CascadeConfig of(GbCascadeUpstream u, String password) {
        String prefix = u.getCodePrefix() == null || u.getCodePrefix().isBlank() ? u.getLocalId().substring(0, 10)
                : u.getCodePrefix().trim();
        return new CascadeConfig(u.getId(), u.getName(), u.getServerId(), blankToNull(u.getServerDomain()),
                u.getServerHost(), u.getServerPort(), u.getTransport(), u.getLocalId(), password == null ? "" : password,
                u.getExpires(), u.getKeepaliveInterval(), u.getKeepaliveMaxMisses(),
                VehicleScope.of(u.getScopeType(), u.getScopeIds(), false), !"FLAT".equals(u.getCatalogMode()),
                prefix, u.getGroupType(), u.getOrgType(), u.getChannelType(), u.getCatalogPerPacket(),
                blankToNull(u.getRootName()), u.isSubStream());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
