package site.cxykk.rag;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

final class ContextPacking {
  private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

  private ContextPacking() {}

  static Packed pack(List<Item> items, int limit, boolean dedup, List<String> expected) {
    var seen = new HashSet<String>();
    var decisions = new ArrayList<Decision>();
    var includedEvidence = new HashSet<String>();
    var context = new StringBuilder();
    int used = 0;
    for (Item item : items) {
      String formatted = "[%s] %s\n%s\n%s\n\n".formatted(item.id(), item.title(), item.content(), item.url());
      int length = formatted.codePointCount(0, formatted.length());
      String key = SPACES.matcher(Normalizer.normalize(item.content(), Normalizer.Form.NFKC)).replaceAll(" ").strip();
      String outcome;
      if (dedup && seen.contains(key)) {
        outcome = "duplicate";
      } else if (length > limit - used) {
        outcome = "budget";
      } else {
        outcome = "included";
        context.append(formatted);
        used += length;
        seen.add(key);
        includedEvidence.add(item.originalId());
      }
      decisions.add(new Decision(item.id(), length, outcome));
    }
    return new Packed(limit, dedup, used, List.copyOf(decisions),
        expected.stream().filter(id -> !includedEvidence.contains(id)).toList(), context.toString());
  }

  record Item(String id, String originalId, String title, String content, String url) {}
  record Decision(String id, int codePoints, String outcome) {}
  record Packed(int limit, boolean dedup, int used, List<Decision> decisions, List<String> missing, String context) {}
}
