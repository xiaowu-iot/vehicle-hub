package io.github.xiaowuiot.vehicle.platform.realtime;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code /ws/realtime}。客户端消息：
 * <pre>
 * {"type":"subscribe","vehicleIds":["123"],"terminalIds":[],"events":["location","safety.alarm"],"coord":"GCJ02"}
 * {"type":"ping"}
 * </pre>
 * 不发 subscribe 时默认订阅可见范围内全部车辆的位置、上下线和报警。
 */
@Slf4j
@RequiredArgsConstructor
public class RealtimeWebSocketHandler extends TextWebSocketHandler {

    static final String VIEWER = "vh.viewer";
    private static final int MAX_CLIENT_MESSAGE = 64 * 1024;

    private final RealtimeHub hub;
    private final JsonMapper json;

    record ClientMessage(String type, List<String> vehicleIds, List<String> terminalIds, List<String> events,
                         CoordinateSystem coord) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MAX_CLIENT_MESSAGE);
        RealtimeClient.Viewer viewer = (RealtimeClient.Viewer) session.getAttributes().get(VIEWER);
        hub.register(session.getId(), viewer, new RealtimeClient.Sink() {
            @Override
            public void send(String text) throws IOException {
                session.sendMessage(new TextMessage(text));
            }

            @Override
            public void close(String reason) {
                try {
                    if (session.isOpen()) {
                        session.close(CloseStatus.NORMAL.withReason(reason));
                    }
                } catch (IOException ignored) {
                    // 连接已断
                }
            }
        });
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        RealtimeClient client = hub.client(session.getId()).orElse(null);
        if (client == null) {
            return;
        }
        ClientMessage msg;
        try {
            msg = json.readValue(message.getPayload(), ClientMessage.class);
        } catch (JacksonException e) {
            client.offer(error(Messages.get("platform.realtime.badMessage")));
            return;
        }
        switch (msg.type() == null ? "" : msg.type()) {
            case "ping" -> client.offer("{\"type\":\"pong\"}");
            case "subscribe" -> {
                try {
                    client.filter(new RealtimeClient.Filter(ids(msg.vehicleIds()),
                            msg.terminalIds() == null ? Set.of() : Set.copyOf(msg.terminalIds()), events(msg.events()),
                            msg.coord()));
                    client.offer(json.writeValueAsString(Map.of("type", "subscribed", "data", client.filter())));
                } catch (IllegalArgumentException e) {
                    client.offer(error(e.getMessage()));
                }
            }
            default -> client.offer(error(Messages.get("platform.realtime.unknownType", msg.type())));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        hub.unregister(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WebSocket 传输错误 {}：{}", session.getId(), exception.toString());
        hub.unregister(session.getId());
    }

    private String error(String message) {
        return json.writeValueAsString(Map.of("type", "error", "data", message));
    }

    private static Set<Long> ids(List<String> values) {
        if (values == null) {
            return Set.of();
        }
        try {
            return values.stream().map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(Messages.get("platform.realtime.badVehicleId"));
        }
    }

    private static Set<EventType> events(List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return Set.of();
        }
        Set<EventType> set = EnumSet.noneOf(EventType.class);
        for (String code : codes) {
            EventType t = EventType.ofCode(code);
            if (!RealtimeHub.TYPES.contains(t)) {
                throw new IllegalArgumentException(Messages.get("platform.realtime.unsupportedEvent", code));
            }
            set.add(t);
        }
        return set;
    }
}
