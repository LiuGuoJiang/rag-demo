package site.cxykk.rag;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static site.cxykk.rag.MaintenanceFixtures.TRAVEL;

@Repository
class MaintenanceIndex {
  private static final String VISIBLE = """
      FROM maintenance_chunk c
      JOIN maintenance_document d USING (run_id, document_id)
      JOIN maintenance_run r ON r.id = c.run_id
      WHERE c.run_id = ? AND r.created_at > CURRENT_TIMESTAMP - interval '1 day'
        AND NOT d.withdrawn AND (c.audience = 'PUBLIC' OR ?)
      """;
  private static final String COLUMNS = "c.document_id, c.chunk_key, c.title, c.content, c.audience, d.revision";
  private final JdbcTemplate jdbc;
  private final EmbeddingModel embeddings;

  MaintenanceIndex(JdbcTemplate jdbc, EmbeddingModel embeddings) {
    this.jdbc = jdbc;
    this.embeddings = embeddings;
  }

  @Transactional(rollbackFor = IOException.class)
  public UUID start() throws IOException {
    UUID run = UUID.randomUUID();
    var chunks = MaintenanceFixtures.initial();
    var vectors = embed(chunks);
    jdbc.update("DELETE FROM maintenance_run WHERE created_at <= CURRENT_TIMESTAMP - interval '1 day'");
    jdbc.update("INSERT INTO maintenance_run (id) VALUES (?)", run);
    for (String id : chunks.stream().map(Chunk::documentId).distinct().toList()) {
      jdbc.update("INSERT INTO maintenance_document (run_id, document_id, revision) VALUES (?, ?, 1)", run, id);
    }
    for (int i = 0; i < chunks.size(); i++) {
      save(run, chunks.get(i), vectors.get(i));
    }
    return run;
  }

  @Transactional(rollbackFor = IOException.class)
  public Change publish(UUID run, int targetRevision) throws IOException {
    var revisions = jdbc.query("""
        SELECT d.revision FROM maintenance_document d JOIN maintenance_run r ON r.id = d.run_id
        WHERE d.run_id = ? AND d.document_id = ? AND r.created_at > CURRENT_TIMESTAMP - interval '1 day'
        FOR UPDATE OF d
        """, (row, unused) -> row.getInt("revision"), run, TRAVEL);
    int current = revisions.stream().findFirst().orElseThrow(
        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "实验已失效"));
    if (current == targetRevision) {
      return new Change(current, 0, 0, 0, true);
    }
    if (targetRevision != current + 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "版本顺序不符");
    }

    var old = jdbc.query("""
        SELECT document_id, chunk_key, title, content, audience FROM maintenance_chunk
        WHERE run_id = ? AND document_id = ? ORDER BY chunk_key
        """, (row, unused) -> chunk(row), run, TRAVEL).stream()
        .collect(Collectors.toMap(Chunk::key, Function.identity()));
    List<Chunk> next = targetRevision == 3 ? List.of() : MaintenanceFixtures.revisionTwo();
    var keys = next.stream().map(Chunk::key).collect(Collectors.toSet());
    var changed = next.stream().filter(chunk -> !chunk.equals(old.get(chunk.key()))).toList();
    var removed = old.keySet().stream().filter(key -> !keys.contains(key)).toList();
    var vectors = embed(changed);

    for (int i = 0; i < changed.size(); i++) {
      save(run, changed.get(i), vectors.get(i));
    }
    for (String key : removed) {
      jdbc.update("DELETE FROM maintenance_chunk WHERE run_id = ? AND document_id = ? AND chunk_key = ?", run, TRAVEL, key);
    }
    jdbc.update("""
        UPDATE maintenance_document SET revision = ?, withdrawn = ?
        WHERE run_id = ? AND document_id = ?
        """, targetRevision, targetRevision == 3, run, TRAVEL);
    return new Change(targetRevision, changed.size(), removed.size(), next.size() - changed.size(), false);
  }

  List<Hit> search(UUID run, boolean finance, boolean onlyTravel, String question) {
    String query = Arrays.toString(embeddings.embed(HybridSearch.QUERY_PREFIX + question));
    return jdbc.query("""
        SELECT %s, 1 - (c.embedding <=> CAST(? AS vector)) AS similarity
        %s
          AND (NOT ? OR c.document_id = ?)
        ORDER BY c.embedding <=> CAST(? AS vector), c.document_id, c.chunk_key
        LIMIT 3
        """.formatted(COLUMNS, VISIBLE),
        (row, unused) -> new Hit(source(row), row.getDouble("similarity")), query, run, finance, onlyTravel, TRAVEL, query);
  }

  Source source(UUID run, boolean finance, String id, String key, int revision) {
    return jdbc.query("""
        SELECT %s
        %s
          AND c.document_id = ? AND c.chunk_key = ? AND d.revision = ?
        """.formatted(COLUMNS, VISIBLE), (row, unused) -> source(row), run, finance, id, key, revision).stream()
        .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  private List<float[]> embed(List<Chunk> chunks) {
    if (chunks.isEmpty()) {
      return List.of();
    }
    var vectors = embeddings.embed(chunks.stream().map(chunk -> chunk.title() + "\n" + chunk.content()).toList());
    if (vectors.size() != chunks.size()) {
      throw new IllegalStateException("片段与向量数量不一致");
    }
    return vectors;
  }

  private void save(UUID run, Chunk chunk, float[] vector) {
    jdbc.update("""
        INSERT INTO maintenance_chunk (run_id, document_id, chunk_key, title, content, audience, embedding)
        VALUES (?, ?, ?, ?, ?, ?, CAST(? AS vector))
        ON CONFLICT (run_id, document_id, chunk_key) DO UPDATE SET title = EXCLUDED.title,
            content = EXCLUDED.content, audience = EXCLUDED.audience, embedding = EXCLUDED.embedding
        """, run, chunk.documentId(), chunk.key(), chunk.title(), chunk.content(), chunk.audience(), Arrays.toString(vector));
  }

  private static Chunk chunk(ResultSet row) throws SQLException {
    return new Chunk(row.getString("document_id"), row.getString("chunk_key"), row.getString("title"),
        row.getString("content"), row.getString("audience"));
  }

  private static Source source(ResultSet row) throws SQLException {
    var chunk = chunk(row);
    int revision = row.getInt("revision");
    return new Source(chunk, revision,
        "/api/maintenance-lab/source/" + chunk.documentId() + "/" + chunk.key() + "?revision=" + revision);
  }

  record Chunk(String documentId, String key, String title, String content, String audience) {}
  record Source(Chunk chunk, int revision, String url) {}
  record Hit(Source source, double similarity) {}
  record Change(int revision, int embedded, int removed, int reused, boolean alreadyApplied) {}
}
