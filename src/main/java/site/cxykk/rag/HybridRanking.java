package site.cxykk.rag;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class HybridRanking {
  static final int CANDIDATE_DEPTH = 3;
  static final int TOP_K = 3;
  static final int RANK_CONSTANT = 60;
  static final Comparator<Hit> BY_SCORE =
      Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::id);

  private HybridRanking() {}

  static List<FusedHit> fuse(List<Hit> keyword, List<Hit> dense) {
    Map<String, Integer> keywordRanks = ranks(keyword);
    Map<String, Integer> denseRanks = ranks(dense);
    return java.util.stream.Stream.concat(keywordRanks.keySet().stream(), denseRanks.keySet().stream())
        .distinct()
        .map(id -> {
          Integer keywordRank = keywordRanks.get(id);
          Integer denseRank = denseRanks.get(id);
          return new FusedHit(id, contribution(keywordRank) + contribution(denseRank), keywordRank, denseRank);
        })
        .sorted(Comparator.comparingDouble(FusedHit::score).reversed().thenComparing(FusedHit::id))
        .toList();
  }

  private static Map<String, Integer> ranks(List<Hit> hits) {
    Map<String, Integer> ranks = new LinkedHashMap<>();
    for (int i = 0; i < Math.min(CANDIDATE_DEPTH, hits.size()); i++) {
      ranks.putIfAbsent(hits.get(i).id(), i + 1);
    }
    return ranks;
  }

  private static double contribution(Integer rank) {
    return rank == null ? 0 : 1.0 / (RANK_CONSTANT + rank);
  }

  static Metric measure(List<String> ids, List<String> expected) {
    var top = ids.stream().limit(TOP_K).toList();
    int hits = 0;
    int first = 0;
    for (int i = 0; i < top.size(); i++) {
      if (expected.contains(top.get(i))) {
        hits++;
        if (first == 0) {
          first = i + 1;
        }
      }
    }
    return new Metric(hits, (double) hits / expected.size(), first == 0 ? 0 : 1.0 / first);
  }

  record Hit(String id, double score) {}
  record FusedHit(String id, double score, Integer keywordRank, Integer denseRank) {}
  record Metric(int found, double recall, double reciprocalRank) {}
}
