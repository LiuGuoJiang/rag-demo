package site.cxykk.rag.chunking;

final class VectorMath {
  private VectorMath() {}

  static Comparison cosine(float[] query, float[] document) {
    if (query.length == 0 || query.length != document.length) {
      throw new IllegalArgumentException("Expected two nonempty vectors of the same dimension");
    }
    double dot = 0;
    double querySquared = 0;
    double documentSquared = 0;
    for (int i = 0; i < query.length; i++) {
      dot += (double) query[i] * document[i];
      querySquared += (double) query[i] * query[i];
      documentSquared += (double) document[i] * document[i];
    }
    double similarity = dot / Math.sqrt(querySquared * documentSquared);
    if (!Double.isFinite(similarity)) {
      throw new IllegalArgumentException("Cosine requires finite, nonzero vectors");
    }
    return new Comparison(dot, Math.sqrt(querySquared), Math.sqrt(documentSquared), similarity);
  }

  record Comparison(double dot, double queryNorm, double documentNorm, double similarity) {}
}
