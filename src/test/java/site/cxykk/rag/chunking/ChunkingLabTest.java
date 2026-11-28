package site.cxykk.rag.chunking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

class ChunkingLabTest {
  @Test
  void separatesBoundaryCoverageFromRetrievedEvidence() throws IOException {
    EmbeddingModel embeddings = mock(EmbeddingModel.class);
    when(embeddings.embed(anyList())).thenAnswer(invocation -> {
      List<String> input = invocation.getArgument(0);
      return input.stream().map(text -> new float[] {1, text.length() / 100f}).toList();
    });
    var lab = new ChunkingLab(embeddings, "test-vectors");
    var report = lab.report();
    assertThat(report.outcomes()).hasSize(7);
    var page = report.outcomes().getFirst();
    var heading = report.outcomes().get(2);
    assertThat(page.questions().getFirst().oneChunkCanCover()).isFalse();
    assertThat(heading.questions().getFirst().oneChunkCanCover()).isTrue();
    assertThat(report.outcomes().getLast().repeatedChars()).isPositive();
    assertThat(lab.report()).isSameAs(report);
  }
}
