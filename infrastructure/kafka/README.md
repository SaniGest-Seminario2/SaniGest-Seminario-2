# Kafka

Docker Compose incluye un broker Apache Kafka en modo KRaft para desarrollo, con datos persistentes en el volumen `kafka-data`. Para iniciarlo:

```sh
docker compose up -d kafka
```

Los servicios dentro de Compose pueden conectarse a `kafka:19092`. Las aplicaciones en la máquina anfitriona pueden conectarse a `localhost:9092`; el puerto se puede cambiar con `KAFKA_PORT` en `.env`. El acceso usa PLAINTEXT, sin autenticación ni cifrado, y esta configuración de un solo nodo está destinada al desarrollo local.

Para comprobar la conexión y listar los topics:

```sh
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 --list
```

## Topics

El servicio `kafka-init` crea los topics de forma explícita e idempotente (`--if-not-exists`) y termina. Se ejecuta con `docker compose up -d kafka-init`, o junto al resto del stack.

| Topic | Productor | Particiones | Retención | Notas |
|---|---|---|---|---|
| `company.invitation.delivery.v1` | Company Service (Outbox Publisher) | 3 | 7 días | Transporta tokens cifrados: restringirlo al consumidor autorizado (ver `docs/company-outbox-publisher.md`). |

En producción hace falta además:

- TLS y SASL.
- ACLs por topic.
- `auto.create.topics.enable=false`.
- `replication.factor >= 3` y `min.insync.replicas >= 2`, para que `acks=all` ofrezca durabilidad real.
