package site.cxykk.rag.chunking;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import site.cxykk.rag.chunking.ChunkPlan.Chunk;

@RestController
class ChunkingLab {
  private static final List<Example> EXAMPLES = List.of(
      new Example("补正后要怎么重新提交，还用原报销单号吗？",
          List.of("沿用原报销单编号", "在原单底部点击「重新提交」")),
      new Example("月底缺纸质票据，最晚什么时候补交，原件交到哪个窗口？",
          List.of("次月第三个工作日", "财务服务台二号窗口")),
      new Example("差旅预支款核销有余额，款项退到哪里，银行回单传到哪里？",
          List.of("公司财务账户", "把银行回单上传到核销记录")));
  private final EmbeddingModel embeddings;
  private final String modelName;
  private Report snapshot;

  ChunkingLab(EmbeddingModel embeddings,
              @Value("${spring.ai.ollama.embedding.options.model}") String modelName) {
    this.embeddings = embeddings;
    this.modelName = modelName;
  }

  @GetMapping("/api/chunking")
  synchronized Report report() throws IOException {
    if (snapshot == null) {
      ChunkCorpus corpus = ChunkCorpus.read();
      List<ChunkPlan> plans = ChunkPlan.compare(corpus);
      var vectors = embed(plans);
      snapshot = new Report(modelName, ChunkCorpus.PDF,
          corpus.text().codePointCount(0, corpus.text().length()), corpus.paragraphs().size(),
          plans.stream().map(plan -> measure(plan, vectors)).toList());
    }
    return snapshot;
  }

  private Map<String, float[]> embed(List<ChunkPlan> plans) {
    var unique = new LinkedHashSet<String>();
    plans.forEach(plan -> plan.chunks().forEach(chunk -> unique.add(chunk.text())));
    EXAMPLES.forEach(example -> unique.add(example.query()));
    List<String> input = List.copyOf(unique);
    var vectors = new HashMap<String, float[]>();
    for (int i = 0; i < input.size(); i += 12) {
      List<String> batch = input.subList(i, Math.min(i + 12, input.size()));
      List<float[]> response = embeddings.embed(batch);
      if (response.size() != batch.size()) {
        throw new IllegalStateException("Embedding response does not match the request batch");
      }
      for (int j = 0; j < batch.size(); j++) {
        vectors.put(batch.get(j), response.get(j));
      }
    }
    return vectors;
  }

  private static Outcome measure(ChunkPlan plan, Map<String, float[]> vectors) {
    List<Chunk> chunks = plan.chunks();
    List<QuestionResult> questions = EXAMPLES.stream()
        .map(example -> rank(chunks, example, vectors))
        .toList();
    int repeated = 0;
    for (int i = 1; i < chunks.size(); i++) {
      repeated += Math.max(0, chunks.get(i - 1).end() - chunks.get(i).start());
    }
    return new Outcome(plan, chunks.stream().mapToInt(Chunk::length).max().orElseThrow(),
        chunks.stream().mapToInt(Chunk::length).sum(), repeated, questions);
  }

  private static QuestionResult rank(List<Chunk> chunks, Example example, Map<String, float[]> vectors) {
    float[] query = vectors.get(example.query());
    List<Hit> hits = chunks.stream()
        .map(chunk -> new Hit(chunk.number(), cosine(query, vectors.get(chunk.text()))))
        .sorted(Comparator.comparingDouble(Hit::similarity).reversed().thenComparingInt(Hit::chunk))
        .limit(2)
        .toList();
    List<Chunk> selected = hits.stream().map(hit -> chunks.get(hit.chunk() - 1)).toList();
    return new QuestionResult(example.question(), example.evidence(), hits,
        missing(example.evidence(), selected.subList(0, 1)), missing(example.evidence(), selected),
        chunks.stream().anyMatch(chunk -> missing(example.evidence(), List.of(chunk)).isEmpty()));
  }

  private static List<String> missing(List<String> evidence, List<Chunk> chunks) {
    return evidence.stream().filter(phrase -> chunks.stream().noneMatch(chunk -> chunk.text().contains(phrase)))
        .toList();
  }

  private static double cosine(float[] left, float[] right) {
    if (left.length != right.length) {
      throw new IllegalStateException("Embedding dimensions differ");
    }
    double product = 0;
    double leftSquared = 0;
    double rightSquared = 0;
    for (int i = 0; i < left.length; i++) {
      product += (double) left[i] * right[i];
      leftSquared += (double) left[i] * left[i];
      rightSquared += (double) right[i] * right[i];
    }
    double score = product / Math.sqrt(leftSquared * rightSquared);
    if (!Double.isFinite(score)) {
      throw new IllegalStateException("Embedding cosine similarity is not finite");
    }
    return score;
  }

  private record Example(String question, List<String> evidence) {
    String query() {
      return "Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: "
          + question;
    }
  }

  record Report(String model, String source, int corpusLength, int paragraphCount, List<Outcome> outcomes) {}
  record Outcome(ChunkPlan plan, int maxLength, int totalLength, int repeatedChars, List<QuestionResult> questions) {}
  record QuestionResult(String question, List<String> evidence, List<Hit> hits, List<String> missingTopOne,
                        List<String> missingTopTwo, boolean oneChunkCanCover) {}
  record Hit(int chunk, double similarity) {}
}
