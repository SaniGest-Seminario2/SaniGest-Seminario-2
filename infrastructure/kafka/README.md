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
