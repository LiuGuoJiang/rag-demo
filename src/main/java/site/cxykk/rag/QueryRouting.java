package site.cxykk.rag;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import site.cxykk.rag.HybridSearch.Passage;
import site.cxykk.rag.chunking.VectorMath;

final class QueryRouting {
  static final double MIN_SIMILARITY = 0.44;
  static final double MIN_MARGIN = 0.04;
  static final List<Intent> INTENTS = List.of(
      new Intent("expense-handbook", "报销操作手册", "报销申请退回补正、修改原报销单、重新提交审批、查看付款进度"),
      new Intent("receipt-policy", "付款凭证指引", "电子发票缺少付款凭证，上传银行支付记录或手机付款截图，电子发票文件命名"),
      new Intent("travel-faq", "差旅预支款问答", "出差预支款核销，归还没花完的差旅预支款余额，退回公司财务账户"));
  private static final Pattern CODE = Pattern.compile("[a-z]{2}-[0-9]{3}");
  private final List<Passage> passages;
  private final List<float[]> descriptions;

  QueryRouting(List<Passage> passages, List<float[]> descriptions) {
    this.passages = passages;
    this.descriptions = descriptions;
  }

  Decision route(String query, float[] vector) {
    List<String> codes = Bm25.queryTerms(query).stream().filter(token -> CODE.matcher(token).matches()).toList();
    if (!codes.isEmpty()) {
      var ids = passages.stream()
          .filter(passage -> passage.id().startsWith("hybrid-policy:")
              && Bm25.queryTerms(passage.title()).contains(codes.getFirst()))
          .map(Passage::id).toList();
      if (codes.size() == 1 && ids.size() == 1) {
        return new Decision("exact-code", "编号制度", codes.getFirst(), ids.getFirst(), List.of());
      }
      return new Decision("code-fallback", "全库回退", null, null, List.of());
    }

    var scores = IntStream.range(0, INTENTS.size()).mapToObj(i -> new IntentScore(INTENTS.get(i).id(),
            VectorMath.cosine(vector, descriptions.get(i)).similarity()))
        .sorted(Comparator.comparingDouble(IntentScore::similarity).reversed().thenComparing(IntentScore::id))
        .toList();
    var best = scores.getFirst();
    if (best.similarity() >= MIN_SIMILARITY && best.similarity() - scores.get(1).similarity() >= MIN_MARGIN) {
      Intent intent = INTENTS.stream().filter(item -> item.id().equals(best.id())).findFirst().orElseThrow();
      return new Decision("semantic", intent.label(), null, intent.id(), scores);
    }
    return new Decision("semantic-fallback", "全库回退", null, null, scores);
  }

  static Predicate<Passage> scope(Decision decision) {
    if (decision == null || decision.scope() == null) {
      return passage -> true;
    }
    if ("exact-code".equals(decision.method())) {
      return passage -> passage.id().equals(decision.scope());
    }
    return passage -> passage.id().startsWith(decision.scope() + ":");
  }

  record Intent(String id, String label, String description) {}
  record IntentScore(String id, double similarity) {}
  record Decision(String method, String label, String code, String scope, List<IntentScore> scores) {}
}
