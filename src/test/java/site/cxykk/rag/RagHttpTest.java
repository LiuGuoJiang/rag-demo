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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=${RAG_TEST_DB_URL}",
    "spring.datasource.username=rag",
    "spring.datasource.password=${RAG_DB_PASSWORD:rag-demo-local}"
})
@EnabledIfEnvironmentVariable(named = "RAG_TEST_DB_URL", matches = ".+")
class RagHttpTest {
  @Autowired JdbcTemplate jdbc;
  @LocalServerPort int port;
  @MockitoBean EmbeddingModel embeddings;
  @MockitoBean ChatModel chat;

  @Test
  void importsIdempotentlyAndUsesTheFirstDatabaseHitAsContext() throws Exception {
    assertThat(jdbc.queryForObject("SELECT count(*) FROM handbook_page", Integer.class)).isZero();
    assertThat(ask("")).extracting(HttpResponse::statusCode).isEqualTo(400);
    assertThat(ask("报销单被退回怎么办？")).extracting(HttpResponse::statusCode).isEqualTo(409);

    when(embeddings.embed(anyList())).thenReturn(List.of(vector(0), vector(1), vector(2)));
    when(embeddings.embed(anyString())).thenReturn(vector(1));
    when(chat.call(anyString())).thenReturn("打开原单并重新提交。");

    assertThat(post("/api/index", "").statusCode()).isEqualTo(200);
    assertThat(post("/api/index", "").statusCode()).isEqualTo(200);
    assertThat(jdbc.queryForList("SELECT vector_dims(embedding) FROM handbook_page ORDER BY page", Integer.class))
        .containsExactly(1024, 1024, 1024);

    var response = ask("报销单被退回怎么办？");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"sourcePage\":2", "打开原单并重新提交。");
    verify(chat).call(org.mockito.ArgumentMatchers.contains("重新提交沿用原报销单编号"));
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
