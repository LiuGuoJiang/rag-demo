package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import site.cxykk.rag.HybridSearch.Passage;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

final class ClauseGraph {
  private final List<Edge> edges;
  private final Map<String, List<Edge>> outgoing;

  ClauseGraph(List<Edge> edges, List<Passage> passages) {
    var byId = passages.stream().collect(Collectors.toMap(Passage::id, Function.identity()));
    for (Edge edge : edges) {
      if (!supports(byId.get(edge.from()), edge.fromQuote()) || !supports(byId.get(edge.to()), edge.toQuote())) {
        throw new IllegalArgumentException("条款边缺少有效的原文依据: " + edge.from() + " -> " + edge.to());
      }
    }
    this.edges = List.copyOf(edges);
    outgoing = this.edges.stream().collect(Collectors.groupingBy(Edge::from));
  }

  static ClauseGraph load(List<Passage> passages) throws IOException {
    var file = new ClassPathResource("samples/clause-graph.json").getContentAsString(UTF_8);
    List<Edge> edges = new ObjectMapper().readValue(file, new TypeReference<>() {});
    return new ClauseGraph(edges, passages);
  }

  List<Edge> edges() {
    return edges;
  }

  List<Selection> expand(List<String> ranked, int limit, int maxHops) {
    if (ranked.isEmpty() || limit < 1) {
      return List.of();
    }
    var selected = new LinkedHashMap<String, Selection>();
    var queue = new ArrayList<Selection>();
    var seed = new Selection(ranked.getFirst(), "seed", List.of());
    selected.put(seed.id(), seed);
    queue.add(seed);

    for (int i = 0; i < queue.size() && selected.size() < limit; i++) {
      var current = queue.get(i);
      if (current.path().size() >= maxHops) {
        continue;
      }
      for (Edge edge : outgoing.getOrDefault(current.id(), List.of())) {
        if (!selected.containsKey(edge.to())) {
          var path = new ArrayList<>(current.path());
          path.add(edge);
          var next = new Selection(edge.to(), "graph", List.copyOf(path));
          selected.put(next.id(), next);
          queue.add(next);
        }
        if (selected.size() == limit) {
          break;
        }
      }
    }
    for (String id : ranked) {
      if (selected.size() == limit) {
        break;
      }
      selected.putIfAbsent(id, new Selection(id, "vector-fill", List.of()));
    }
    return List.copyOf(selected.values());
  }

  private static boolean supports(Passage passage, String quote) {
    return passage != null && quote != null && !quote.isBlank() && passage.content().contains(quote);
  }

  record Edge(String from, String to, String relation, String fromQuote, String toQuote) {}
  record Selection(String id, String origin, List<Edge> path) {}
}
