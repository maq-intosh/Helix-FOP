package helix;

/** Implemented by the server-side AI teammate. All inputs are prefiltered by the core. */
public interface StudyAi {
    record DraftCard(String front, String back) {}
    record DraftQuestion(String type, int level, String prompt, String[] options, int answerIndex) {}
    record Material(DraftCard[] cards, DraftQuestion[] questions) {}

    Material generate(String topic, String text);
    String plan(String course, String topicSummaries);
    String chat(String context, String message);
    default String feedback(String javaSummary) { return ""; }
}
