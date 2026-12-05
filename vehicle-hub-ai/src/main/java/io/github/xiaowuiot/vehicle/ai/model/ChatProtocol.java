package io.github.xiaowuiot.vehicle.ai.model;

/**
 * 模型接口协议。两种就能覆盖绝大多数模型：
 * <ul>
 *   <li>{@link #OPENAI}：OpenAI Chat Completions 兼容接口——国内各家（通义、DeepSeek、智谱、Kimi……）、本地 Ollama / vLLM</li>
 *   <li>{@link #ANTHROPIC}：Anthropic Messages API（Claude）</li>
 * </ul>
 */
public enum ChatProtocol {
    OPENAI,
    ANTHROPIC
}
