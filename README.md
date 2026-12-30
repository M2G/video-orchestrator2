# video-orchestrator (Java 25 / Spring Boot 4)

API d'upload MP4 et de service HLS, adossée à PostgreSQL. Même flux et mêmes endpoints que la version Go.

## Flux

1. `POST /jobs` : l'API écrit le MP4 dans `UPLOAD_DIR` sous le nom `{id}.mp4` (renommage atomique) et crée un job `PENDING`.
2. `video_segmenter` (C) détecte le fichier et écrit `STREAMS_DIR/{id}/{id}.m3u8` et les segments `.ts`.
3. `StreamsWatcher` regarde les dossiers des jobs encore en attente et passe le job en `DONE` quand la playlist apparaît.
4. `StaleJobReaper` passe en `FAILED` les jobs restés `PENDING` plus de `PENDING_TIMEOUT` (1 h par défaut).

L'ancien mode (file de jobs, `JobHandler`, retries) a été supprimé : `video_segmenter` traite les fichiers.

L'upload vérifie la signature MP4 du fichier (pas seulement son nom) et accepte au plus `MAX_CONCURRENT_UPLOADS` envois simultanés (4 par défaut) : au-delà, réponse `429` avec `Retry-After`.

## Endpoints

| Méthode | Chemin | Réponse |
|---|---|---|
| POST | `/jobs` (multipart, champ `file`, `.mp4`, 2 Go max) | 201 `{job_id, filename}` |
| GET | `/jobs/{id}` | 200 `{job_id, filename, status}` / 404 |
| GET | `/jobs/{id}/download` | zip `.m3u8` + `.ts` (409 si le job n'est pas terminé) |
| GET | `/streams/video/{id}/{filename}` | fichier HLS (`.m3u8`, `.ts`) |

Erreurs au format `{"error": "..."}`.

**Clé d'API (optionnelle)** : si `API_KEY` est définie, l'en-tête `X-API-Key` est obligatoire sur `/jobs/*` (sinon `401`). Les flux `/streams/*` restent publics, car les lecteurs HLS ne peuvent pas envoyer d'en-tête. Sans `API_KEY`, l'API est ouverte.

## Configuration

| Variable | Défaut |
|---|---|
| `UPLOAD_DIR` | `${java.io.tmpdir}/video-orchestrator/uploads` |
| `STREAMS_DIR` | `${java.io.tmpdir}/video-orchestrator/streams` |
| `PENDING_TIMEOUT` | `1h` |
| `API_KEY` | vide (API ouverte) |
| `MAX_CONCURRENT_UPLOADS` | `4` |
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

## Nettoyage des anciens jobs (cleaner)

Les jobs `DONE` plus vieux que `CLEANER_RETENTION` (7 jours par défaut) sont purgés : leur dossier HLS est déplacé dans `streams/.trash/` et le MP4 d'origine dans `uploads/.trash/` (en `.mp4.del`, pour que le segmenter ne le reprenne pas ; supprimés définitivement après `CLEANER_TRASH_TTL`, 24 h), puis la ligne est supprimée en base.

**Simulation par défaut** : tant que `CLEANER_DRY_RUN=true`, rien n'est supprimé, le cleaner loggue ce qu'il aurait fait (`event=cleanup_dry_run`) et incrémente `video_cleaner_would_delete_total`. Passer à `CLEANER_DRY_RUN=false` pour activer la purge.

Protections : rétention minimale de 1 h, plafond de `CLEANER_MAX_PER_RUN` jobs par passage, passage annulé si plus de `CLEANER_MAX_RATIO` des jobs sont éligibles (`video_cleaner_blocked_total`), jamais de lien symbolique suivi, seulement des jobs `DONE`, verrou Redis (`CLEANER_LOCK=redis`) pour qu'une seule instance purge à la fois. Si Redis est injoignable, rien n'est supprimé.

| Variable | Défaut |
|---|---|
| `CLEANER_ENABLED` | `true` |
| `CLEANER_DRY_RUN` | `true` |
| `CLEANER_RETENTION` | `168h` |
| `CLEANER_INTERVAL` | `PT1H` (format ISO-8601) |
| `CLEANER_MAX_PER_RUN` | `50` |
| `CLEANER_MAX_RATIO` | `0.5` |
| `CLEANER_TRASH_TTL` | `24h` |
| `CLEANER_LOCK` | `local` (en mémoire), `redis` dans le compose |

## JVM et conteneur

L'image tourne avec un utilisateur sans privilèges (uid 10001) et `-XX:MaxRAMPercentage=75` (`JAVA_OPTS`). Le compose limite le backend à 1 Go (`BACKEND_MEM_LIMIT`). Sous Linux, les dossiers `data/uploads` et `data/streams` doivent être accessibles en écriture à l'uid 10001. Les threads virtuels sont activés (`spring.threads.virtual.enabled`).
