package io.github.xiaowuiot.vehicle.integration.jt809;

/**
 * 809 事件的种类。
 */
public enum Jt809EventKind {
    /** 平台查岗 0x9301 / 0x1301 */
    POST_QUERY,
    /** 下发平台间报文 0x9302 / 0x1302 */
    PLATFORM_INFO,
    /** 报警督办 0x9401 / 0x1401 */
    URGE_TODO,
    /** 报警预警 0x9402、实时交换报警 0x9403 */
    WARN_NOTICE,
    /** 上报报警 0x1402（我方是上级时收到） */
    WARN_REPORT,
    /** 车辆拍照 0x9502 / 0x1502 */
    TAKE_PHOTO,
    /** 单向监听 0x9501 / 0x1501 */
    MONITOR,
    /** 下发车辆报文 0x9503 / 0x1503 */
    TEXT,
    /** 上报行驶记录 0x9504 / 0x1504 */
    TRAVEL_RECORD,
    /** 应急接入监管平台 0x9505 / 0x1505 */
    EMERGENCY_ACCESS,
    /** 补报静态信息 0x9601 / 0x1601 */
    STATIC_INFO,
    /** 启动 / 结束定位信息交换 0x9205 / 0x9206 */
    EXCHANGE_CONTROL,
    /** 申请 / 取消交换、补发定位的应答 0x9207 ~ 0x9209 */
    EXCHANGE_REPLY,
    /** 上报驾驶员身份 0x920A / 0x120A */
    DRIVER_INFO,
    /** 上报电子运单 0x920B / 0x120B */
    WAYBILL,
    /** 车辆注册信息 0x1201（我方是上级时收到） */
    VEHICLE_REGISTER,
    /** 链路通知：0x1007 / 0x1008 / 0x9007 / 0x9008 */
    LINK_NOTICE,
    /** 其他 */
    OTHER
}
