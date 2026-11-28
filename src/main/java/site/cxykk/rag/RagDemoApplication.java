package site.cxykk.rag;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import site.cxykk.rag.HandbookPdf.Page;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@RestController
public class RagDemoApplication {
  private final JdbcTemplate jdbc;
  private final EmbeddingModel embeddings;
  private final ChatModel chat;

  RagDemoApplication(JdbcTemplate jdbc, EmbeddingModel embeddings, ChatModel chat) {
    this.jdbc = jdbc;
    this.embeddings = embeddings;
    this.chat = chat;
  }

  public static void main(String[] args) {
    SpringApplication.run(RagDemoApplication.class, args);
  }

  @GetMapping("/api/index")
  List<Page> index() {
    return jdbc.query("SELECT page, title, content FROM handbook_page ORDER BY page",
        (row, unused) -> new Page(row.getInt("page"), row.getString("title"), row.getString("content")));
  }

  @Transactional
  @PostMapping("/api/index")
  public List<Page> importHandbook() throws IOException {
    List<Page> pages = HandbookPdf.read();
    List<float[]> vectors = embeddings.embed(pages.stream().map(Page::passage).toList());
    for (int index = 0; index < pages.size(); index++) {
      Page page = pages.get(index);
      jdbc.update("""
          INSERT INTO handbook_page (page, title, content, embedding) VALUES (?, ?, ?, CAST(? AS vector))
          ON CONFLICT (page) DO UPDATE
          SET title = EXCLUDED.title, content = EXCLUDED.content, embedding = EXCLUDED.embedding
          """, page.page(), page.title(), page.content(), Arrays.toString(vectors.get(index)));
    }
    return index();
  }

  @PostMapping("/api/ask")
  Answer ask(@RequestBody Question request) {
    String question = request.question();
    if (question == null || question.isBlank() || question.length() > 200) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 200 字的问题");
    }
    if (Boolean.FALSE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM handbook_page)", Boolean.class))) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "请先导入手册");
    }

    long start = System.nanoTime();
    float[] query = embeddings.embed("Instruct: Given a question about an expense policy, retrieve the passage that answers it\nQuery: " + question);
    List<Hit> hits = jdbc.query("""
        SELECT page, title, content, 1 - (embedding <=> CAST(? AS vector)) AS similarity
        FROM handbook_page ORDER BY embedding <=> CAST(? AS vector), page LIMIT 2
        """, (row, unused) -> new Hit(row.getInt("page"), row.getString("title"),
        row.getString("content"), row.getDouble("similarity")), Arrays.toString(query), Arrays.toString(query));
    long retrievalMillis = (System.nanoTime() - start) / 1_000_000;

    Hit source = hits.getFirst();
    String answer = chat.call("""
        你是报销制度助理。只根据给出的资料回答，使用简洁的简体中文。
        保留原资料中的界面名称和关键条件。资料不足时说明资料不足。
        将操作步骤分点列出。不要编写来源链接或引用编号，页面会提供原文入口。

        资料：
        %s
        %s

        问题：%s
        """.formatted(source.title(), source.content(), question));
    if (answer == null || answer.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "模型没有返回回答");
    }
    return new Answer(answer.strip(), hits, source.page(), retrievalMillis,
        (System.nanoTime() - start) / 1_000_000);
  }

  record Question(String question) {}
  record Hit(int page, String title, String content, double similarity) {}
  record Answer(String answer, List<Hit> hits, int sourcePage, long retrievalMillis, long totalMillis) {}
}
