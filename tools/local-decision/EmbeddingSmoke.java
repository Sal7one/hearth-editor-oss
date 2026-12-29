import dev.hearth.core.ai.models.LiteRtEmbeddingSession;
import static dev.hearth.core.ai.models.EmbeddingEditPrompt.classification;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Runs the actual Android bridge against Google's pinned native JVM distribution. */
public final class EmbeddingSmoke {
  public static void main(String[] args) throws Exception {
    if (args.length != 3) throw new IllegalArgumentException("model cache image paths required");
    Files.createDirectories(Path.of(args[1]));
    Path imagePath = Path.of(args[2]);
    if (Files.isSymbolicLink(imagePath) || Files.size(imagePath) > 4 * 1024 * 1024) {
      throw new IllegalArgumentException("Supply one bounded local preview");
    }
    long load = System.nanoTime();
    try (LiteRtEmbeddingSession session = new LiteRtEmbeddingSession(
        args[0], args[1], LiteRtEmbeddingSession.MODE_CPU, 4)) {
      session.initialize();
      System.out.println("LOAD_MS " + (System.nanoTime() - load) / 1e6);
      String[] labels = {
        "Black and white; crop left half",
        "Keep colors; crop right half",
        "Keep unchanged; clarify unsupported request"
      };
      long start = System.nanoTime();
      float[] query = session.embed(
          "task: classification | query: Turn this photo black and white and crop the left half.", null);
      System.out.println("TEXT_MS " + (System.nanoTime() - start) / 1e6);
      checkTextChoices(session);
      double first = Double.NaN;
      for (String text : labels) {
        float[] vector = session.embed("task: classification | query: " + text, null);
        if (query.length != 768 || vector.length != 768) throw new IllegalStateException("wrong dimensions");
        double dot = 0, a = 0, b = 0;
        for (int i = 0; i < vector.length; i++) {
          if (!Float.isFinite(query[i]) || !Float.isFinite(vector[i])) throw new IllegalStateException("nonfinite vector");
          dot += (double) query[i] * vector[i];
          a += (double) query[i] * query[i];
          b += (double) vector[i] * vector[i];
        }
        if (a == 0 || b == 0) throw new IllegalStateException("zero vector");
        double similarity = dot / Math.sqrt(a * b);
        System.out.println("SCORE " + text + " " + similarity);
        if (Double.isNaN(first)) first = similarity;
        else if (similarity >= first) throw new AssertionError("Unexpected photo match");
      }
      start = System.nanoTime();
      float[] visual = session.embedImage(Files.readAllBytes(imagePath));
      double visualNorm = 0;
      for (float value : visual) visualNorm += (double) value * value;
      if (visual.length != 768 || !Double.isFinite(visualNorm) || visualNorm == 0)
        throw new AssertionError("Invalid image-only embedding");
      System.out.println("IMAGE_ONLY_MS " + (System.nanoTime() - start) / 1e6 + " DIM " + visual.length);
      start = System.nanoTime();
      float[] image = session.embed("task: classification | query: A red and blue picture", Files.readAllBytes(imagePath));
      if (image.length != 768) throw new IllegalStateException("wrong image dimensions");
      double norm = 0;
      for (float value : image) {
        if (!Float.isFinite(value)) throw new IllegalStateException("nonfinite image vector");
        norm += (double) value * value;
      }
      if (norm == 0) throw new IllegalStateException("zero image vector");
      System.out.println("VISION_MS " + (System.nanoTime() - start) / 1e6 + " DIM " + image.length + " NORM " + Math.sqrt(norm));
    }
  }

  // Exercise the same batch path as Android. An inverted or reordered result must fail the check.
  private static void checkTextChoices(LiteRtEmbeddingSession session) {
    List<String> edits = List.of(
        "Keep the current edit unchanged",
        "Slow the clip to half speed",
        "Mute the clip audio",
        "Play the clip at double speed");
    List<float[]> batch = session.embedBatch(edits.stream().map(s -> classification(s)).toList());
    if (batch.size() != edits.size()) throw new AssertionError("Batch size mismatch");
    String[] requests = {"Play this clip at half speed.", "Mute this clip.", "Play at double speed."};
    for (int test = 0; test < requests.length; test++) {
      float[] query = session.embed(classification(requests[test]), null);
      double best = -Double.MAX_VALUE;
      double runnerUp = -Double.MAX_VALUE;
      int selected = -1;
      for (int i = 0; i < batch.size(); i++) {
        float[] v = batch.get(i);
        if (query.length != 768 || v.length != 768) throw new AssertionError("Wrong text dimensions");
        double score = 0;
        for (int j = 0; j < query.length; j++) score += (double) query[j] * v[j];
        if (!Double.isFinite(score)) throw new AssertionError("Invalid batch vector");
        System.out.println("BATCH " + requests[test] + " " + edits.get(i) + " " + score);
        if (score > best) {
          runnerUp = best;
          best = score;
          selected = i;
        } else if (score > runnerUp) runnerUp = score;
      }
      if (best < 0.25 || best - runnerUp < 0.04 || selected != test + 1) throw new AssertionError("Unexpected video match for " + requests[test]);
    }
  }
}
