package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import lombok.RequiredArgsConstructor;

/**
 * 消息级旁路：放在协议库的业务 Handler 之前，处理注册、鉴权这两条协议库接口里拿不到连接的消息。
 * <ul>
 *   <li>鉴权：业务 Handler 处理完 0x0102 之后，如果这条连接上出现了新会话，发上线事件——
 *       此时会话里已经写好了终端版本，事件里的会话信息完整，并且一定排在这条连接后续数据之前
 *       （协议库的会话监听器 {@code onOnline} 触发时版本还没写进去）；</li>
 *   <li>注册：把终端地址带给鉴权适配器（协议库的注册接口 {@code Jt808AuthService#register} 里没有连接）。</li>
 * </ul>
 */
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class Jt808MessageTap extends ChannelInboundHandlerAdapter {

    public static final String NAME = "vhMessageTap";

    private final SessionEventPublisher sessionEvents;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof Jt808Message m) || m.isFragment() || m.isMalformed()) {
            ctx.fireChannelRead(msg);
            return;
        }
        switch (m.getMsgId()) {
            case MessageId.REGISTER ->
                    Jt808AuthAdapter.withRemoteAddress(Values.address(RealAddress.of(ctx.channel())), () -> ctx.fireChannelRead(msg));
            case MessageId.AUTH -> {
                Session before = SessionManager.get(ctx.channel());
                ctx.fireChannelRead(msg);
                Session after = SessionManager.get(ctx.channel());
                if (after != null && after != before) {
                    sessionEvents.online(after);
                }
            }
            default -> ctx.fireChannelRead(msg);
        }
    }
}
