package io.github.xiaowuiot.vehicle.ai.setting;

import io.github.xiaowuiot.vehicle.ai.model.ChatProtocol;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.util.List;

/**
 * 后台「新增模型」时给的填写示例。只是示例，平台不内置任何默认模型名：模型更新很快，写死的名字很快就过时。
 * 供应商名称和说明按当前语言取（{@link #all()}）。
 *
 * @param baseUrl 接口地址示例
 * @param models  模型名示例
 * @param vision  示例里有支持看图的模型
 */
public record ModelExamples(String provider, ChatProtocol protocol, String baseUrl, List<String> models, boolean vision,
                            String note) {

    /** 示例的键：供应商名和说明在资源文件里是 {@code ai.example.provider.<键>}、{@code ai.example.note.<键>}。 */
    private record Entry(String key, ModelExamples example) {
    }

    private static final List<Entry> ENTRIES = List.of(
            new Entry("claude", new ModelExamples("Claude (Anthropic)", ChatProtocol.ANTHROPIC, "https://api.anthropic.com",
                    List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), true, "claude")),
            new Entry("qwen", new ModelExamples("qwen", ChatProtocol.OPENAI,
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", List.of("qwen3.8-flash", "qwen3.7-plus", "qwen4-max"), true, "qwen")),
            new Entry("deepseek", new ModelExamples("DeepSeek", ChatProtocol.OPENAI, "https://api.deepseek.com/v1",
                    List.of("deepseek-chat"), false, "deepseek")),
            new Entry("zhipu", new ModelExamples("zhipu", ChatProtocol.OPENAI, "https://open.bigmodel.cn/api/paas/v4",
                    List.of("glm-4-plus", "glm-4v-plus"), true, null)),
            new Entry("kimi", new ModelExamples("kimi", ChatProtocol.OPENAI, "https://api.moonshot.cn/v1",
                    List.of("moonshot-v1-32k"), false, null)),
            new Entry("ollama", new ModelExamples("ollama", ChatProtocol.OPENAI, "http://127.0.0.1:11434/v1",
                    List.of("qwen2.5:7b", "qwen2.5vl:7b"), true, "ollama")),
            new Entry("vllm", new ModelExamples("vllm", ChatProtocol.OPENAI, "http://127.0.0.1:8000/v1",
                    List.of("Qwen2.5-7B-Instruct"), false, "vllm")));

    /** 当前语言的示例列表。 */
    public static List<ModelExamples> all() {
        return ENTRIES.stream().map(e -> {
            ModelExamples x = e.example();
            return new ModelExamples(Messages.getOrDefault("ai.example.provider." + e.key(), x.provider()), x.protocol(),
                    x.baseUrl(), x.models(), x.vision(),
                    x.note() == null ? null : Messages.get("ai.example.note." + e.key()));
        }).toList();
    }
}
