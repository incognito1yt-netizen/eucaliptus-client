package com.eucaliptus.client.module.setting;

/**
 * A horizontal direction (0-360 degrees) picked with a circular widget.
 *
 * <p>The value is measured clockwise from "away from you" (the direction the
 * attacker faces), so 0 = the victim flies straight ahead, 90 = to your right,
 * 180 = into you and 270 = to your left. The regular numeric fallback in the
 * other menus still reads and writes it as a normal slider.</p>
 */
public class DirectionSetting extends Setting<Double> {

    public DirectionSetting(String name) {
        super(name, 180.0, 0.0, 360.0);
    }

    @Override
    public DirectionSetting describe(String text) {
        super.describe(text);
        return this;
    }

    public float getDegrees() {
        return getValue().floatValue();
    }

    public void setDegrees(double degrees) {
        setValue(((degrees % 360.0) + 360.0) % 360.0);
    }
}
