# Kafka

Docker Compose includes an Apache Kafka broker in KRaft mode for development, with persistent data in the `kafka-data` volume. To start it:

```sh
docker compose up -d kafka
```

Services inside Compose can connect to `kafka:19092`. Applications on the host machine can connect to `localhost:9092`; the port can be changed with `KAFKA_PORT` in `.env`. Access uses PLAINTEXT, without authentication or encryption, and this single-node configuration is meant for local development.

To check the connection and list the topics:

```sh
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 --list
```

## Topics

The `kafka-init` service creates the topics explicitly and idempotently (`--if-not-exists`) and exits. It runs with `docker compose up -d kafka-init`, or together with the rest of the stack.

| Topic | Producer | Partitions | Retention | Notes |
|---|---|---|---|---|
| `company.invitation.delivery.v1` | Company Service (Outbox Publisher) | 3 | 7 days | Carries encrypted tokens: restrict it to the authorized consumer (see `docs/company-outbox-publisher.md`). |

Production also needs:

- TLS and SASL.
- ACLs per topic.
- `auto.create.topics.enable=false`.
- `replication.factor >= 3` and `min.insync.replicas >= 2`, so that `acks=all` offers real durability.
