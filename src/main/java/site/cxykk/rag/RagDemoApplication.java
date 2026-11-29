package site.cxykk.rag;

import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import site.cxykk.rag.HandbookPdf.Page;
import site.cxykk.rag.LibraryIndex.Hit;
import site.cxykk.rag.SampleLibrary.Section;

import static site.cxykk.rag.SampleLibrary.HANDBOOK_ID;

@SpringBootApplication
@RestController
public class RagDemoApplication {
  private static final Logger LOG = LoggerFactory.getLogger(RagDemoApplication.class);
  private final LibraryIndex library;
  private final EmbeddingModel embeddings;
  private final ChatModel chat;
  private final String chatModel;

  RagDemoApplication(LibraryIndex library, EmbeddingModel embeddings, ChatModel chat,
                     @Value("${spring.ai.ollama.chat.options.model}") String chatModel) {
    this.library = library;
    this.embeddings = embeddings;
    this.chat = chat;
    this.chatModel = chatModel;
  }

  public static void main(String[] args) {
    SpringApplication.run(RagDemoApplication.class, args);
  }

  @GetMapping("/api/library")
  List<Section> indexLibrary() {
    return library.read(null);
  }

  @PostMapping("/api/library")
  List<Section> importLibrary() throws IOException {
    return embedAndSave(SampleLibrary.readAll(), null);
  }

  @PostMapping("/api/library/ask")
  LibraryAnswer askLibrary(@RequestBody Question request, @RequestAttribute(QueryTrace.ATTRIBUTE) String requestId) {
    return answer(request, null, requestId);
  }

  @GetMapping(value = "/sources/receipt-policy", produces = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8")
  String readMarkdown() throws IOException {
    return SampleLibrary.markdownPreview();
  }

  @GetMapping("/api/index")
  List<Page> index() {
    return asPages(library.read(HANDBOOK_ID));
  }

  @PostMapping("/api/index")
  List<Page> importHandbook() throws IOException {
    return asPages(embedAndSave(SampleLibrary.readHandbook(), HANDBOOK_ID));
  }

  @PostMapping("/api/ask")
  Answer ask(@RequestBody Question request, @RequestAttribute(QueryTrace.ATTRIBUTE) String requestId) {
    LibraryAnswer result = answer(request, HANDBOOK_ID, requestId);
    List<PdfHit> hits = result.hits().stream().map(hit -> new PdfHit(hit.section().sectionNumber(),
        hit.section().title(), hit.section().content(), hit.similarity())).toList();
    return new Answer(result.answer(), hits, result.source().sectionNumber(),
        result.retrievalMillis(), result.totalMillis());
  }

  private List<Section> embedAndSave(List<Section> sections, String documentId) {
    return library.save(sections, embeddings.embed(sections.stream().map(Section::passage).toList()),
        documentId);
  }

  private static List<Page> asPages(List<Section> sections) {
    return sections.stream()
        .map(section -> new Page(section.sectionNumber(), section.title(), section.content()))
        .toList();
  }

  private LibraryAnswer answer(Question request, String documentId, String requestId) {
    String question = request.question();
    if (question == null || question.isBlank() || question.length() > 200) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 200 字的问题");
    }

    long start = System.nanoTime();
    List<Hit> hits;
    try {
      if (!library.hasSections(documentId)) {
        LOG.info("request_id={} stage=retrieval outcome=empty_index", requestId);
        throw new ResponseStatusException(HttpStatus.CONFLICT, "请先导入资料");
      }
      float[] query = embeddings.embed(HybridSearch.QUERY_PREFIX + question);
      hits = library.search(documentId, query);
    } catch (DataAccessException error) {
      LOG.warn("request_id={} stage=retrieval outcome=error dependency=postgresql error_type={}",
          requestId, error.getClass().getSimpleName());
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "索引查询暂不可用");
    } catch (NonTransientAiException | TransientAiException | RestClientException error) {
      LOG.warn("request_id={} stage=retrieval outcome=error dependency=embedding error_type={}",
          requestId, error.getClass().getSimpleName());
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "查询向量生成失败");
    }
    if (hits.isEmpty()) {
      LOG.info("request_id={} stage=retrieval outcome=no_candidates", requestId);
      throw new ResponseStatusException(HttpStatus.CONFLICT, "当前没有可用资料");
    }

    long retrievalMillis = elapsedMillis(start);
    Section source = hits.getFirst().section();
    LOG.info("request_id={} stage=retrieval outcome=ok candidates={} first_source={}:{} elapsed_ms={}",
        requestId, hits.size(), source.documentId(), source.sectionNumber(), retrievalMillis);
    String answer = generate(question, source, requestId);
    return new LibraryAnswer(answer.strip(), hits, source, retrievalMillis, elapsedMillis(start));
  }

  private String generate(String question, Section source, String requestId) {
    long start = System.nanoTime();
    String answer;
    try {
      answer = chat.call("""
          根据资料，用简短的中文回答问题。
          直接写用户要做的操作。涉及转账时，写清款项转到哪里。
          补上资料中与问题有关的步骤、凭证和条件。只输出回答正文。
          如果整段资料都与问题无关，只回复「这段资料没有说明这个问题」。

          资料：
          %s

          问题：%s
          """.formatted(source.passage(), question));
    } catch (NonTransientAiException | TransientAiException | RestClientException error) {
      LOG.warn("request_id={} stage=generation outcome=error model={} error_type={} elapsed_ms={}",
          requestId, chatModel, error.getClass().getSimpleName(), elapsedMillis(start));
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "回答生成暂不可用");
    }
    if (answer == null || answer.isBlank()) {
      LOG.warn("request_id={} stage=generation outcome=empty model={} elapsed_ms={}",
          requestId, chatModel, elapsedMillis(start));
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "模型没有返回回答");
    }
    LOG.info("request_id={} stage=generation outcome=ok model={} elapsed_ms={}",
        requestId, chatModel, elapsedMillis(start));
    return answer;
  }

  private static long elapsedMillis(long start) {
    return (System.nanoTime() - start) / 1_000_000;
  }

  record Question(String question) {}
  record PdfHit(int page, String title, String content, double similarity) {}
  record Answer(String answer, List<PdfHit> hits, int sourcePage, long retrievalMillis, long totalMillis) {}
  record LibraryAnswer(String answer, List<Hit> hits, Section source, long retrievalMillis, long totalMillis) {}
}
