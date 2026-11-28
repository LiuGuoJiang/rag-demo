CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS handbook_page (
  page integer PRIMARY KEY,
  title text NOT NULL,
  content text NOT NULL,
  embedding vector(1024) NOT NULL
);

CREATE TABLE IF NOT EXISTS library_section (
  document_id text NOT NULL,
  section_number integer NOT NULL CHECK (section_number > 0),
  format text NOT NULL CHECK (format IN ('PDF', 'Markdown', 'HTML')),
  document_title text NOT NULL,
  title text NOT NULL,
  content text NOT NULL,
  source_url text NOT NULL,
  embedding vector(1024) NOT NULL,
  PRIMARY KEY (document_id, section_number)
);

-- Preserve PDF sections saved by v0.1.0. Existing v0.2 entries take precedence.
INSERT INTO library_section
  (document_id, section_number, format, document_title, title, content, source_url, embedding)
SELECT 'expense-handbook', page, 'PDF', '报销操作手册', title, content,
  '/expense-handbook.pdf#page=' || page, embedding
FROM handbook_page
ON CONFLICT (document_id, section_number) DO NOTHING;
