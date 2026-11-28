package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class IndexLab {
  static final int DIMENSIONS = 1024;
  static final int COPIES = 1024;
  static final long SEED = 20261128;
  private static final String PREFIX =
      "Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: ";
  private static final List<String> QUESTIONS = List.of(
      "报销单被退回后怎么重新提交？",
      "只有电子发票，缺少付款凭证怎么办？",
      "差旅预支款核销后，剩下的钱退到哪里？",
      "报销时原始发票和行程单怎么提供？",
      "银行转账回单放在哪个记录里？",
      "审批过了，我在哪里查看付款进度？");

  private final EmbeddingModel model;
  private final String modelName;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private IndexBenchmark.Report snapshot;

  IndexLab(EmbeddingModel model, @Value("${spring.ai.ollama.embedding.options.model}") String modelName,
           JdbcTemplate jdbc, TransactionTemplate transaction) {
    this.model = model;
    this.modelName = modelName;
    this.jdbc = jdbc;
    this.transaction = transaction;
  }

  @GetMapping("/api/index-lab")
  public synchronized IndexBenchmark.Report report() throws IOException {
    if (snapshot == null) {
      List<SampleLibrary.Section> sections = SampleLibrary.readAll();
      var inputs = new ArrayList<>(sections.stream().map(SampleLibrary.Section::passage).toList());
      QUESTIONS.forEach(question -> inputs.add(PREFIX + question));
      List<float[]> embeddings = model.embed(inputs);
      if (embeddings.size() != inputs.size() || embeddings.stream().anyMatch(v -> v.length != DIMENSIONS)) {
        throw new IllegalStateException("Expected a 1024-dimensional embedding for every input");
      }
      var questions = new ArrayList<IndexBenchmark.SearchQuery>();
      for (int i = 0; i < QUESTIONS.size(); i++) {
        questions.add(new IndexBenchmark.SearchQuery(QUESTIONS.get(i),
            Arrays.toString(embeddings.get(sections.size() + i))));
      }
      snapshot = transaction.execute(status -> {
        var benchmark = new IndexBenchmark(jdbc);
        seed(benchmark, embeddings.subList(0, sections.size()));
        return benchmark.run(modelName, sections, questions);
      });
    }
    return snapshot;
  }

  private static void seed(IndexBenchmark benchmark, List<float[]> seeds) {
    benchmark.createTable();
    var random = new SplittableRandom(SEED);
    int id = 0;
    for (int offset = 0; offset < COPIES; offset += 16) {
      var batch = new ArrayList<Object[]>();
      for (int copy = offset; copy < Math.min(COPIES, offset + 16); copy++) {
        for (float[] seed : seeds) {
          float[] vector = seed.clone();
          if (copy > 0) {
            for (int j = 0; j < vector.length; j++) {
              vector[j] += (float) random.nextDouble(-0.015, 0.015);
            }
          }
          int bucket = ++id % 100;
          String batchName = bucket == 0 ? "audit" : bucket <= 25 ? "quarterly" : "current";
          batch.add(new Object[] {id, batchName, Arrays.toString(vector)});
        }
      }
      benchmark.add(batch);
    }
  }
}
