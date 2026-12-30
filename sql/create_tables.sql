DROP TABLE IF EXISTS video_jobs CASCADE;

-- filename n'est pas unique : on peut envoyer plusieurs fois le même fichier
CREATE TABLE video_jobs (
                            id BIGSERIAL PRIMARY KEY,
                            filename TEXT NOT NULL,
                            status TEXT NOT NULL,
                            retry_count INT NOT NULL DEFAULT 0,
                            next_retry_at TIMESTAMP NULL,
                            created_at TIMESTAMP NOT NULL DEFAULT now(),
                            updated_at TIMESTAMP NOT NULL DEFAULT now()
);

-- jobs PENDING anciens (reaper) et comptage par statut
CREATE INDEX IF NOT EXISTS idx_video_jobs_status_created ON video_jobs (status, created_at);

-- purge des anciens jobs DONE (cleaner)
CREATE INDEX IF NOT EXISTS idx_video_jobs_status_updated ON video_jobs (status, updated_at);
