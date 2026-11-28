package site.cxykk.rag;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import site.cxykk.rag.SampleLibrary.Section;

@Repository
class LibraryIndex {
  private static final String SECTION_COLUMNS =
      "document_id, format, document_title, section_number, title, content, source_url";
  private final JdbcTemplate jdbc;

  LibraryIndex(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  List<Section> read(String documentId) {
    return jdbc.query("""
        SELECT %s FROM library_section
        WHERE (CAST(? AS text) IS NULL OR document_id = ?)
        ORDER BY document_id, section_number
        """.formatted(SECTION_COLUMNS), (row, unused) -> section(row), documentId, documentId);
  }

  @Transactional
  public List<Section> save(List<Section> sections, List<float[]> vectors, String documentId) {
    if (sections.size() != vectors.size()) {
      throw new IllegalStateException("片段与向量的数量不一致");
    }
    for (int i = 0; i < sections.size(); i++) {
      Section section = sections.get(i);
      jdbc.update("""
          INSERT INTO library_section
            (document_id, format, document_title, section_number, title, content, source_url, embedding)
          VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS vector))
          ON CONFLICT (document_id, section_number) DO UPDATE
          SET format = EXCLUDED.format, document_title = EXCLUDED.document_title,
              title = EXCLUDED.title, content = EXCLUDED.content,
              source_url = EXCLUDED.source_url, embedding = EXCLUDED.embedding
          """, section.documentId(), section.format(), section.documentTitle(), section.sectionNumber(),
          section.title(), section.content(), section.sourceUrl(), Arrays.toString(vectors.get(i)));
    }
    return read(documentId);
  }

  List<Hit> search(String documentId, float[] query) {
    String vector = Arrays.toString(query);
    return jdbc.query("""
        SELECT %s, 1 - (embedding <=> CAST(? AS vector)) AS similarity
        FROM library_section
        WHERE (CAST(? AS text) IS NULL OR document_id = ?)
        ORDER BY embedding <=> CAST(? AS vector), document_id, section_number
        LIMIT 2
        """.formatted(SECTION_COLUMNS), (row, unused) -> new Hit(section(row),
        row.getDouble("similarity")), vector, documentId, documentId, vector);
  }

  boolean hasSections(String documentId) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        SELECT EXISTS (SELECT 1 FROM library_section
          WHERE (CAST(? AS text) IS NULL OR document_id = ?))
        """, Boolean.class, documentId, documentId));
  }

  private static Section section(ResultSet row) throws SQLException {
    return new Section(row.getString("document_id"), row.getString("format"),
        row.getString("document_title"), row.getInt("section_number"), row.getString("title"),
        row.getString("content"), row.getString("source_url"));
  }

  record Hit(Section section, double similarity) {}
}
