package site.cxykk.rag;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class Bm25 {
  static final double K1 = 1.2;
  static final double B = 0.75;
  private static final Pattern TERMS = Pattern.compile("\\p{IsHan}+|[a-z0-9]+(?:[-._][a-z0-9]+)*");

  private final List<Document> documents;
  private final Map<String, Integer> documentFrequency = new HashMap<>();
  private final double averageLength;

  Bm25(List<String> passages) {
    documents = passages.stream().map(Bm25::index).toList();
    for (Document document : documents) {
      document.termCounts().keySet().forEach(term -> documentFrequency.merge(term, 1, Integer::sum));
    }
    averageLength = documents.stream().mapToInt(Document::length).average().orElseThrow();
  }

  static List<String> tokenize(String text) {
    String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    var matcher = TERMS.matcher(normalized);
    var tokens = new ArrayList<String>();
    while (matcher.find()) {
      int[] run = matcher.group().codePoints().toArray();
      if (Character.UnicodeScript.of(run[0]) == Character.UnicodeScript.HAN && run.length > 1) {
        for (int i = 0; i < run.length - 1; i++) {
          tokens.add(new String(run, i, 2));
        }
      } else {
        tokens.add(matcher.group());
      }
    }
    return tokens;
  }

  static List<String> queryTerms(String query) {
    return List.copyOf(new LinkedHashSet<>(tokenize(query)));
  }

  double score(int index, List<String> queryTerms) {
    Document document = documents.get(index);
    double scale = K1 * (1 - B + B * document.length() / averageLength);
    double score = 0;
    for (String term : queryTerms) {
      int tf = document.termCounts().getOrDefault(term, 0);
      if (tf > 0) {
        int df = documentFrequency.get(term);
        double idf = Math.log1p((documents.size() - df + 0.5) / (df + 0.5));
        score += idf * tf * (K1 + 1) / (tf + scale);
      }
    }
    return score;
  }

  private static Document index(String passage) {
    List<String> terms = tokenize(passage);
    var counts = new HashMap<String, Integer>();
    terms.forEach(term -> counts.merge(term, 1, Integer::sum));
    return new Document(terms.size(), counts);
  }

  private record Document(int length, Map<String, Integer> termCounts) {}
}
