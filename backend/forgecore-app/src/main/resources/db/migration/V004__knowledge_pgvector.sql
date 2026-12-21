-- ForgeCore V004: pgvector knowledge retrieval (no fixed embedding dimension in V1)
CREATE EXTENSION IF NOT EXISTS vector;
ALTER TABLE forgecore.fc_knowledge_chunk
  ADD COLUMN embedding vector,
  ADD COLUMN embedding_model varchar(120),
  ADD COLUMN embedding_dimension integer,
  ADD CONSTRAINT fc_knowledge_chunk_embedding_dimension_check CHECK (embedding_dimension IS NULL OR embedding_dimension > 0);
CREATE INDEX idx_fc_knowledge_chunk_fts ON forgecore.fc_knowledge_chunk USING GIN (to_tsvector('simple', content));
-- HNSW/IVFFlat index is added only after the approved embedding model dimension and load profile are measured.
