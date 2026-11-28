package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import site.cxykk.rag.HybridRanking.FusedHit;
import site.cxykk.rag.HybridRanking.Hit;
import site.cxykk.rag.HybridRanking.Metric;
import site.cxykk.rag.chunking.VectorMath;

@RestController
class HybridLab {
  private static final String QUERY_PREFIX =
      "Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: ";
  private static final List<Example> EXAMPLES = List.of(
      new Example("code-1", "制度编号", "BX-017", List.of("hybrid-policy:1")),
      new Example("code-2", "制度编号", "cw-042", List.of("hybrid-policy:3")),
      new Example("code-3", "制度编号", "CL-106", List.of("hybrid-policy:5")),
      new Example("paraphrase-1", "同义改写", "财务把申请打回来了，我改好以后怎么再送审？", List.of("expense-handbook:2")),
      new Example("paraphrase-2", "同义改写", "出门办事先领了一笔钱，结束还没花完，那部分该打到哪儿？", List.of("travel-faq:1")),
      new Example("paraphrase-3", "同义改写", "对方开了票，我找不到转账那张纸，手机上截个图行不行？", List.of("receipt-policy:1")),
      new Example("mixed-1", "混合问法", "BX-017 的原件寄出前写什么？出门先领的钱剩下没花完又要打到哪儿？",
          List.of("hybrid-policy:1", "travel-faq:1")),
      new Example("mixed-2", "混合问法", "CW-042 说金额对不上要补什么？如果我的申请已经被打回来，改完了在哪里再送审？",
          List.of("hybrid-policy:3", "expense-handbook:2")),
      new Example("mixed-3", "混合问法", "CL-106 要登记什么？我手头已有电子发票，刷卡的记录找不到纸本，手机截图可以顶上吗？",
          List.of("hybrid-policy:5", "receipt-policy:1")));

  private final EmbeddingModel model;
  private final String modelName;
  private Report snapshot;

  HybridLab(EmbeddingModel model, @Value("${spring.ai.ollama.embedding.options.model}") String modelName) {
    this.model = model;
    this.modelName = modelName;
  }

  @GetMapping("/api/hybrid-lab")
  public synchronized Report report() throws IOException {
    if (snapshot == null) {
      List<SampleLibrary.Section> sections = new ArrayList<>(SampleLibrary.readAll());
      sections.addAll(SampleLibrary.readHybridPolicies());
      List<Passage> passages = sections.stream().map(section -> new Passage(
          section.documentId() + ":" + section.sectionNumber(), section.format(), section.title(),
          section.content(), section.sourceUrl())).toList();
      List<String> texts = sections.stream().map(SampleLibrary.Section::passage).toList();
      var index = new Bm25(texts);
      List<float[]> documentVectors = model.embed(texts);
      List<float[]> queryVectors = model.embed(EXAMPLES.stream().map(example -> QUERY_PREFIX + example.question()).toList());
      if (documentVectors.size() != passages.size() || queryVectors.size() != EXAMPLES.size()) {
        throw new IllegalStateException("Embedding response does not match the request batch");
      }
      var results = new ArrayList<QueryResult>();
      for (int i = 0; i < EXAMPLES.size(); i++) {
        results.add(search(EXAMPLES.get(i), passages, index, documentVectors, queryVectors.get(i)));
      }
      snapshot = new Report(modelName, documentVectors.getFirst().length, QUERY_PREFIX, Bm25.K1, Bm25.B,
          HybridRanking.CANDIDATE_DEPTH, HybridRanking.TOP_K, HybridRanking.RANK_CONSTANT, passages, List.copyOf(results));
    }
    return snapshot;
  }

  private static QueryResult search(Example example, List<Passage> passages, Bm25 index,
                                    List<float[]> documentVectors, float[] queryVector) {
    List<String> terms = Bm25.queryTerms(example.question());
    List<Hit> keyword = IntStream.range(0, passages.size())
        .mapToObj(i -> new Hit(passages.get(i).id(), index.score(i, terms)))
        .filter(hit -> hit.score() > 0).sorted(HybridRanking.BY_SCORE).toList();
    List<Hit> dense = IntStream.range(0, passages.size())
        .mapToObj(i -> new Hit(passages.get(i).id(), VectorMath.cosine(queryVector, documentVectors.get(i)).similarity()))
        .sorted(HybridRanking.BY_SCORE).toList();
    List<FusedHit> fused = HybridRanking.fuse(keyword, dense);
    var expected = example.expected();
    var scores = new Scores(HybridRanking.measure(keyword.stream().map(Hit::id).toList(), expected),
        HybridRanking.measure(dense.stream().map(Hit::id).toList(), expected),
        HybridRanking.measure(fused.stream().map(FusedHit::id).toList(), expected));
    return new QueryResult(example, terms, keyword, dense, fused, scores);
  }

  record Passage(String id, String format, String title, String content, String url) {}
  record Example(String id, String kind, String question, List<String> expected) {}
  record Scores(Metric keyword, Metric dense, Metric fused) {}
  record QueryResult(Example example, List<String> terms, List<Hit> keyword, List<Hit> dense,
                     List<FusedHit> fused, Scores scores) {}
  record Report(String model, int dimensions, String queryPrefix, double k1, double b, int candidateDepth,
                int topK, int rankConstant, List<Passage> passages, List<QueryResult> queries) {}
}
