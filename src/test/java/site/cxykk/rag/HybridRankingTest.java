package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.HybridRanking.FusedHit;
import site.cxykk.rag.HybridRanking.Hit;

class HybridRankingTest {
  @Test
  void preservesUnbrokenCodesAndMatchesTheCorrectNearDuplicate() {
    var words = Bm25.queryTerms("查ＢＸ-０１７和 EXP-042-01.pdf，bx-017");
    assertThat(words).containsExactly("查", "bx-017", "和", "exp-042-01.pdf");
    var index = new Bm25(List.of("BX-017 差旅原件补寄", "BX-071 差旅原件当面补交"));
    assertThat(index.score(0, Bm25.queryTerms("bx-017"))).isPositive();
    assertThat(index.score(1, Bm25.queryTerms("bx-017"))).isZero();
  }

  @Test
  void fusesByRanksWithinTheWindowAndKeepsAnEmptyBranchNeutral() {
    var lexical = List.of(new Hit("b", 90), new Hit("c", 14), new Hit("d", 1), new Hit("outside", .01));
    var dense = List.of(new Hit("c", .9), new Hit("a", .7), new Hit("d", .5));
    var fused = HybridRanking.fuse(lexical, dense);
    assertThat(fused).extracting(FusedHit::id).containsExactly("c", "d", "b", "a");
    assertThat(fused.getFirst().score()).isCloseTo(1.0 / 62 + 1.0 / 61, within(1e-12));
    assertThat(fused.get(2).denseRank()).isNull();
    assertThat(HybridRanking.fuse(List.of(), dense)).extracting(FusedHit::id).containsExactly("c", "a", "d");
  }

  @Test
  void countsAllRequiredPassagesButOnlyTheFirstForReciprocalRank() {
    var measured = HybridRanking.measure(List.of("wrong", "second", "wrong2", "first"), List.of("first", "second"));
    assertThat(measured.found()).isEqualTo(1);
    assertThat(measured.recall()).isEqualTo(.5);
    assertThat(measured.reciprocalRank()).isEqualTo(.5);
    assertThat(HybridRanking.measure(List.of(), List.of("first")).reciprocalRank()).isZero();
  }
}
