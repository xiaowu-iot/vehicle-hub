package io.github.xiaowuiot.vehicle.media.video;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.play.MediaUrls;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.relay.RtmpRelayListener;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.PlaybackPace;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.github.xiaowuiot.vehicle.media.stream.StreamSignaling;
import io.github.xiaowuiot.vehicle.media.stream.StreamSpec;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.MediaInfo;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.PlayView;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.Recording;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.StreamStatus;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 视频业务：开流（实时、回放、对讲）、签发播放令牌、查录像、回放控制、流状态。
 * <p>
 * 开流时在请求线程上等终端应答（虚拟线程，阻塞不占平台线程）：多人同时点同一路，只有第一个人触发下发，
 * 其余人等同一个应答，结果一致。
 */
@Slf4j
public class VideoService {

    private final StreamManager streams;
    private final StreamSignaling signaling;
    private final PlayTokenService tokens;
    private final MediaUrls urls;
    private final DeviceDirectory directory;
    private final AccessGuard guard;
    private final MediaProperties props;
    private final Optional<RtmpRelayListener> relay;
    private final RecordingMapper recordings;

    public VideoService(StreamManager streams, StreamSignaling signaling, PlayTokenService tokens, MediaUrls urls,
                        DeviceDirectory directory, AccessGuard guard, MediaProperties props,
                        Optional<RtmpRelayListener> relay, ZoneId zone) {
        this.streams = streams;
        this.signaling = signaling;
        this.tokens = tokens;
        this.urls = urls;
        this.directory = directory;
        this.guard = guard;
        this.props = props;
        this.relay = relay;
        this.recordings = new RecordingMapper(zone);
    }

    // ======================= 实时 / 对讲 =======================

    public PlayView live(VideoDtos.LiveRequest req) {
        String terminalId = resolveTerminal(req.terminalId(), req.vehicleId());
        if (props.getTalk().isEnabled() && req.channel() == props.getTalk().getChannel()) {
            throw new BizException(MediaError.CHANNEL_RESERVED);
        }
        var spec = new StreamSpec.Live(terminalId, req.channel(),
                Objects.requireNonNullElse(req.streamType(), StreamType.SUB), !Boolean.FALSE.equals(req.audio()));
        return open(spec, PlayTokenService.Scope.PLAY);
    }

    public PlayView talk(VideoDtos.TalkRequest req) {
        if (!props.getTalk().isEnabled()) {
            throw new BizException(MediaError.TALK_DISABLED);
        }
        String terminalId = resolveTerminal(req.terminalId(), req.vehicleId());
        int channel = req.channel() != null ? req.channel() : props.getTalk().getChannel();
        return open(new StreamSpec.Talk(terminalId, channel), PlayTokenService.Scope.TALK);
    }

    /**
     * 停止观看：播放器已经断开、没有别人在看就立刻关流（不等宽限期）；还有人在看则只是提示，
     * 由最后一个人离开后的宽限期关流。
     *
     * @return 还在看的人数
     */
    public int stop(String streamId) {
        StreamId id = StreamId.parse(streamId);
        guard.checkTerminal(id.terminalId());
        return streams.release(id);
    }

    // ======================= 回放 =======================

    public List<Recording> recordings(String terminalId, Long vehicleId, int channel, Instant start, Instant end,
                                      long alarmFlags, int mediaType, int streamType, int storageType) {
        String tid = resolveTerminal(terminalId, vehicleId);
        checkRange(start, end);
        var command = new DeviceCommand.QueryRecordings(channel, signaling.terminalTime(start),
                signaling.terminalTime(end), alarmFlags, mediaType, streamType, storageType);
        CommandReply reply = await(signaling.send(tid, command), Messages.get("media.video.queryRecordings"));
        return recordings.map(reply.body());
    }

    public PlayView playback(VideoDtos.PlaybackRequest req) {
        String terminalId = resolveTerminal(req.terminalId(), req.vehicleId());
        checkRange(req.start(), req.end());
        var spec = new StreamSpec.Playback(terminalId, req.channel(), orZero(req.mediaType()), orZero(req.streamType()),
                orZero(req.storageType()), orZero(req.playMode()), orZero(req.speed()), req.start(), req.end());
        return open(spec, PlayTokenService.Scope.PLAY);
    }

    public void control(String streamId, VideoDtos.PlaybackControlRequest req) {
        StreamId id = StreamId.parse(streamId);
        if (id.kind() != StreamId.Kind.PLAYBACK) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.video.playbackOnly", streamId);
        }
        guard.checkTerminal(id.terminalId());
        streams.find(id).orElseThrow(() -> new BizException(MediaError.STREAM_NOT_FOUND));
        var command = new DeviceCommand.ControlPlayback(id.channel(), req.action().code(), orZero(req.speed()),
                signaling.terminalTime(req.seekTime()));
        await(signaling.send(id.terminalId(), command), Messages.get("media.video.playbackControl"));
        if (req.action() == VideoDtos.PlaybackAction.STOP) {
            // 终端已经确认结束，不用再发 0x9202
            streams.close(id, CloseReason.PLAYBACK_FINISHED);
            return;
        }
        PlaybackPace pace = switch (req.action()) {
            case PAUSE -> PlaybackPace.PAUSED;
            case SEEK -> PlaybackPace.SEEKING;
            case FAST_FORWARD, REWIND, KEYFRAME -> PlaybackPace.UNPACED;
            default -> PlaybackPace.NORMAL;
        };
        streams.find(id).flatMap(StreamSession::publisher).ifPresent(p -> p.pace(pace));
    }

    // ======================= 云台 =======================

    /**
     * 1078 云台控制：任意逻辑通道都能发（DVR 把 LAN 口的云台机映射到 5、6 号这类跳号的通道也一样），等终端的通用应答。
     * 不写指令记录：按住方向键会连续发，记下来没有意义。
     */
    public void ptz(VideoDtos.PtzRequest req) {
        String terminalId = resolveTerminal(req.terminalId(), req.vehicleId());
        int speed = req.speed() == null ? 128 : req.speed();
        var command = new DeviceCommand.ControlPtz(req.channel(), req.action(), speed);
        await(signaling.send(terminalId, command), Messages.get("media.video.ptz"));
    }

    // ======================= 状态 =======================

    public List<StreamStatus> streams() {
        // 用不抛异常的版本过滤：实现方可以给它更便宜的判断，也不会为每路看不到的流构造一次异常
        return streams.sessions().stream()
                .filter(s -> guard.canAccessTerminal(s.id().terminalId()))
                .sorted(Comparator.comparing(StreamSession::createdAt))
                .map(this::status)
                .toList();
    }

    private StreamStatus status(StreamSession s) {
        StreamId id = s.id();
        return new StreamStatus(id.toString(), id.terminalId(), id.channel(), id.kind().code(), s.spec().purpose(),
                s.phase().label(), s.publishing(), s.viewers(), s.listeners(), blankToNull(s.media().payload()),
                blankToNull(s.media().audioPayload()), Math.round(s.bitrate() / 1000), Math.round(s.frameRate() * 10) / 10.0,
                s.media().frames(), s.createdAt(), s.publisher().map(p -> p.remoteAddress()).orElse(null),
                relay.flatMap(r -> r.status(id)).orElse(null));
    }

    // ======================= 内部 =======================

    private PlayView open(StreamSpec spec, PlayTokenService.Scope scope) {
        StreamManager.Opened opened = streams.open(spec);
        StreamSession s = opened.session();
        boolean streaming = s.publishing();
        await(s.started(), spec.purpose(), signaling.target(spec));
        StreamId id = s.id();
        var token = tokens.issue(id, scope);
        boolean talk = scope == PlayTokenService.Scope.TALK;
        boolean audio = hasAudio(s.spec());
        String url = talk ? urls.talk(id, token.token()) : urls.flv(id, token.token());
        String wsUrl = talk ? null : urls.wsFlv(id, token.token());
        String audioUrl = !talk && audio ? urls.audio(id, token.token()) : null;
        var media = new MediaInfo(blankToNull(s.media().payload()), blankToNull(s.media().audioPayload()),
                streamTypeOf(s.spec()), audio);
        log.info("{} {}：{}（{}）", guard.currentUser().map(u -> u.username()).orElse("-"),
                opened.created() ? "打开" : "加入", id, spec.purpose());
        return new PlayView(id.toString(), id.terminalId(), id.channel(), spec.purpose(), url, wsUrl, audioUrl,
                token.token(), token.expiresAt(), streaming, media,
                talk ? null : relay.map(r -> r.urls(id)).filter(u -> u.flv() != null || u.hls() != null || u.webrtc() != null)
                        .orElse(null));
    }

    private CommandReply await(CompletableFuture<CommandReply> future, String what) {
        return await(future, what, null);
    }

    /**
     * 等终端应答，把各种失败统一成 BizException。
     *
     * @param target 开流时下发的推流地址，终端拒绝时提示一下（连不上推流地址的终端也回「失败」）；不是开流传 null
     */
    private CommandReply await(CompletableFuture<CommandReply> future, String what, String target) {
        Duration wait = signaling.timeout().plusSeconds(2);
        CommandReply reply;
        try {
            reply = future.get(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | CompletionException e) {
            throw unwrap(e.getCause(), what);
        } catch (TimeoutException e) {
            throw BizException.i18n(CommonError.COMMAND_TIMEOUT, "media.video.noReply", what, String.valueOf(wait.toSeconds()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BizException.i18n(CommonError.UNAVAILABLE, "media.video.interrupted", what);
        }
        if (!reply.success()) {
            throw reply.status() == CommandReply.Status.UNSUPPORTED
                    ? BizException.i18n(CommonError.COMMAND_UNSUPPORTED, "media.video.unsupported", what)
                    : target != null
                    ? BizException.i18n(CommonError.COMMAND_REJECTED, "media.video.startRejected", what, reply.status(), target)
                    : BizException.i18n(CommonError.COMMAND_REJECTED, "media.video.rejected", what, reply.status());
        }
        return reply;
    }

    private static BizException unwrap(Throwable e, String what) {
        Throwable t = e;
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t instanceof BizException b ? b
                : new BizException(CommonError.UNAVAILABLE, Messages.get("media.video.failed", what, t.getMessage()), t);
    }

    private String resolveTerminal(String terminalId, Long vehicleId) {
        if (vehicleId != null) {
            guard.checkVehicle(vehicleId);
            return directory.findByVehicle(vehicleId).map(DeviceRef::terminalId)
                    .orElseThrow(() -> new BizException(MediaError.NO_TERMINAL));
        }
        if (terminalId == null || terminalId.isBlank()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.video.terminalRequired");
        }
        String tid = terminalId.strip();
        guard.checkTerminal(tid);
        return tid;
    }

    private static void checkRange(Instant start, Instant end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.video.endBeforeStart");
        }
    }

    private static boolean hasAudio(StreamSpec spec) {
        return switch (spec) {
            case StreamSpec.Live l -> l.audio();
            case StreamSpec.Talk t -> true;
            case StreamSpec.Playback p -> p.mediaType() != 2;
        };
    }

    private static String streamTypeOf(StreamSpec spec) {
        return switch (spec) {
            case StreamSpec.Live l -> l.streamType().name();
            case StreamSpec.Talk t -> null;
            case StreamSpec.Playback p -> switch (p.streamType()) {
                case 1 -> StreamType.MAIN.name();
                case 2 -> StreamType.SUB.name();
                default -> null;
            };
        };
    }

    private static int orZero(Integer v) {
        return v == null ? 0 : v;
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
