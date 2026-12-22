-- ForgeCore V004: pgvector knowledge retrieval when the vector extension is available.
-- Plain PostgreSQL/local development still migrates cleanly in text-only mode.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'vector') THEN
    CREATE EXTENSION IF NOT EXISTS vector;
    EXECUTE 'ALTER TABLE forgecore.fc_knowledge_chunk ADD COLUMN IF NOT EXISTS embedding vector';
    EXECUTE 'ALTER TABLE forgecore.fc_knowledge_chunk ADD COLUMN IF NOT EXISTS embedding_model varchar(120)';
    EXECUTE 'ALTER TABLE forgecore.fc_knowledge_chunk ADD COLUMN IF NOT EXISTS embedding_dimension integer';
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fc_knowledge_chunk_embedding_dimension_check') THEN
      EXECUTE 'ALTER TABLE forgecore.fc_knowledge_chunk ADD CONSTRAINT fc_knowledge_chunk_embedding_dimension_check CHECK (embedding_dimension IS NULL OR embedding_dimension > 0)';
    END IF;
    RAISE NOTICE 'pgvector enabled for ForgeCore knowledge chunks';
  ELSE
    RAISE NOTICE 'pgvector extension is unavailable; ForgeCore knowledge runs in text-only mode';
  END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_fc_knowledge_chunk_fts ON forgecore.fc_knowledge_chunk USING GIN (to_tsvector('simple', content));
