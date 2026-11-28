package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import site.cxykk.rag.HybridLab.Example;
import site.cxykk.rag.HybridRanking.FusedHit;
import site.cxykk.rag.HybridRanking.Hit;
import site.cxykk.rag.HybridRanking.Metric;
import site.cxykk.rag.HybridSearch.Passage;
import site.cxykk.rag.QueryRouting.Decision;

@RestController
class QueryPlanLab {
  private static final Pattern CLAUSE = Pattern.compile("[^？?；;]+[？?；;]*");
  private static final Map<String, String> REWRITES = Map.of(
      "code-1", "请查阅编号 BX-017 对应的制度。",
      "code-2", "请查阅编号 cw-042 对应的制度。",
      "code-3", "请查阅编号 CL-106 对应的制度。",
      "paraphrase-1", "报销申请被退回后，修改完如何重新提交？",
      "paraphrase-2", "差旅预支款有未用完的余额，需要转到哪里？",
      "paraphrase-3", "已取得发票但缺少转账凭证，能否提交手机截图？",
      "mixed-1", "BX-017 要求在邮寄原件前填写什么信息？差旅预支款余额应该转到哪里？",
      "mixed-2", "CW-042 中金额不一致时需要补交什么材料？报销申请退回并修改后应该在哪里重新提交？",
      "mixed-3", "CL-106 规定要登记哪些内容？已有电子发票但缺纸质刷卡凭证，能否使用手机截图？");

  private final EmbeddingModel model;
  private final String modelName;
  private Report snapshot;

  QueryPlanLab(EmbeddingModel model, @Value("${spring.ai.ollama.embedding.options.model}") String modelName) {
    this.model = model;
    this.modelName = modelName;
  }

  @GetMapping("/api/query-plan-lab")
  public synchronized Report report() throws IOException {
    if (snapshot == null) {
      var search = new HybridSearch(model);
      List<String> descriptions = QueryRouting.INTENTS.stream().map(QueryRouting.Intent::description).toList();
      var router = new QueryRouting(search.passages(), search.embedQueries(descriptions));
      var vectors = embedInputs(search);
      var results = new ArrayList<CaseResult>();
      for (Example example : HybridLab.EXAMPLES) {
        List<String> parts = split(example.question());
        var original = run("original", List.of(example.question()), example, search, vectors, null);
        var rewrite = run("rewrite", List.of(REWRITES.get(example.id())), example, search, vectors, null);
        var decomposed = run("split", parts, example, search, vectors, null);
        var routed = run("route", parts, example, search, vectors, router);
        results.add(new CaseResult(example, List.of(original, rewrite, decomposed, routed)));
      }
      snapshot = new Report(modelName, search.dimensions(), HybridRanking.CANDIDATE_DEPTH, HybridRanking.TOP_K,
          HybridRanking.RANK_CONSTANT, QueryRouting.MIN_SIMILARITY, QueryRouting.MIN_MARGIN,
          QueryRouting.INTENTS, search.passages(), List.copyOf(results));
    }
    return snapshot;
  }

  private static Map<String, float[]> embedInputs(HybridSearch search) {
    var unique = new LinkedHashSet<String>();
    for (Example example : HybridLab.EXAMPLES) {
      unique.add(example.question());
      unique.add(REWRITES.get(example.id()));
      unique.addAll(split(example.question()));
    }
    List<String> inputs = List.copyOf(unique);
    var vectors = new LinkedHashMap<String, float[]>();
    for (int start = 0; start < inputs.size(); start += 12) {
      var batch = inputs.subList(start, Math.min(start + 12, inputs.size()));
      var embeddings = search.embedQueries(batch);
      for (int i = 0; i < batch.size(); i++) {
        vectors.put(batch.get(i), embeddings.get(i));
      }
    }
    return vectors;
  }

  static List<String> split(String question) {
    return CLAUSE.matcher(question).results().map(MatchResult::group)
        .map(String::strip).filter(part -> !part.isBlank()).toList();
  }

  private static Strategy run(String name, List<String> inputs, Example example, HybridSearch search,
                              Map<String, float[]> vectors, QueryRouting router) {
    var steps = new ArrayList<Step>();
    for (String input : inputs) {
      float[] vector = vectors.get(input);
      Decision decision = router == null ? null : router.route(input, vector);
      var ranking = search.rank(input, vector, QueryRouting.scope(decision));
      steps.add(new Step(input, decision,
          ranking.keyword().stream().limit(HybridRanking.CANDIDATE_DEPTH).toList(),
          ranking.dense().stream().limit(HybridRanking.CANDIDATE_DEPTH).toList(),
          ranking.fused().stream().limit(HybridRanking.TOP_K).toList()));
    }
    List<String> ranked = merge(steps.stream().map(step -> step.fused().stream().map(FusedHit::id).toList()).toList());
    return new Strategy(name, List.copyOf(steps), ranked, HybridRanking.measure(ranked, example.expected()),
        example.expected().stream().filter(id -> !ranked.contains(id)).toList());
  }

  static List<String> merge(List<List<String>> rankedLists) {
    var ids = new LinkedHashSet<String>();
    for (int rank = 0; rank < HybridRanking.TOP_K && ids.size() < HybridRanking.TOP_K; rank++) {
      for (List<String> list : rankedLists) {
        if (rank < list.size()) {
          ids.add(list.get(rank));
        }
        if (ids.size() == HybridRanking.TOP_K) {
          break;
        }
      }
    }
    return List.copyOf(ids);
  }

  record Step(String input, Decision decision, List<Hit> keyword, List<Hit> dense, List<FusedHit> fused) {}
  record Strategy(String id, List<Step> steps, List<String> ranked, Metric metric, List<String> missing) {}
  record CaseResult(Example example, List<Strategy> strategies) {}
  record Report(String model, int dimensions, int candidateDepth, int topK, int rankConstant,
                double minSimilarity, double minMargin, List<QueryRouting.Intent> intents,
                List<Passage> passages, List<CaseResult> cases) {}
}
