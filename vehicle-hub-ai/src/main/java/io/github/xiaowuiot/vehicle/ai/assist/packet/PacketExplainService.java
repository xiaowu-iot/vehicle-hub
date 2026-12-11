package io.github.xiaowuiot.vehicle.ai.assist.packet;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.codec.inspect.Field;
import io.github.xiaowuiot.protocol.codec.inspect.Frame;
import io.github.xiaowuiot.protocol.codec.inspect.ProtocolInspector;
import io.github.xiaowuiot.protocol.codec.inspect.ProtocolInspectors;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 报文解读：先用协议库的 {@link ProtocolInspector} 切帧、校验、拆出字段树（确定的事实），
 * 再把字段树交给模型解释含义、指出可疑字段。字段值都由协议库解析，模型不碰原始字节。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class PacketExplainService {

    static final int MAX_BYTES = 16 * 1024;
    static final int MAX_TREE_CHARS = 12_000;
    private static final String SYSTEM = """
            你是车载终端协议专家，熟悉 JT/T 808（2011 / 2013 / 2019）、JT/T 1078、JT/T 809、GB/T 32960、HJ 1239、HJ 1322，
            以及苏标、粤标等主动安全地方扩展。下面是协议库已经解析出的字段树（字段名 = 值 [十六进制]，「!」后是解析器发现的问题）。
            请：1）逐帧说明这是什么消息、关键字段的业务含义；2）指出可疑之处（版本标志、长度、校验、取值超范围、方言识别、
            终端号格式等），解释可能原因；3）给出排查建议。
            只依据字段树里的内容，字段树没有的值不要编造。分条列出，不超过 600 字。
            """;

    private final ProtocolInspectors inspectors;
    private final ModelGateway gateway;

    public record FieldView(String name, int offset, int length, String hex, String value, String problem,
                            List<FieldView> children) {
    }

    public record FrameView(String messageId, String messageName, String direction, String hex, List<String> problems,
                            List<String> notes, List<FieldView> fields) {
    }

    public record Candidate(String id, String name, int score) {
    }

    public record ProtocolInfo(String id, String name, String standard, String description) {
    }

    /**
     * @param explanation 模型的解释；没配模型或没要求时为空
     * @param modelError  模型调用失败的原因（字段树照常返回）
     */
    public record Explanation(String protocol, String protocolName, List<Candidate> candidates, List<FrameView> frames,
                              String explanation, String modelError) {
    }

    public List<ProtocolInfo> protocols() {
        return inspectors.all().stream().map(p -> new ProtocolInfo(p.id(), p.name(), p.standard(), p.description())).toList();
    }

    /**
     * @param protocol 指定协议（jt808 / jt1078 / jt809 / gb32960 / hj1239 / hj1322），空表示自动识别
     */
    public Explanation explain(String hex, String protocol, boolean withModel) {
        byte[] data;
        try {
            data = ProtocolInspectors.parseHex(hex);
        } catch (IllegalArgumentException e) {
            throw new BizException(AiError.PACKET_INVALID, e.getMessage());
        }
        if (data.length == 0) {
            throw BizException.i18n(AiError.PACKET_INVALID, "ai.packet.pasteHex");
        }
        if (data.length > MAX_BYTES) {
            throw BizException.i18n(AiError.PACKET_INVALID, "ai.packet.tooLong", String.valueOf(MAX_BYTES));
        }
        List<Candidate> candidates = inspectors.detect(data).stream()
                .map(c -> new Candidate(c.getId(), c.getName(), c.getScore())).toList();
        String id = protocol != null && !protocol.isBlank() ? protocol.strip()
                : candidates.stream().findFirst().map(Candidate::id)
                .orElseThrow(() -> BizException.i18n(AiError.PROTOCOL_UNKNOWN, "ai.packet.unknownProtocol"));
        ProtocolInspector inspector;
        try {
            inspector = inspectors.get(id);
        } catch (IllegalArgumentException e) {
            throw BizException.i18n(AiError.PROTOCOL_UNKNOWN, "ai.packet.unsupportedProtocol", String.valueOf(id));
        }
        List<Frame> frames;
        try {
            frames = inspector.inspect(data);
        } catch (RuntimeException e) {
            throw BizException.i18n(AiError.PACKET_INVALID, "ai.packet.parseFailed", String.valueOf(e.getMessage()));
        }
        List<FrameView> views = frames.stream().map(PacketExplainService::view).toList();
        String explanation = null;
        String modelError = null;
        if (withModel && !views.isEmpty() && gateway.available(ModelRole.CHAT)) {
            try {
                explanation = gateway.call(ChatRequest.simple(CallPurpose.EXPLAIN, SYSTEM,
                        "协议：" + inspector.name() + "（" + inspector.standard() + "）\n" + render(views), false), null).text().strip();
            } catch (BizException e) {
                modelError = e.getMessage();
            }
        }
        return new Explanation(inspector.id(), inspector.name(), candidates, views, explanation, modelError);
    }

    static FrameView view(Frame f) {
        return new FrameView(f.getMessageId(), f.getMessageName(), f.getDirection(), f.getHex(), List.copyOf(f.getProblems()),
                List.copyOf(f.getNotes()), f.getFields().stream().map(PacketExplainService::view).toList());
    }

    static FieldView view(Field f) {
        return new FieldView(f.getName(), f.getOffset(), f.getLength(), f.getHex(), f.getValue(), f.getProblem(),
                f.getChildren().stream().map(PacketExplainService::view).toList());
    }

    /** 字段树渲染成缩进文本给模型看，比 JSON 省 token，过长截断。 */
    static String render(List<FrameView> frames) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < frames.size() && sb.length() < MAX_TREE_CHARS; i++) {
            FrameView f = frames.get(i);
            sb.append("第 ").append(i + 1).append(" 帧：").append(f.messageId()).append(' ').append(nz(f.messageName()))
                    .append(f.direction() == null ? "" : "（" + f.direction() + "）").append('\n');
            f.problems().forEach(p -> sb.append("  ! ").append(p).append('\n'));
            f.notes().forEach(n -> sb.append("  * ").append(n).append('\n'));
            for (FieldView field : f.fields()) {
                field(sb, field, 1);
            }
        }
        return sb.length() > MAX_TREE_CHARS ? sb.substring(0, MAX_TREE_CHARS) + "\n…（字段树过长已截断）" : sb.toString();
    }

    private static void field(StringBuilder sb, FieldView f, int depth) {
        if (sb.length() > MAX_TREE_CHARS) {
            return;
        }
        sb.append("  ".repeat(depth)).append(f.name()).append(" = ").append(nz(f.value()));
        if (f.hex() != null && !f.hex().isEmpty() && f.hex().length() <= 64) {
            sb.append(" [").append(f.hex()).append(']');
        }
        if (f.problem() != null) {
            sb.append(" ! ").append(f.problem());
        }
        sb.append('\n');
        for (FieldView c : f.children()) {
            field(sb, c, depth + 1);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
