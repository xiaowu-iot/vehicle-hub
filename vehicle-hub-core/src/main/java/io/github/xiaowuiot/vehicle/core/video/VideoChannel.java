package io.github.xiaowuiot.vehicle.core.video;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 一路视频通道：逻辑通道号 + 是否接了云台。
 * <p>
 * 终端上的通道号不一定连续：4 路 DVR 只接了 3 个摄像头，LAN 口的云台机映射到 5 号，那就是 1、2、3、5。
 * 存库时写成一行文本（{@link #format}），如 {@code 1,2,3,5:ptz}。
 *
 * @param no  逻辑通道号 1~255
 * @param ptz 接了云台（视频页显示云台面板）；接口里不传按没有云台
 */
public record VideoChannel(int no, Boolean ptz) {

    public VideoChannel {
        ptz = Boolean.TRUE.equals(ptz);
    }

    public static final int MIN_NO = 1;
    public static final int MAX_NO = 255;
    /** 一台终端最多配几路 */
    public static final int MAX_COUNT = 64;

    private static final String PTZ_MARK = ":ptz";

    /** 只配了通道数的老数据：1~n，都不带云台。 */
    public static List<VideoChannel> range(int n) {
        return IntStream.rangeClosed(1, Math.clamp(n, 0, MAX_COUNT)).mapToObj(i -> new VideoChannel(i, false)).toList();
    }

    /**
     * 整理成标准形式：按通道号排序、去重（同一通道号出现多次时有一处标了云台就算有云台），去掉超出范围的通道号。
     */
    public static List<VideoChannel> normalize(Collection<VideoChannel> channels) {
        if (channels == null) {
            return List.of();
        }
        Map<Integer, Boolean> byNo = new TreeMap<>();
        for (VideoChannel c : channels) {
            if (c != null && valid(c.no())) {
                byNo.merge(c.no(), c.ptz(), Boolean::logicalOr);
            }
        }
        List<VideoChannel> out = new ArrayList<>(byNo.size());
        byNo.forEach((no, ptz) -> out.add(new VideoChannel(no, ptz)));
        return List.copyOf(out);
    }

    /** 存库文本，如 {@code 1,2,3,5:ptz}；空列表为空串。 */
    public static String format(Collection<VideoChannel> channels) {
        return normalize(channels).stream()
                .map(c -> c.ptz() ? c.no() + PTZ_MARK : String.valueOf(c.no()))
                .collect(Collectors.joining(","));
    }

    /**
     * 解析存库文本。认不出的片段跳过，不抛异常（库里的旧数据或手改的数据不能让页面打不开）。
     *
     * @return null 表示没配（文本为 null）；空串表示配成了没有视频
     */
    public static List<VideoChannel> parse(String text) {
        if (text == null) {
            return null;
        }
        List<VideoChannel> out = new ArrayList<>();
        for (String part : text.split(",")) {
            String s = part.strip().toLowerCase(Locale.ROOT);
            if (s.isEmpty()) {
                continue;
            }
            boolean ptz = s.endsWith(PTZ_MARK);
            String no = ptz ? s.substring(0, s.length() - PTZ_MARK.length()).strip() : s;
            try {
                out.add(new VideoChannel(Integer.parseInt(no), ptz));
            } catch (NumberFormatException ignored) {
                // 跳过
            }
        }
        return normalize(out);
    }

    public static boolean valid(int no) {
        return no >= MIN_NO && no <= MAX_NO;
    }
}
