package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import site.cxykk.rag.HybridLab.Example;
import site.cxykk.rag.HybridRanking.Metric;
import site.cxykk.rag.HybridSearch.Passage;

@RestController
class RerankLab {
  private static final List<Integer> BUDGETS = List.of(180, 280, 420);
  private final EmbeddingModel model;
  private final String embeddingModel;
  private final OllamaRelevanceJudge judge;
  private Report snapshot;

  RerankLab(EmbeddingModel model, @Value("${spring.ai.ollama.embedding.options.model}") String embeddingModel,
            OllamaRelevanceJudge judge) {
    this.model = model;
    this.embeddingModel = embeddingModel;
    this.judge = judge;
  }

  @GetMapping("/api/rerank-lab")
  public synchronized Report report() throws IOException {
    if (snapshot == null) {
      var search = new HybridSearch(model);
      var examples = HybridLab.EXAMPLES.stream().filter(example -> example.id().startsWith("mixed-")).toList();
      var vectors = search.embedQueries(examples.stream().map(Example::question).toList());
      var cases = new ArrayList<CaseResult>();
      for (int i = 0; i < examples.size(); i++) {
        cases.add(run(search, examples.get(i), vectors.get(i)));
      }
      snapshot = new Report(embeddingModel, judge.model(), OllamaRelevanceJudge.RUBRIC,
          HybridRanking.CANDIDATE_DEPTH, HybridRanking.TOP_K, BUDGETS, search.passages(), List.copyOf(cases));
    }
    return snapshot;
  }

  private CaseResult run(HybridSearch search, Example example, float[] vector) {
    var passages = search.passages().stream().collect(Collectors.toMap(Passage::id, Function.identity()));
    var fused = search.rank(example.question(), vector, passage -> true).fused();
    var candidates = scoreCandidates(example.question(), fused, passages, judge);
    List<Candidate> reranked = rerank(candidates);
    List<String> originalOrder = candidates.stream().map(Candidate::id).toList();
    List<String> newOrder = reranked.stream().map(Candidate::id).toList();
    var items = new ArrayList<>(newOrder.stream().map(passages::get)
        .map(p -> new ContextPacking.Item(p.id(), p.id(), p.title(), p.content(), p.url())).toList());
    var top = items.getFirst();
    items.add(1, new ContextPacking.Item("mirror:" + top.id(), top.originalId(), top.title(), top.content(), top.url()));

    var packed = new ArrayList<ContextPacking.Packed>();
    for (int budget : BUDGETS) {
      packed.add(ContextPacking.pack(items, budget, false, example.expected()));
      packed.add(ContextPacking.pack(items, budget, true, example.expected()));
    }
    return new CaseResult(example, List.copyOf(candidates), newOrder, HybridRanking.measure(originalOrder, example.expected()),
        HybridRanking.measure(newOrder, example.expected()), List.copyOf(items), List.copyOf(packed));
  }

  static List<Candidate> scoreCandidates(String question, List<HybridRanking.FusedHit> fused,
                                         Map<String, Passage> passages, OllamaRelevanceJudge judge) {
    var candidates = new ArrayList<Candidate>();
    for (int i = 0; i < fused.size(); i++) {
      var hit = fused.get(i);
      candidates.add(new Candidate(hit.id(), i + 1, hit.score(), judge.score(question, passages.get(hit.id()))));
    }
    return List.copyOf(candidates);
  }

  static List<Candidate> rerank(List<Candidate> candidates) {
    return candidates.stream().sorted(
        Comparator.comparingInt(Candidate::judgeScore).reversed().thenComparingInt(Candidate::rrfRank)).toList();
  }

  record Candidate(String id, int rrfRank, double rrfScore, int judgeScore) {}
  record CaseResult(Example example, List<Candidate> candidates, List<String> reranked,
                    Metric before, Metric after, List<ContextPacking.Item> contextCandidates,
                    List<ContextPacking.Packed> packed) {}
  record Report(String embeddingModel, String judgeModel, String rubric, int candidateDepth, int topK,
                List<Integer> budgets, List<Passage> passages, List<CaseResult> cases) {}
}
