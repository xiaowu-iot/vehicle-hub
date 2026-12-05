package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.protocol.jt808.Jt808Version;

/**
 * 向上游转发用的协议版本：跟随终端（原样转发，最忠实），或固定一个版本（上游只认某个版本时，平台负责转换消息头）。
 */
public enum ForwardVersion {

    FOLLOW(null), V2011(Jt808Version.V2011), V2013(Jt808Version.V2013), V2019(Jt808Version.V2019);

    private final Jt808Version fixed;

    ForwardVersion(Jt808Version fixed) {
        this.fixed = fixed;
    }

    /** 实际用的版本：固定版本，或终端自己的版本。 */
    public Jt808Version resolve(Jt808Version terminal) {
        return fixed != null ? fixed : terminal;
    }
}
