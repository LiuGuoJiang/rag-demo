package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.springframework.ai.embedding.EmbeddingModel;
import site.cxykk.rag.HybridRanking.FusedHit;
import site.cxykk.rag.HybridRanking.Hit;
import site.cxykk.rag.chunking.VectorMath;

final class HybridSearch {
  static final String QUERY_PREFIX =
      "Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: ";

  private final EmbeddingModel model;
  private final List<Passage> passages;
  private final Bm25 keywords;
  private final List<float[]> vectors;

  HybridSearch(EmbeddingModel model) throws IOException {
    this.model = model;
    List<SampleLibrary.Section> sections = new ArrayList<>(SampleLibrary.readAll());
    sections.addAll(SampleLibrary.readHybridPolicies());
    passages = sections.stream().map(Passage::from).toList();
    var texts = sections.stream().map(SampleLibrary.Section::passage).toList();
    keywords = new Bm25(texts);
    vectors = embed(texts);
  }

  List<Passage> passages() {
    return passages;
  }

  int dimensions() {
    return vectors.getFirst().length;
  }

  List<float[]> embedQueries(List<String> queries) {
    return embed(queries.stream().map(query -> QUERY_PREFIX + query).toList());
  }

  private List<float[]> embed(List<String> inputs) {
    var embeddings = model.embed(inputs);
    if (embeddings.size() != inputs.size()) {
      throw new IllegalStateException("Embedding response does not match the request batch size");
    }
    return embeddings;
  }

  Ranking rank(String question, float[] query, Predicate<Passage> scope) {
    List<String> terms = Bm25.queryTerms(question);
    int[] candidates = IntStream.range(0, passages.size()).filter(i -> scope.test(passages.get(i))).toArray();
    List<Hit> keyword = IntStream.of(candidates)
        .mapToObj(i -> new Hit(passages.get(i).id(), keywords.score(i, terms)))
        .filter(hit -> hit.score() > 0).sorted(HybridRanking.BY_SCORE).toList();
    List<Hit> dense = dense(query, candidates);
    return new Ranking(terms, keyword, dense, HybridRanking.fuse(keyword, dense));
  }

  List<Hit> dense(float[] query) {
    return dense(query, IntStream.range(0, passages.size()).toArray());
  }

  private List<Hit> dense(float[] query, int[] candidates) {
    return IntStream.of(candidates)
        .mapToObj(i -> new Hit(passages.get(i).id(), VectorMath.cosine(query, vectors.get(i)).similarity()))
        .sorted(HybridRanking.BY_SCORE).toList();
  }

  record Passage(String id, String format, String title, String content, String url) {
    static Passage from(SampleLibrary.Section section) {
      return new Passage(section.documentId() + ":" + section.sectionNumber(), section.format(),
          section.title(), section.content(), section.sourceUrl());
    }
  }
  record Ranking(List<String> terms, List<Hit> keyword, List<Hit> dense, List<FusedHit> fused) {}
}
