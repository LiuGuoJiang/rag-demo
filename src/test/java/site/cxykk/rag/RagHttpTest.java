package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=${RAG_TEST_DB_URL}",
    "spring.datasource.username=rag",
    "spring.datasource.password=${RAG_DB_PASSWORD:rag-demo-local}"
})
@EnabledIfEnvironmentVariable(named = "RAG_TEST_DB_URL", matches = ".+")
class RagHttpTest {
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @LocalServerPort int port;
  @MockitoBean EmbeddingModel embeddings;
  @MockitoBean ChatModel chat;

  @BeforeEach
  void clearTestDatabase() {
    jdbc.execute("TRUNCATE library_section, handbook_page");
  }

  @Test
  void importsIdempotentlyAndUsesTheFirstDatabaseHitAsContext() throws Exception {
    assertThat(jdbc.queryForObject("SELECT count(*) FROM library_section", Integer.class)).isZero();
    assertThat(ask("")).extracting(HttpResponse::statusCode).isEqualTo(400);
    assertThat(ask("报销单被退回怎么办？")).extracting(HttpResponse::statusCode).isEqualTo(409);

    when(embeddings.embed(anyList())).thenReturn(List.of(vector(0), vector(1), vector(2)));
    when(embeddings.embed(anyString())).thenReturn(vector(1));
    when(chat.call(anyString())).thenReturn("打开原单并重新提交。");

    assertThat(post("/api/index", "").statusCode()).isEqualTo(200);
    assertThat(post("/api/index", "").statusCode()).isEqualTo(200);
    assertThat(jdbc.queryForList("SELECT vector_dims(embedding) FROM library_section ORDER BY section_number", Integer.class))
        .containsExactly(1024, 1024, 1024);

    var response = ask("报销单被退回怎么办？");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"sourcePage\":2", "打开原单并重新提交。");
    verify(chat).call(org.mockito.ArgumentMatchers.contains("重新提交沿用原报销单编号"));
  }

  @Test
  void servesMixedDocumentsAndKeepsTheLegacyQueryPdfOnly() throws Exception {
    when(embeddings.embed(anyList())).thenReturn(IntStream.range(0, 7)
        .mapToObj(RagHttpTest::vector).toList());
    when(chat.call(anyString())).thenReturn("请看命中的条款。");
    assertThat(post("/api/library/ask", "{\"question\":\"流程？\"}").statusCode()).isEqualTo(409);
    var imported = post("/api/library", "");
    assertThat(imported.statusCode()).isEqualTo(200);
    assertThat(imported.body()).contains("PDF", "Markdown", "HTML");
    assertThat(post("/api/library", "").body()).isEqualTo(imported.body());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM library_section", Integer.class)).isEqualTo(7);
    assertThat(jdbc.queryForObject("""
        SELECT count(*) FROM library_section WHERE section_number = 1
        """, Integer.class)).isEqualTo(3);

    when(embeddings.embed(anyString())).thenReturn(vector(3));
    assertThat(post("/api/library/ask", "{\"question\":\"付款凭证？\"}").body())
        .contains("/sources/receipt-policy#section-1");
    verify(chat).call(org.mockito.ArgumentMatchers.contains("实际支付金额"));

    when(embeddings.embed(anyString())).thenReturn(vector(5));
    assertThat(post("/api/library/ask", "{\"question\":\"预支款有余额？\"}").body())
        .contains("/samples/travel-faq.html#return-balance");
    verify(chat).call(org.mockito.ArgumentMatchers.contains("转回公司财务账户"));
    assertThat(ask("报销流程？").body()).contains("\"sourcePage\"").doesNotContain("预支款", "Markdown");

    try (var client = HttpClient.newHttpClient()) {
      var source = client.send(HttpRequest.newBuilder(URI.create(
          "http://localhost:" + port + "/sources/receipt-policy")).build(), HttpResponse.BodyHandlers.ofString());
      assertThat(source.statusCode()).isEqualTo(200);
      assertThat(source.body()).contains("id=\"section-1\"", "缺少付款凭证");
    }
  }

  @Test
  void migratesExistingPdfRowsWithoutOverwritingUpdatedContent() {
    jdbc.update("""
        INSERT INTO handbook_page (page, title, content, embedding)
        VALUES (2, '旧手册标题', '已有 PDF 内容', CAST(? AS vector))
        """, java.util.Arrays.toString(vector(1)));
    var schema = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));

    schema.execute(dataSource);
    assertThat(jdbc.queryForObject("SELECT source_url FROM library_section", String.class))
        .isEqualTo("/expense-handbook.pdf#page=2");
    assertThat(jdbc.queryForObject("SELECT content FROM library_section", String.class))
        .isEqualTo("已有 PDF 内容");

    jdbc.update("UPDATE library_section SET content = '新内容'");
    schema.execute(dataSource);
    assertThat(jdbc.queryForObject("SELECT content FROM library_section", String.class)).isEqualTo("新内容");
  }

  private HttpResponse<String> ask(String question) throws Exception {
    return post("/api/ask", "{\"question\":\"" + question + "\"}");
  }

  private HttpResponse<String> post(String path, String body) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body))
          .build();
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }

  private static float[] vector(int dimension) {
    float[] vector = new float[1024];
    vector[dimension] = 1;
    return vector;
  }
}
