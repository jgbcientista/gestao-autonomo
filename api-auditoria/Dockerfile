# Build stage
FROM maven:3.9-eclipse-temurin-24-alpine AS build

WORKDIR /app

# Copiar arquivos de configuração do Maven
COPY pom.xml .
COPY mvnw .
COPY .mvn .mvn

# Baixar dependências (cache layer)
RUN mvn dependency:go-offline -B

# Copiar código fonte
COPY src ./src

# Build da aplicação
RUN mvn package -DskipTests -B

# Production stage
FROM eclipse-temurin:24-jre-alpine

WORKDIR /app

# Copiar JAR do build
COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

# O netty-tcnative embutido no grpc-netty-shaded é glibc e dá SIGSEGV no Alpine (musl):
# força o TLS do próprio JDK no canal gRPC com o peer do Fabric.
ENTRYPOINT ["java", "-Dio.grpc.netty.shaded.io.netty.handler.ssl.noOpenSsl=true", "-jar", "app.jar"]
