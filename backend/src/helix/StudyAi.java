package helix;

/** Implemented by the server-side AI teammate. All inputs are prefiltered by the core. */
public interface StudyAi {
    record DraftCard(String front, String back) {}
    record DraftQuestion(String type, int level, String prompt, String[] options, int answerIndex) {}
    record Material(DraftCard[] cards, DraftQuestion[] questions) {}

    default String readMedia(String mime, byte[] bytes) { return ""; }
    Material generate(String topic, String text);
    default DraftCard[] deck(String topic, String material, String previous) {
        return generate(topic,material).cards();
    }
    String plan(String course, String topicSummaries);
    default String weekly(String sessions) { return plan("Weekly study plan",sessions); }
    String chat(String context, String message);
    default String feedback(String javaSummary) { return ""; }
}
