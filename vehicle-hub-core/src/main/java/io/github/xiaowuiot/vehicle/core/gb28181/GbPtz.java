package io.github.xiaowuiot.vehicle.core.gb28181;

import java.util.Objects;

/**
 * 云台控制动作。按下方向键时发动作，松开时发 {@link Action#STOP}。
 *
 * @param speed 速度 1~255（变倍按比例换算成 1~15）
 */
public record GbPtz(Action action, int speed) {

    public GbPtz {
        Objects.requireNonNull(action, "action");
        speed = Math.clamp(speed, 1, 255);
    }

    public enum Action {
        UP, DOWN, LEFT, RIGHT, UP_LEFT, UP_RIGHT, DOWN_LEFT, DOWN_RIGHT,
        ZOOM_IN, ZOOM_OUT, FOCUS_NEAR, FOCUS_FAR, IRIS_OPEN, IRIS_CLOSE,
        STOP
    }
}
