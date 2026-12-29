-- À exécuter une fois sur une base existante (create_tables.sql ne sert qu'à la première création).
ALTER TABLE video_jobs DROP CONSTRAINT IF EXISTS video_jobs_filename_key;
CREATE INDEX IF NOT EXISTS idx_video_jobs_status_created ON video_jobs (status, created_at);
