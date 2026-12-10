package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.video.VideoChannel;

import java.util.List;
import java.util.function.Consumer;

/**
 * 终端、终端型号的视频通道，视频监控页、大屏、视频转发、国标级联目录都按这里的规则取：
 * <ol>
 *   <li>终端自己配的：通道列表优先；只配了通道数的老数据按 1~N；配成 0 / 空列表表示没有视频</li>
 *   <li>其次终端型号配的（型号上的 0 / 空列表当作没配）</li>
 *   <li>都没配返回 null，调用方按 1~4 路处理</li>
 * </ol>
 */
final class TerminalChannels {

    private TerminalChannels() {
    }

    /** 终端自己配的；没配返回 null，空列表表示没有视频 */
    static List<VideoChannel> ofTerminal(Terminal t) {
        List<VideoChannel> list = VideoChannel.parse(t.getVideoChannelList());
        if (list != null && !list.isEmpty()) {
            return list;
        }
        return t.getVideoChannels() == null ? null : VideoChannel.range(t.getVideoChannels());
    }

    /** 型号上配的；没配返回 null */
    static List<VideoChannel> ofModel(TerminalModel m) {
        if (m == null) {
            return null;
        }
        List<VideoChannel> list = VideoChannel.parse(m.getVideoChannelList());
        if (list != null && !list.isEmpty()) {
            return list;
        }
        return m.getVideoChannels() > 0 ? VideoChannel.range(m.getVideoChannels()) : null;
    }

    /** 实际生效的通道；都没配返回 null */
    static List<VideoChannel> resolve(Terminal t, TerminalModel model) {
        List<VideoChannel> own = ofTerminal(t);
        return own != null ? own : ofModel(model);
    }

    /**
     * 表单里的通道写回档案：传了列表按列表（通道数 = 列表长度，空列表表示没有视频），否则按通道数（为空表示按型号）。
     *
     * @throws BizException 通道号超出 1~255
     */
    static void apply(Integer count, List<VideoChannel> list, Consumer<Integer> setCount, Consumer<String> setList) {
        if (list == null) {
            setCount.accept(count);
            setList.accept(null);
            return;
        }
        for (VideoChannel c : list) {
            if (c == null || !VideoChannel.valid(c.no())) {
                throw BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.badChannel",
                        c == null ? "null" : String.valueOf(c.no()));
            }
        }
        List<VideoChannel> normalized = VideoChannel.normalize(list);
        setCount.accept(normalized.size());
        setList.accept(normalized.isEmpty() ? null : VideoChannel.format(normalized));
    }
}
