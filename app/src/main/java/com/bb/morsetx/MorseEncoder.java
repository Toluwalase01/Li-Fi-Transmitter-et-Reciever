package com.bb.morsetx;

import java.util.HashMap;
import java.util.Map;

/**
 * Converts text to Morse code sequences.
 * Each character becomes a list of ON/OFF durations in milliseconds,
 * ready to feed directly to the torch controller.
 */
public class MorseEncoder {

    // ── Timing ────────────────────────────────────────────────
    // All derived from UNIT_MS (dot duration).
    // Must match UNIT_MS in the Arduino sketch.
    private int unitMs;

    public MorseEncoder(int unitMs) {
        this.unitMs = unitMs;
    }

    public void setUnitMs(int unitMs) {
        this.unitMs = unitMs;
    }

    public int getUnitMs()       { return unitMs; }
    public int getDashMs()       { return unitMs * 3; }
    public int getSymbolGapMs()  { return unitMs; }         // gap between . and - within a letter
    public int getLetterGapMs()  { return unitMs * 3; }     // gap between letters
    public int getWordGapMs()    { return unitMs * 7; }     // gap between words (includes letter gap already used)

    // ── Morse table ───────────────────────────────────────────
    private static final Map<Character, String> TABLE = new HashMap<>();
    static {
        TABLE.put('A', ".-");    TABLE.put('B', "-...");  TABLE.put('C', "-.-.");
        TABLE.put('D', "-..");   TABLE.put('E', ".");     TABLE.put('F', "..-.");
        TABLE.put('G', "--.");   TABLE.put('H', "....");  TABLE.put('I', "..");
        TABLE.put('J', ".---");  TABLE.put('K', "-.-");   TABLE.put('L', ".-..");
        TABLE.put('M', "--");    TABLE.put('N', "-.");    TABLE.put('O', "---");
        TABLE.put('P', ".--.");  TABLE.put('Q', "--.-");  TABLE.put('R', ".-.");
        TABLE.put('S', "...");   TABLE.put('T', "-");     TABLE.put('U', "..-");
        TABLE.put('V', "...-");  TABLE.put('W', ".--");   TABLE.put('X', "-..-");
        TABLE.put('Y', "-.--");  TABLE.put('Z', "--..");
        TABLE.put('0', "-----"); TABLE.put('1', ".----"); TABLE.put('2', "..---");
        TABLE.put('3', "...--"); TABLE.put('4', "....-"); TABLE.put('5', ".....");
        TABLE.put('6', "-...."); TABLE.put('7', "--..."); TABLE.put('8', "---..");
        TABLE.put('9', "----.");
    }

    /** Returns the Morse code string for a character (e.g. ".-" for A), or null */
    public static String getMorse(char c) {
        return TABLE.get(Character.toUpperCase(c));
    }

    /** Returns a human-readable Morse preview for the full input string */
    public static String getPreview(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toUpperCase().toCharArray()) {
            if (c == ' ') {
                sb.append(" / ");
            } else {
                String m = TABLE.get(c);
                if (m != null) {
                    if (sb.length() > 0 && sb.charAt(sb.length()-1) != ' ') sb.append(' ');
                    sb.append(m);
                }
            }
        }
        return sb.length() > 0 ? sb.toString() : "—";
    }

    /**
     * Converts the full message into a flat sequence of TorchPulse objects.
     * Each pulse is either ON (torch firing) or OFF (gap), with a duration.
     * The transmitter just runs through this list in order.
     */
    public java.util.List<TorchPulse> encode(String text) {
        java.util.List<TorchPulse> pulses = new java.util.ArrayList<>();
        String upper = text.toUpperCase();
        String[] words = upper.split(" ");

        for (int wi = 0; wi < words.length; wi++) {
            String word = words[wi];
            if (word.isEmpty()) continue;

            for (int ci = 0; ci < word.length(); ci++) {
                char ch = word.charAt(ci);
                String morse = TABLE.get(ch);
                if (morse == null) continue;

                // Add char metadata pulse (zero duration, for UI tracking)
                pulses.add(new TorchPulse(TorchPulse.Type.CHAR_START, 0, ch, morse));

                for (int si = 0; si < morse.length(); si++) {
                    char sym = morse.charAt(si);
                    if (sym == '.') {
                        pulses.add(new TorchPulse(TorchPulse.Type.ON, unitMs, ch, morse));
                    } else {
                        pulses.add(new TorchPulse(TorchPulse.Type.ON, getDashMs(), ch, morse));
                    }
                    // Symbol gap (between dots/dashes within a letter)
                    if (si < morse.length() - 1) {
                        pulses.add(new TorchPulse(TorchPulse.Type.OFF, getSymbolGapMs(), ch, morse));
                    }
                }

                // Letter gap or word gap after last char
                if (ci < word.length() - 1) {
                    pulses.add(new TorchPulse(TorchPulse.Type.OFF, getLetterGapMs(), ch, morse));
                }
            }

            // Word gap between words (7× unit; letter gap 3× is already "used" by the
            // last character's pause, so we add the delta = 4× here to make total = 7×)
            if (wi < words.length - 1) {
                pulses.add(new TorchPulse(TorchPulse.Type.OFF, getWordGapMs(), ' ', " "));
            }
        }

        return pulses;
    }
}
