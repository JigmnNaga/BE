# 1. 애플리케이션 빌드
FROM eclipse-temurin:21-jdk AS build

WORKDIR /app

COPY gradlew .
COPY gradle gradle
COPY build.gradle .
COPY settings.gradle .

RUN chmod +x gradlew

COPY src src

RUN ./gradlew clean bootJar --no-daemon


# 2. 애플리케이션 실행
FROM eclipse-temurin:21-jre

WORKDIR /app

# 컨테이너 OS 시각·로그를 KST로 맞춘다 (JVM 기본 시간대는 BackendApplication에서 Asia/Seoul로 고정).
ENV TZ=Asia/Seoul

COPY --from=build /app/build/libs/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]