package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.HybridSearch.Passage;

class QueryPlanLabTest {
  @Test
  void splitsCompleteClausesAndKeepsOneSharedResultBudget() {
    assertThat(QueryPlanLab.split(" CW-042 需要补什么？？  下一步在哪里提交？ "))
        .containsExactly("CW-042 需要补什么？？", "下一步在哪里提交？");
    assertThat(QueryPlanLab.split("问一个问题？")).containsExactly("问一个问题？");
    assertThat(QueryPlanLab.merge(List.of(List.of("a", "b", "c"), List.of("a", "d", "b"))))
        .containsExactly("a", "b", "d");
  }

  @Test
  void routesNormalizedKnownCodesAndFallsBackOnUnknownOrMultipleCodes() {
    var selected = new Passage("hybrid-policy:1", "HTML", "BX-017 补寄", "", "");
    var other = new Passage("hybrid-policy:2", "HTML", "BX-071 补交", "", "");
    var router = new QueryRouting(List.of(selected, other), List.of());

    var decision = router.route("查 ＢＸ-０１７", new float[] {1});
    assertThat(decision.method()).isEqualTo("exact-code");
    assertThat(QueryRouting.scope(decision).test(selected)).isTrue();
    assertThat(QueryRouting.scope(decision).test(other)).isFalse();
    for (String query : List.of("查 BX-999", "对比 BX-017 和 BX-071")) {
      var fallback = router.route(query, new float[] {1});
      assertThat(fallback.method()).isEqualTo("code-fallback");
      assertThat(fallback.scope()).isNull();
      assertThat(QueryRouting.scope(fallback).test(other)).isTrue();
    }
  }

  @Test
  void usesBothSemanticThresholdsBeforeSelectingADocument() {
    var router = new QueryRouting(List.of(),
        List.of(new float[] {1, 0, 0}, new float[] {0, 1, 0}, new float[] {0, 0, 1}));
    var strongMatch = router.route("付款截图", new float[] {0, 1, 0});
    assertThat(strongMatch.method()).isEqualTo("semantic");
    assertThat(strongMatch.scope()).isEqualTo("receipt-policy");
    assertThat(router.route("含糊的提问", new float[] {1, 1, 0}).method()).isEqualTo("semantic-fallback");
    assertThat(router.route("无关的提问", new float[] {-1, -1, -1}).method()).isEqualTo("semantic-fallback");
  }
}
