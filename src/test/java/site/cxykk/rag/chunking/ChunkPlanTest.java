package site.cxykk.rag.chunking;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.chunking.ChunkPlan.Origin;

class ChunkPlanTest {
  @Test
  void extractsTheSameParagraphsFromThePrintedPdf() throws IOException {
    ChunkCorpus corpus = ChunkCorpus.read();
    assertThat(corpus.paragraphs()).hasSize(12);
    assertThat(corpus.paragraphs().get(2).page()).isEqualTo(1);
    assertThat(corpus.paragraphs().get(3).page()).isEqualTo(2);
    assertThat(corpus.paragraphs().get(3).heading()).isEqualTo("退回补正");
    assertThat(corpus.text())
        .contains("财务服务台二号窗口", "把银行回单上传到核销记录")
        .doesNotContain("课程模拟资料", "章节 退回补正", "P01");
  }

  @Test
  void splitsOneCorpusByThreeStructuralBoundaries() throws IOException {
    var plans = ChunkPlan.compare(ChunkCorpus.read());
    assertThat(plans.subList(0, 3)).extracting(plan -> plan.chunks().size()).containsExactly(3, 12, 4);
    var firstHeading = plans.get(2).chunks().getFirst();
    assertThat(firstHeading.origins()).extracting(Origin::page).containsExactly(1, 1, 1, 2);
    assertThat(firstHeading.origins().getLast().url()).isEqualTo("/samples/chunking-policy.pdf#page=2");
    assertThat(firstHeading.text()).contains("沿用原报销单编号", "在原单底部点击「重新提交」");
  }

  @Test
  void measuresOverlapWithoutLosingOrMislabelingSourceRanges() throws IOException {
    ChunkCorpus corpus = ChunkCorpus.read();
    int[] points = corpus.text().codePoints().toArray();
    for (ChunkPlan plan : ChunkPlan.compare(corpus)) {
      for (var chunk : plan.chunks()) {
        assertThat(chunk.text()).isEqualTo(new String(points, chunk.start(), chunk.length()));
        for (var origin : chunk.origins()) {
          var paragraph = corpus.paragraphs().stream()
              .filter(item -> item.id().equals(origin.paragraph())).findFirst().orElseThrow();
          assertThat(origin.page()).isEqualTo(paragraph.page());
          assertThat(origin.start()).isEqualTo(Math.max(chunk.start(), paragraph.start()));
          assertThat(origin.end()).isEqualTo(Math.min(chunk.end(), paragraph.end()));
        }
      }
      if (plan.size() != null) {
        assertThat(plan.chunks().getLast().end()).isEqualTo(points.length);
        for (int i = 1; i < plan.chunks().size(); i++) {
          assertThat(plan.chunks().get(i - 1).end() - plan.chunks().get(i).start())
              .isEqualTo(plan.overlap());
        }
      }
    }
  }
}
