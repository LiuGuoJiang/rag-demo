package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import site.cxykk.rag.ClauseGraph.Edge;
import site.cxykk.rag.ClauseGraph.Selection;
import site.cxykk.rag.HybridSearch.Passage;

@RestController
class GraphRagLab {
  static final int TOP_K = 3;
  static final int MAX_HOPS = 2;
  static final String PROMPT = """
      根据给出的报销资料回答问题。对于每个子问，从资料正文里照抄能回答它的原句。
      每条引用填 sourceId 和 quote。sourceId 只填该段开头方括号内的数字，quote 只填原句。
      不要把标题、编号或问题本身抄进引文，也不要编写资料里没有的内容。
      只摘有直接依据的子问。有依据返回 answered，完全查不到时返回 insufficient 和空引用。
      """;
  private static final int MAX_TOKENS = 480;
  private static final Map<String, String> STRING = Map.of("type", "string");
  private static final Map<String, Object> SCHEMA = Map.of(
      "type", "object", "properties", Map.of(
          "status", Map.of("type", "string", "enum", List.of("answered", "insufficient")),
          "citations", Map.of("type", "array", "maxItems", 6, "items", Map.of(
              "type", "object", "properties", Map.of(
                  "sourceId", Map.of("type", "string", "enum", List.of("1", "2", "3")), "quote", STRING),
              "required", List.of("sourceId", "quote"), "additionalProperties", false))),
      "required", List.of("status", "citations"), "additionalProperties", false);

  private final EmbeddingModel embeddings;
  private final String embeddingModel;
  private final LocalOllamaChat chat;
  private Corpus corpus;

  GraphRagLab(EmbeddingModel embeddings, @Value("${spring.ai.ollama.embedding.options.model}") String embeddingModel,
              LocalOllamaChat chat) {
    this.embeddings = embeddings;
    this.embeddingModel = embeddingModel;
    this.chat = chat;
  }

  @GetMapping("/api/graph-rag-lab")
  Setup setup() throws IOException {
    var current = corpus();
    return new Setup(embeddingModel, chat.model(), current.search().dimensions(), TOP_K, MAX_HOPS, PROMPT,
        MAX_TOKENS, current.search().passages(), current.graph().edges());
  }

  @PostMapping("/api/graph-rag-lab")
  Sample run(@RequestBody Question request) throws IOException {
    String question = request.question();
    if (question == null || question.isBlank() || question.length() > 500) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 500 字的问题");
    }

    var current = corpus();
    var vector = current.search().embedQueries(List.of(question)).getFirst();
    var dense = current.search().dense(vector);
    var ranked = dense.stream().map(HybridRanking.Hit::id).toList();
    var plain = ranked.stream().limit(TOP_K).toList();
    var expanded = current.graph().expand(ranked, TOP_K, MAX_HOPS);
    var grouped = expanded.stream().map(Selection::id).toList();
    return new Sample(question, dense, new Answer(plain, draft(question, plain, current.passages())),
        new Answer(grouped, draft(question, grouped, current.passages())), expanded);
  }

  private synchronized Corpus corpus() throws IOException {
    if (corpus == null) {
      var search = new HybridSearch(embeddings);
      var graph = ClauseGraph.load(search.passages());
      var passages = search.passages().stream().collect(Collectors.toUnmodifiableMap(Passage::id, Function.identity()));
      corpus = new Corpus(search, graph, passages);
    }
    return corpus;
  }

  private String draft(String question, List<String> ids, Map<String, Passage> passages) {
    var evidence = new ArrayList<String>();
    for (int i = 0; i < ids.size(); i++) {
      evidence.add("[" + (i + 1) + "]\n" + passages.get(ids.get(i)).content());
    }
    return chat.complete(PROMPT, "问题\n" + question + "\n\n资料\n" + String.join("\n\n", evidence), SCHEMA, MAX_TOKENS);
  }

  record Question(String question) {}
  record Answer(List<String> candidates, String rawDraft) {}
  record Sample(String question, List<HybridRanking.Hit> vectorRanks, Answer vector, Answer graph, List<Selection> graphPaths) {}
  record Setup(String embeddingModel, String chatModel, int dimensions, int topK, int maxHops, String prompt,
               int maxTokens, List<Passage> passages, List<Edge> edges) {}
  private record Corpus(HybridSearch search, ClauseGraph graph, Map<String, Passage> passages) {}
}
