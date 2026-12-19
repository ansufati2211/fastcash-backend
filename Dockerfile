# =====================================================================
#  Backend unificado FastCash (C1 y C2 en una sola app).
#  Construir:  docker build -t fastcash-backend .
#  Ejecutar:   ver docker-compose.servidor.yml (servidor) o docker-compose.yml (local)
#  Ninguna credencial aqui: todo llega por variables de entorno (.env.example).
# =====================================================================

# Etapa 1: compilacion
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Opcional: CA extra para redes que inspeccionan HTTPS (antivirus/proxy). En el
# servidor NO hace falta. Uso: docker build --secret id=ca_extra,src=ca.pem .
# Solo afecta a esta etapa de compilacion; no llega a la imagen final.
RUN --mount=type=secret,id=ca_extra \
    if [ -s /run/secrets/ca_extra ]; then \
      cp /run/secrets/ca_extra /usr/local/share/ca-certificates/ca_extra.crt && update-ca-certificates >/dev/null && \
      keytool -importcert -noprompt -cacerts -storepass changeit -alias ca_extra -file /run/secrets/ca_extra >/dev/null; \
    fi

# Primero solo lo necesario para bajar dependencias (se cachea si no cambia el pom)
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline

COPY src src
RUN ./mvnw -q -B clean package -DskipTests

# Etapa 2: ejecucion (solo el JRE y el .jar)
FROM eclipse-temurin:21-jre
WORKDIR /app

# Usuario sin privilegios
RUN groupadd --system fastcash && useradd --system --gid fastcash --no-create-home fastcash
COPY --from=build /app/target/*.jar app.jar
USER fastcash

# Memoria de la JVM (unos 320 MB de heap). Se puede cambiar con la variable JAVA_OPTS.
#  -Xmx320m       heap maximo
#  MaxMetaspace   limita las clases cargadas (Spring + Hibernate caben en ~110 MB)
#  Xss512k        pila por hilo (Tomcat tiene hasta 50 hilos)
#  SerialGC       el recolector que menos memoria usa con 1-2 CPU
ENV JAVA_OPTS="-Xms96m -Xmx320m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENV PORT=8080
EXPOSE 8080

# exec: java recibe las senales de parada (docker stop) directamente
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
