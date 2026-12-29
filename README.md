# video-orchestrator (Java 25 / Spring Boot 4)

API d'upload MP4 et de service HLS, adossée à PostgreSQL. Même flux et mêmes endpoints que la version Go.

## Flux

1. `POST /jobs` : l'API écrit le MP4 dans `UPLOAD_DIR` sous le nom `{id}.mp4` (renommage atomique) et crée un job `PENDING`.
2. `video_segmenter` (C) détecte le fichier et écrit `STREAMS_DIR/{id}/{id}.m3u8` et les segments `.ts`.
3. `StreamsWatcher` détecte la playlist et passe le job en `DONE`.
4. `StaleJobReaper` passe en `FAILED` les jobs restés `PENDING` plus de `PENDING_TIMEOUT` (1 h par défaut).

L'ancien mode (file de jobs, `JobHandler`, retries) est conservé mais désactivé : `video.orchestrator.enabled=true` pour le réactiver.

## Endpoints

| Méthode | Chemin | Réponse |
|---|---|---|
| POST | `/jobs` (multipart, champ `file`, `.mp4`, 2 Go max) | 201 `{job_id, filename}` |
| GET | `/jobs/{id}` | 200 `{job_id, filename, status}` / 404 |
| GET | `/jobs/{id}/download` | zip `.m3u8` + `.ts` (409 si le job n'est pas terminé) |
| GET | `/streams/video/{id}/{filename}` | fichier HLS (`.m3u8`, `.ts`) |

Erreurs au format `{"error": "..."}`.

## Configuration

| Variable | Défaut |
|---|---|
| `UPLOAD_DIR` | `${java.io.tmpdir}/video-orchestrator/uploads` |
| `STREAMS_DIR` | `${java.io.tmpdir}/video-orchestrator/streams` |
| `PENDING_TIMEOUT` | `1h` |
| `MANAGEMENT_PORT` | `9091` (Actuator, ne pas publier) |
| `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | voir `application.yml` |

## Monitoring

`/actuator/prometheus` est servi sur le port de gestion (9091), pas sur le port de l'API.

```bash
docker compose --profile monitoring up -d
```

Prometheus : http://localhost:9090 (cibles, alertes) · Grafana : http://localhost:3000 (admin / `GRAFANA_ADMIN_PASSWORD`, `admin` par défaut), dashboard « video-orchestrator (Java) » provisionné.

Métriques métier : `video_jobs{status}`, `video_jobs_submitted_total`, `video_jobs_completed_total`. HTTP, pool Hikari et JVM viennent d'Actuator.

## Base de données existante

`create_tables.sql` ne s'exécute qu'à la première création. Sur une base existante :

```bash
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d video_jobs_db -f -' < sql/migrations/001_filename_not_unique.sql
```

## Tests

```bash
./mvnw verify
```
