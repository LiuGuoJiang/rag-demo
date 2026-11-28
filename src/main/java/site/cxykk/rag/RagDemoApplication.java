package site.cxykk.rag;

import java.io.IOException;
import java.util.List;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import site.cxykk.rag.HandbookPdf.Page;
import site.cxykk.rag.LibraryIndex.Hit;
import site.cxykk.rag.SampleLibrary.Section;

import static site.cxykk.rag.SampleLibrary.HANDBOOK_ID;

@SpringBootApplication
@RestController
public class RagDemoApplication {
  private final LibraryIndex library;
  private final EmbeddingModel embeddings;
  private final ChatModel chat;

  RagDemoApplication(LibraryIndex library, EmbeddingModel embeddings, ChatModel chat) {
    this.library = library;
    this.embeddings = embeddings;
    this.chat = chat;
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
  LibraryAnswer askLibrary(@RequestBody Question request) {
    return answer(request, null);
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
  Answer ask(@RequestBody Question request) {
    LibraryAnswer result = answer(request, HANDBOOK_ID);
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

  private LibraryAnswer answer(Question request, String documentId) {
    String question = request.question();
    if (question == null || question.isBlank() || question.length() > 200) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 200 字的问题");
    }
    if (!library.hasSections(documentId)) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "请先导入资料");
    }

    long start = System.nanoTime();
    float[] query = embeddings.embed("Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: " + question);
    List<Hit> hits = library.search(documentId, query);
    long retrievalMillis = (System.nanoTime() - start) / 1_000_000;

    Section source = hits.getFirst().section();
    String answer = chat.call("""
        根据资料，用简短的中文回答问题。
        直接写用户要做的操作。涉及转账时，写清款项转到哪里。
        补上资料中与问题有关的步骤、凭证和条件。只输出回答正文。
        如果整段资料都与问题无关，只回复「这段资料没有说明这个问题」。

        资料：
        %s

        问题：%s
        """.formatted(source.passage(), question));
    if (answer == null || answer.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "模型没有返回回答");
    }
    return new LibraryAnswer(answer.strip(), hits, source, retrievalMillis,
        (System.nanoTime() - start) / 1_000_000);
  }

  record Question(String question) {}
  record PdfHit(int page, String title, String content, double similarity) {}
  record Answer(String answer, List<PdfHit> hits, int sourcePage, long retrievalMillis, long totalMillis) {}
  record LibraryAnswer(String answer, List<Hit> hits, Section source, long retrievalMillis, long totalMillis) {}
}
