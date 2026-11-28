package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.ContextPacking.Item;

class ContextPackingTest {
  @Test
  void skipsSameNormalizedBodyAndPreservesItsSecondEvidenceSlot() {
    var first = new Item("a", "a", "报销", "Ａ 合同", "/a");
    var mirror = new Item("mirror:a", "a", "报销", "A   合同", "/copy");
    var other = new Item("b", "b", "回单", "银行凭证", "/b");
    var items = List.of(first, mirror, other);
    int limit = 46;

    var raw = ContextPacking.pack(items, limit, false, List.of("a", "b"));
    assertThat(raw.decisions()).extracting(ContextPacking.Decision::outcome)
        .containsExactly("included", "included", "budget");
    assertThat(raw.missing()).containsExactly("b");

    var unique = ContextPacking.pack(items, limit, true, List.of("a", "b"));
    assertThat(unique.decisions()).extracting(ContextPacking.Decision::outcome)
        .containsExactly("included", "duplicate", "included");
    assertThat(unique.missing()).isEmpty();
    assertThat(unique.context()).contains("/a\n\n", "/b\n\n").doesNotContain("/copy");
  }

  @Test
  void countsSupplementaryCodePointsAndContinuesAfterOversizedPassage() {
    var large = new Item("x", "x", "标题".repeat(50), "正文", "/oversized");
    var small = new Item("b", "b", "票", "𠮷", "/b");
    var packed = ContextPacking.pack(List.of(large, small), 13, true, List.of("b"));
    assertThat(packed.decisions()).extracting(ContextPacking.Decision::outcome)
        .containsExactly("budget", "included");
    assertThat(packed.used()).isEqualTo(packed.context().codePointCount(0, packed.context().length()));
    assertThat(packed.context().length()).isEqualTo(packed.used() + 1);
    assertThat(packed.missing()).isEmpty();
  }
}
