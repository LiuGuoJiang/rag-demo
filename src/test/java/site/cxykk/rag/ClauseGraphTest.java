package site.cxykk.rag;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.ClauseGraph.Edge;
import site.cxykk.rag.ClauseGraph.Selection;
import site.cxykk.rag.HybridSearch.Passage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClauseGraphTest {
  @Test
  void expandsDirectedPathsWithoutRepeatingNodesAndFillsAFreeSlot() throws Exception {
    var passages = SampleLibrary.readAll().stream().map(Passage::from).toList();
    var full = new ArrayList<>(passages);
    full.addAll(SampleLibrary.readHybridPolicies().stream().map(Passage::from).toList());
    var graph = ClauseGraph.load(full);
    var ranked = List.of("travel-faq:1", "receipt-policy:2", "expense-handbook:1");

    var hops = graph.expand(ranked, 3, 2);
    assertThat(hops).extracting(Selection::id).containsExactly("travel-faq:1", "travel-faq:2", "receipt-policy:1");
    assertThat(hops.getLast().path()).extracting(Edge::from).containsExactly("travel-faq:1", "travel-faq:2");
    assertThat(hops.getLast().path()).extracting(Edge::to).containsExactly("travel-faq:2", "receipt-policy:1");

    var limited = graph.expand(ranked, 3, 1);
    assertThat(limited).extracting(Selection::id).containsExactly("travel-faq:1", "travel-faq:2", "receipt-policy:2");
    assertThat(limited.getLast().origin()).isEqualTo("vector-fill");
    assertThat(graph.expand(List.of("receipt-policy:1", "travel-faq:2"), 3, 2))
        .extracting(Selection::origin).containsExactly("seed", "vector-fill");
  }

  @Test
  void rejectsAnEdgeWithAnAbsentQuote() throws Exception {
    var sources = SampleLibrary.readAll().stream().map(Passage::from).toList();
    var invalid = new Edge("expense-handbook:1", "expense-handbook:2", "阶段关联",
        "引用不在手册正文中。", "重新提交沿用原报销单编号。");
    assertThatThrownBy(() -> new ClauseGraph(List.of(invalid), sources)).isInstanceOf(IllegalArgumentException.class);
  }
}
