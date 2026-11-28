package site.cxykk.rag;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import site.cxykk.rag.HybridSearch.Passage;

final class GroundedAnswer {
  private GroundedAnswer() {}

  static Result verify(List<Field> fields, List<Passage> context, Draft draft) {
    var facts = new ArrayList<Citation>();
    for (Field field : fields) {
      for (Rule rule : field.rules()) {
        context.stream().filter(passage -> passage.id().equals(rule.sourceId()))
            .filter(passage -> passage.content().lines().anyMatch(line -> line.equals(rule.quote())))
            .findFirst().ifPresent(passage -> facts.add(new Citation(field.name(), rule.value(), rule.quote(),
                passage.id(), passage.title(), passage.url())));
      }
    }

    var checks = new ArrayList<Check>();
    Set<Citation> matched = new HashSet<>();
    for (Claim claim : draft.claims()) {
      var source = context.stream().filter(passage -> passage.id().equals(claim.sourceId())).findFirst();
      if (source.isEmpty()) {
        checks.add(new Check(claim, "unknown-source"));
        continue;
      }
      String quote = claim.quote().strip();
      if (quote.isEmpty() || !source.get().content().contains(quote)) {
        checks.add(new Check(claim, "quote-mismatch"));
        continue;
      }
      var match = facts.stream().filter(fact -> fact.field().equals(claim.field()))
          .filter(fact -> fact.sourceId().equals(claim.sourceId()) && fact.quote().equals(quote)).findFirst();
      checks.add(new Check(claim, match.isPresent() ? "verified" : "unsupported-field"));
      match.ifPresent(matched::add);
    }

    List<FieldResult> fieldResults = fields.stream().map(field -> {
      var citations = facts.stream().filter(fact -> fact.field().equals(field.name())).toList();
      long distinctValues = citations.stream().map(Citation::value).distinct().count();
      String status = distinctValues == 0 ? "missing" : distinctValues > 1 ? "conflict" : "supported";
      var lines = citations.stream().map(citation ->
          new AnswerLine(citation, matched.contains(citation) ? "model-quote" : "source-fallback")).toList();
      return new FieldResult(field.name(), status, lines);
    }).toList();

    long missing = fieldResults.stream().filter(field -> field.status().equals("missing")).count();
    String status = fieldResults.stream().anyMatch(field -> field.status().equals("conflict")) ? "conflict"
        : missing == fields.size() ? "insufficient" : missing > 0 ? "partial" : "answered";
    return new Result(status, fieldResults, List.copyOf(checks));
  }

  record Rule(String sourceId, String value, String quote) {}
  record Field(String name, List<Rule> rules) {}
  record Draft(String status, List<Claim> claims) {}
  record Claim(String field, String sourceId, String quote) {}
  record Check(Claim claim, String outcome) {}
  record Citation(String field, String value, String quote, String sourceId, String title, String url) {}
  record AnswerLine(Citation citation, String origin) {}
  record FieldResult(String field, String status, List<AnswerLine> lines) {}
  record Result(String status, List<FieldResult> fields, List<Check> checks) {}
}
