package io.github.xiaowuiot.vehicle.ai.model;

/**
 * 模型档案的用途：对话（含工具调用）和看图分开选，便宜的文字模型 + 带视觉的模型可以混用。
 */
public enum ModelRole {
    CHAT,
    VISION
}
