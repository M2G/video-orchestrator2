-- Le cleaner cherche les jobs DONE les plus anciens (status + updated_at) :
-- sans cet index, la requête parcourt toute la table.
CREATE INDEX IF NOT EXISTS idx_video_jobs_status_updated ON video_jobs (status, updated_at);
