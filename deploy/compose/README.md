# Local infrastructure (Docker Compose)

```bash
docker compose -f deploy/compose/docker-compose.yml up -d     # start
docker compose -f deploy/compose/docker-compose.yml ps        # status / health
docker compose -f deploy/compose/docker-compose.yml down      # stop (keeps data)
docker compose -f deploy/compose/docker-compose.yml down -v   # stop and WIPE data (re-runs init SQL)
```

| Component | Host port | Memory limit | Notes |
|-----------|-----------|--------------|-------|
| PostgreSQL 17 | 15432 | 512m | db `bms`, schemas `catalog`, `booking`, `payment` |
| Redis 7 | 6379 | 128m | `maxmemory 100mb`, LRU eviction |
| Kafka 4.4 (KRaft) | 9092 | 768m | host: `localhost:9092`; containers: `kafka:29092` |
| Kafka UI | 8090 | 384m | http://localhost:8090 |

## Connecting to Postgres

Each service has its own role (password = role name, local dev only) that can only use its own schema.

```bash
docker exec -it bms-postgres-1 psql -U catalog_svc -d bms
docker exec -it bms-postgres-1 psql -U booking_svc -d bms
docker exec -it bms-postgres-1 psql -U payment_svc -d bms
# admin
docker exec -it bms-postgres-1 psql -U postgres -d bms
```

JDBC URL: `jdbc:postgresql://localhost:15432/bms` with user/password `<name>_svc`.

The init script only runs on an empty volume; after editing it, run `down -v`.
