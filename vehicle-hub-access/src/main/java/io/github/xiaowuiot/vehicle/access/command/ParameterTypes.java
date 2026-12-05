package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt808.body.TerminalParams;

/**
 * 补登记协议库没登记类型的标准参数。
 * <p>
 * 协议库只登记了 2013 版的字符串参数；没登记的按长度解析，1、2、4 字节的值会被当成数字
 * （比如 4 个字符的 APN「WAP1」会被解成整数），其余长度的会变成字节数组。
 */
public final class ParameterTypes {

    /** JT/T 808-2019 新增的字符串参数：从服务器 APN、拨号用户名、拨号密码、备份地址（0x0023 ~ 0x0026）。 */
    static final long[] STRINGS_2019 = {0x0023, 0x0024, 0x0025, 0x0026};

    private ParameterTypes() {
    }

    /** 幂等，接入服务启动前调用一次。 */
    public static void register() {
        for (long id : STRINGS_2019) {
            TerminalParams.registerType(id, TerminalParams.Type.STRING);
        }
    }
}
