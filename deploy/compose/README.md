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

## Log stack (opt-in: Elasticsearch, Kibana, Filebeat)

```bash
docker compose -f deploy/compose/docker-compose.yml --profile observability up -d --wait postgres redis kafka filebeat   # Filebeat pulls in the other two
docker compose -f deploy/compose/docker-compose.yml --profile observability stop elasticsearch kibana filebeat   # stop only these
```

| Component | Host port | Memory limit |
|-----------|-----------|--------------|
| Elasticsearch 9.5 | 127.0.0.1:9200 | 1g (heap 512m) |
| Kibana 9.5 | http://localhost:5601 | 1g |
| Filebeat | none | 128m |

Name the services as shown: without names Kafka UI starts too, and together they do not fit in Docker's 3.8 GB.
Stop the log stack before load tests or `./gradlew test`. Starting it takes about 70 s.

Filebeat tails `build/load-tests/api-gateway.log` and `*-service.log` (the files `load-tests/stack.sh` writes)
into `bms-logs-YYYY.MM.dd`. In Kibana: dashboard **BMS overview**, saved searches **Booking journey** and
**Errors and warnings**. New lines appear after about 10 s.
Services started with `bootRun` print to the terminal, so they are not collected; use `load-tests/stack.sh start`.
That script also touches the log files every 2 s: Docker Desktop does not tell a container that a Mac file has grown while a
process holds it open, so without this Filebeat sees new lines only after the services stop. No security, so ports are loopback only.
`./gradlew clean` of the root `build/` directory would remove the mounted folder: restart `filebeat` after it.

**Follow one booking:** run `GATEWAY_URL=http://localhost:8088 ./scripts/demo-flow.sh`, open **Booking journey**, and paste the
printed `traceId : "..."` or `bookingId : "..."` into the search bar.

Nothing deletes old logs. To clear them: `curl -X DELETE 'localhost:9200/bms-logs-2026.12.24'` (one index per day).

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
