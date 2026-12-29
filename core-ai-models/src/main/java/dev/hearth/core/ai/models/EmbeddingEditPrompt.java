package dev.hearth.core.ai.models;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Embed explicit rates the same way on either side of the comparison. Shared wording such as
 * "play the clip at" can otherwise outweigh the difference between speeding up and slowing down.
 * Never derive an edit or an executable rate from text.
 */
public final class EmbeddingEditPrompt {
    private static final Pattern RATE = Pattern.compile(
        "(?<![\\w.])(?:(quarter|half|double|normal|original)(?:[ -]of (?:the )?normal)?[ -]speed"
        + "|(25|50|75|100|125|150|200|400)%\\s*speed"
        + "|(0\\.25|0\\.5|0\\.75|1|1\\.25|1\\.5|2|4)[x×](?:[ -]speed)?)(?!\\w)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern EXCLUDE = Pattern.compile(
        "\\b(?:never|not|no|without|avoid|except|instead|rather|don['’]t|ramp|ramps)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern PLAYBACK = Pattern.compile(
        "\\b(?:play|playback|faster|slower|speed)\\b", Pattern.CASE_INSENSITIVE);

    private EmbeddingEditPrompt() {}

    static int speedPercent(String text) {
        Matcher found = RATE.matcher(text);
        int rate = 0;
        while (found.find()) {
            int next;
            if (found.group(1) != null) {
                next = switch (found.group(1).toLowerCase(java.util.Locale.ROOT)) {
                    case "quarter" -> 25;
                    case "half" -> 50;
                    case "double" -> 200;
                    default -> 100;
                };
            } else if (found.group(2) != null) {
                next = Integer.parseInt(found.group(2));
            } else {
                if (!PLAYBACK.matcher(text).find()) return 0;  // "2x zoom" is not a speed.
                next = (int) Math.round(100 * Double.parseDouble(found.group(3)));
            }
            if (rate != 0 && rate != next) return 0;
            rate = next;
        }
        return rate == 0 || EXCLUDE.matcher(text).find() ? 0 : rate;
    }

    public static String classification(String input) {
        String text = input.trim();
        int rate = speedPercent(text);
        String direction = rate < 100 ? "Slow motion" : rate == 100 ? "Normal playback" : "Fast forward";
        String hint = rate == 0 ? "" : direction + ", " + rate + "% speed. ";
        return "task: classification | query: " + hint + text;
    }
}
