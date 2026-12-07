package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.vehicle.core.common.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 媒体模块错误码，30xxx 段。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum MediaError implements ErrorCode {

    STREAM_NOT_FOUND(30001, "视频流不存在或已关闭", 404),
    TOKEN_INVALID(30002, "播放令牌无效或已过期", 403),
    TOO_MANY_VIEWERS(30003, "这路视频观看人数已满", 429),
    TOO_MANY_STREAMS(30004, "媒体服务同时打开的视频路数已满", 429),
    PUBLISH_TIMEOUT(30005, "终端没有推流", 504),
    TALK_DISABLED(30006, "未开启双向对讲", 503),
    NO_TERMINAL(30007, "车辆没有绑定终端", 404),
    CHANNEL_RESERVED(30008, "该通道是对讲通道，不能当视频播放", 400),
    BAD_STREAM_ID(30009, "流标识格式不正确", 400),
    FORWARD_DISABLED(30010, "视频转发未启用", 503),
    FORWARD_NOT_CONFIGURED(30011, "视频转发还没有配置对外播放地址", 503),
    ZLM_FAILED(30012, "调用 ZLMediaKit 接口失败", 502),
    GB28181_NOT_CONFIGURED(30013, "国标点播需要先在「视频转发」里配置 ZLMediaKit（接口地址、密钥、回调密钥）", 503);

    private final int code;
    private final String message;
    private final int httpStatus;
}
