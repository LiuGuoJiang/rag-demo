package site.cxykk.rag.chunking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

class EmbeddingLabTest {
  @Test
  void calculatesCosineWithNonUnitVectorsAndRejectsInvalidDimensions() {
    var result = VectorMath.cosine(new float[] {3, 4}, new float[] {4, 0});
    assertThat(result.dot()).isEqualTo(12);
    assertThat(result.queryNorm()).isEqualTo(5);
    assertThat(result.documentNorm()).isEqualTo(4);
    assertThat(result.similarity()).isCloseTo(0.6, within(1e-12));
    assertThat(VectorMath.cosine(new float[] {1}, new float[] {-2}).similarity()).isEqualTo(-1);
    assertThatIllegalArgumentException().isThrownBy(() -> VectorMath.cosine(new float[] {1}, new float[] {1, 2}));
    assertThatIllegalArgumentException().isThrownBy(() -> VectorMath.cosine(new float[] {0}, new float[] {1}));
  }

  @Test
  void ranksTheSameSourceChunksForEveryQuestionIncludingThoseWithoutEvidence() throws IOException {
    var model = mock(EmbeddingModel.class);
    when(model.embed(anyList())).thenAnswer(invocation -> {
      List<String> inputs = invocation.getArgument(0);
      assertThat(inputs).hasSize(10);
      assertThat(inputs.getFirst()).contains("沿用原报销单编号");
      assertThat(inputs.subList(4, 10)).allMatch(input -> input.startsWith("Instruct: "));
      return List.of(new float[] {3, 0}, new float[] {0, 2}, new float[] {-1, 0}, new float[] {0, -1},
          new float[] {2, 0}, new float[] {1, 0}, new float[] {1, 2}, new float[] {0, 1},
          new float[] {1, 1}, new float[] {1, -1});
    });
    var lab = new EmbeddingLab(model, "test-vectors");
    var report = lab.report();
    assertThat(report.dimensions()).isEqualTo(2);
    assertThat(report.documents().getFirst().chunk().origins()).extracting(ChunkPlan.Origin::page)
        .containsExactly(1, 1, 1, 2);
    assertThat(report.queries().stream().limit(4))
        .allMatch(query -> query.matches().getFirst().chunk() == query.example().expectedChunk());
    var unrelated = report.queries().get(4);
    assertThat(unrelated.example().expectedChunk()).isNull();
    assertThat(unrelated.matches()).extracting(EmbeddingLab.Match::chunk).containsExactly(1, 2, 3, 4);
    assertThat(lab.report()).isSameAs(report);
  }
}
