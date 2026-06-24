package com.bb.morsetx;

/** A single timed torch event: ON for N ms, or OFF for N ms. */
public class TorchPulse {
    public enum Type { ON, OFF, CHAR_START }

    public final Type type;
    public final int durationMs;
    public final char sourceChar;    // which letter this belongs to (for UI)
    public final String sourceMorse; // morse string for that letter (for UI)

    public TorchPulse(Type type, int durationMs, char sourceChar, String sourceMorse) {
        this.type = type;
        this.durationMs = durationMs;
        this.sourceChar = sourceChar;
        this.sourceMorse = sourceMorse;
    }
}
