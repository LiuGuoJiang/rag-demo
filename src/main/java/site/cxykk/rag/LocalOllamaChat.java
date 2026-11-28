package site.cxykk.rag;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
final class LocalOllamaChat {
  private final RestClient client;
  private final String model;

  LocalOllamaChat(@Value("${spring.ai.ollama.base-url}") String baseUrl,
                  @Value("${spring.ai.ollama.chat.options.model}") String model) {
    var transport = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    transport.setReadTimeout(Duration.ofSeconds(90));
    client = RestClient.builder().baseUrl(baseUrl).requestFactory(transport).build();
    this.model = model;
  }

  String model() {
    return model;
  }

  String complete(String system, String input, Map<String, Object> schema, int maxTokens) {
    var request = new LinkedHashMap<String, Object>();
    request.put("model", model);
    request.put("stream", false);
    if (!schema.isEmpty()) {
      request.put("format", schema);
    }
    request.put("messages", List.of(Map.of("role", "system", "content", system),
        Map.of("role", "user", "content", input)));
    request.put("options", Map.of("temperature", 0, "seed", 42, "num_predict", maxTokens));
    var reply = client.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(request)
        .retrieve().body(ChatReply.class);
    if (reply == null || reply.message() == null || reply.message().content() == null) {
      throw new IllegalStateException("Ollama chat returned no content");
    }
    return reply.message().content();
  }

  record ChatReply(Message message) {}
  record Message(String content) {}
}
