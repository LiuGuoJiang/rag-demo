package site.cxykk.rag.chunking;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import site.cxykk.rag.chunking.ChunkPlan.Chunk;

@RestController
class EmbeddingLab {
  private static final String QUERY_PREFIX =
      "Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: ";
  private static final List<Example> EXAMPLES = List.of(
      new Example("return-exact", "原词", "退回的报销单补正后，怎样重新提交？", 1),
      new Example("return-paraphrase", "同义改写", "财务把申请打回来了，我改好以后怎么再送审？", 1),
      new Example("receipt-exact", "原词", "月底缺纸质票据，最迟何时补交，交到哪个窗口？", 2),
      new Example("receipt-paraphrase", "同义改写", "这个月结束时手里还没有纸质凭单，下个月哪天前要送，送到哪儿？", 2),
      new Example("unrelated", "无关问题", "阳台上的薄荷几天浇一次水？", null),
      new Example("unsupported", "资料无答案", "报销单获批后，款项一般几个工作日到账？", null));

  private final EmbeddingModel embeddings;
  private final String modelName;
  private Report snapshot;

  EmbeddingLab(EmbeddingModel embeddings,
               @Value("${spring.ai.ollama.embedding.options.model}") String modelName) {
    this.embeddings = embeddings;
    this.modelName = modelName;
  }

  @GetMapping("/api/embedding-lab")
  synchronized Report report() throws IOException {
    if (snapshot == null) {
      List<Chunk> chunks = ChunkPlan.heading(ChunkCorpus.read()).chunks();
      var inputs = new ArrayList<>(chunks.stream().map(Chunk::text).toList());
      EXAMPLES.forEach(example -> inputs.add(QUERY_PREFIX + example.question()));
      List<float[]> vectors = embeddings.embed(inputs);
      if (vectors.size() != inputs.size()) {
        throw new IllegalStateException("Embedding response does not match the request batch");
      }
      List<DocumentVector> documents = new ArrayList<>();
      for (int i = 0; i < chunks.size(); i++) {
        documents.add(new DocumentVector(chunks.get(i), vectors.get(i)));
      }
      List<QueryResult> queries = new ArrayList<>();
      for (int i = 0; i < EXAMPLES.size(); i++) {
        float[] query = vectors.get(chunks.size() + i);
        List<Match> matches = documents.stream()
            .map(doc -> new Match(doc.chunk().number(), VectorMath.cosine(query, doc.vector())))
            .sorted(Comparator.comparingDouble((Match match) -> match.comparison().similarity())
                .reversed().thenComparingInt(Match::chunk))
            .toList();
        queries.add(new QueryResult(EXAMPLES.get(i), query, matches));
      }
      snapshot = new Report(modelName, vectors.getFirst().length, ChunkCorpus.PDF, QUERY_PREFIX,
          List.copyOf(documents), List.copyOf(queries));
    }
    return snapshot;
  }

  record Report(String model, int dimensions, String source, String queryPrefix,
                List<DocumentVector> documents, List<QueryResult> queries) {}
  record DocumentVector(Chunk chunk, float[] vector) {}
  record Example(String id, String kind, String question, Integer expectedChunk) {}
  record QueryResult(Example example, float[] vector, List<Match> matches) {}
  record Match(int chunk, VectorMath.Comparison comparison) {}
}
