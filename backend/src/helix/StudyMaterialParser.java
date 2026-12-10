package helix;

import java.util.Locale;

/**
 * Turns the provider's line protocol into draft records:
 * <pre>
 * CARD|front|back
 * MC|level|prompt|A|B|C|D|letter
 * TF|level|statement|true_or_false
 * </pre>
 * Malformed or duplicate lines are skipped. A reply without enough usable records
 * is rejected as a whole, so the core never replaces working data with a thin set.
 */
final class StudyMaterialParser {
    static final int MIN_CARDS = 8;
    static final int MAX_CARDS = 15;
    static final int MIN_PER_LEVEL = 5;
    static final int MAX_PER_LEVEL = 10;
    static final int MAX_LINES = 400;
    static final int MAX_FIELD = 1000;
    static final int MAX_OPTION = 300;

    private StudyMaterialParser() {}

    static StudyAi.Material parse(String reply) {
        return parse(reply,true,true);
    }

    static StudyAi.Material parse(String reply,boolean needCards,boolean needBalancedQuestions) {
        int limit=needBalancedQuestions?MAX_PER_LEVEL:25;
        int bands=needBalancedQuestions?3:5;
        if (reply == null || reply.isBlank()) throw new AIServiceException("AI returned no study material.");
        StudyAi.DraftCard[] cards = new StudyAi.DraftCard[MAX_CARDS];
        String[] cardKeys = new String[MAX_CARDS];
        int cardCount = 0;
        StudyAi.DraftQuestion[] questions = new StudyAi.DraftQuestion[limit * bands];
        String[] questionKeys = new String[limit * bands];
        int questionCount = 0;
        int[] perLevel = new int[bands];

        String[] lines = reply.split("\\R", MAX_LINES + 1);
        int usable = Math.min(lines.length, MAX_LINES);
        for (int n = 0; n < usable; n++) {
            String line = clean(lines[n]);
            if (line.isEmpty()) continue;
            String[] f = line.split("\\|", -1);
            for (int i = 0; i < f.length; i++) f[i] = f[i].strip();
            switch (f[0].toUpperCase(Locale.ROOT)) {
                case "CARD" -> {
                    if (cardCount == MAX_CARDS || f.length != 3) continue;
                    if (!field(f[1], MAX_FIELD) || !field(f[2], MAX_FIELD)) continue;
                    String key = key(f[1]);
                    if (contains(cardKeys, cardCount, key)) continue;
                    cardKeys[cardCount] = key;
                    cards[cardCount++] = new StudyAi.DraftCard(f[1], f[2]);
                }
                case "MC" -> {
                    if (f.length != 8) continue;
                    int level = level(f[1]);
                    int answer = letter(f[7]);
                    if (level == 0 || level>bands || answer < 0 || perLevel[level - 1] == limit) continue;
                    if (!field(f[2], MAX_FIELD)) continue;
                    String[] options = { f[3], f[4], f[5], f[6] };
                    if (!distinctOptions(options)) continue;
                    String key = key(f[2]);
                    if (contains(questionKeys, questionCount, key)) continue;
                    questionKeys[questionCount] = key;
                    questions[questionCount++] = new StudyAi.DraftQuestion("MC", level, f[2], options, answer);
                    perLevel[level - 1]++;
                }
                case "TF" -> {
                    if (f.length != 4) continue;
                    int level = level(f[1]);
                    int answer = truth(f[3]);
                    if (level == 0 || level>bands || answer < 0 || perLevel[level - 1] == limit) continue;
                    if (!field(f[2], MAX_FIELD)) continue;
                    String key = key(f[2]);
                    if (contains(questionKeys, questionCount, key)) continue;
                    questionKeys[questionCount] = key;
                    questions[questionCount++] = new StudyAi.DraftQuestion("TF", level, f[2], null, answer);
                    perLevel[level - 1]++;
                }
                default -> { /* commentary or an unknown record: ignore */ }
            }
        }

        if (needCards && cardCount < MIN_CARDS) throw new AIServiceException("AI returned too few usable flashcards.");
        for (int i = 0; needBalancedQuestions && i < 3; i++) {
            if (perLevel[i] < MIN_PER_LEVEL) {
                throw new AIServiceException("AI returned too few usable questions at difficulty " + (i + 1) + ".");
            }
        }
        StudyAi.DraftCard[] cardResult = new StudyAi.DraftCard[cardCount];
        System.arraycopy(cards, 0, cardResult, 0, cardCount);
        StudyAi.DraftQuestion[] questionResult = new StudyAi.DraftQuestion[questionCount];
        System.arraycopy(questions, 0, questionResult, 0, questionCount);
        return new StudyAi.Material(cardResult, questionResult);
    }

    /** Removes Markdown decoration a model may add despite the instructions. */
    private static String clean(String raw) {
        String line = raw.strip();
        if (line.startsWith("```")) return "";
        while (line.startsWith("-") || line.startsWith("*") || line.startsWith("•")) line = line.substring(1).strip();
        int digits = 0;
        while (digits < line.length() && Character.isDigit(line.charAt(digits))) digits++;
        if (digits > 0 && digits < line.length() && (line.charAt(digits) == '.' || line.charAt(digits) == ')')) {
            line = line.substring(digits + 1).strip();
        }
        if (line.startsWith("`") && line.endsWith("`") && line.length() > 1) line = line.substring(1, line.length() - 1).strip();
        return line;
    }

    private static boolean field(String value, int limit) {
        return !value.isEmpty() && value.length() <= limit && value.chars().noneMatch(Character::isISOControl);
    }

    private static boolean distinctOptions(String[] options) {
        for (int i = 0; i < options.length; i++) {
            if (!field(options[i], MAX_OPTION)) return false;
            for (int j = 0; j < i; j++) {
                if (key(options[i]).equals(key(options[j]))) return false;
            }
        }
        return true;
    }

    private static int level(String value) {
        return switch (value) {
            case "1" -> 1;
            case "2" -> 2;
            case "3" -> 3;
            case "4" -> 4;
            case "5" -> 5;
            default -> 0;
        };
    }

    private static int letter(String value) {
        String v = value.toUpperCase(Locale.ROOT);
        if (v.length() != 1) return -1;
        int index = v.charAt(0) - 'A';
        return index >= 0 && index <= 3 ? index : -1;
    }

    /** TrueFalseQuestion options are {"True", "False"}, so true maps to 0 and false to 1. */
    private static int truth(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true" -> 0;
            case "false" -> 1;
            default -> -1;
        };
    }

    private static String key(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceAll("[?.!]+$", "");
    }

    private static boolean contains(String[] keys, int count, String key) {
        for (int i = 0; i < count; i++) {
            if (keys[i].equals(key)) return true;
        }
        return false;
    }
}
