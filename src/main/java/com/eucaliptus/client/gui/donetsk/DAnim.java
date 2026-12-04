package com.eucaliptus.client.gui.donetsk;

public final class DAnim {
    public enum Dir { FORWARDS, BACKWARDS }

    private float value;
    private float target;
    private final float speed;

    public DAnim(float value, float speed) {
        this.value = value;
        this.target = value;
        this.speed = speed;
    }

    public DAnim() {
        this(0f, 0.12f);
    }

    public void go(float target) {
        this.target = target;
    }

    public void w(Dir dir) {
        go(dir == Dir.FORWARDS ? 1f : 0f);
    }

    public boolean v(Dir dir) {
        float wanted = dir == Dir.FORWARDS ? 1f : 0f;
        return Math.abs(value - wanted) < 0.005f;
    }

    public void t() {
        value += (target - value) * speed;
        if (Math.abs(target - value) < 0.001f) {
            value = target;
        }
    }

    public float z() {
        return value;
    }

    public float smooth(float delta) {
        return value + (target - value) * Math.min(1f, delta * 60f) * speed;
    }

    public static float lerp(float cur, float target, float speed) {
        return cur + (target - cur) * speed;
    }
}