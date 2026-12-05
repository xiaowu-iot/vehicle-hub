package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

/**
 * 流关闭的原因。{@link #notifyTerminal()} 决定要不要下发 0x9102 / 0x9202 让终端停推：
 * 终端自己已经停了（回放放完）、开流本来就失败、马上要下发新的回放请求时不用发。
 */
public enum CloseReason {

    IDLE("media.close.idle", true),
    PUBLISH_TIMEOUT("media.close.publishTimeout", true),
    START_FAILED("media.close.startFailed", false),
    PLAYBACK_FINISHED("media.close.playbackFinished", false),
    PUBLISHER_GONE("media.close.publisherGone", true),
    REPLACED("media.close.replaced", false),
    STOPPED("media.close.stopped", true),
    SHUTDOWN("media.close.shutdown", true);

    private final String labelKey;
    private final boolean notifyTerminal;

    CloseReason(String labelKey, boolean notifyTerminal) {
        this.labelKey = labelKey;
        this.notifyTerminal = notifyTerminal;
    }

    /** 当前语言的原因说明。 */
    public String label() {
        return Messages.get(labelKey);
    }

    public boolean notifyTerminal() {
        return notifyTerminal;
    }
}
