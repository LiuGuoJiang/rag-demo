CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS handbook_page (
  page integer PRIMARY KEY,
  title text NOT NULL,
  content text NOT NULL,
  embedding vector(1024) NOT NULL
);
