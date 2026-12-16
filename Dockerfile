# 빌드 결과(jar)는 CPU 종류와 무관하므로 빌드는 항상 실행 중인 컴퓨터의 플랫폼에서 한다.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
# 의존성을 먼저 받아 두면 소스만 바뀐 빌드에서 다시 받지 않는다.
RUN ./gradlew --no-daemon dependencies --configuration runtimeClasspath
COPY src/main src/main
# 테스트는 CI에서 따로 돌린다.
RUN ./gradlew --no-daemon bootJar && mv build/libs/*.jar app.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S -G app app
COPY --from=build /workspace/app.jar app.jar
USER app
EXPOSE 8080
# 힙은 컨테이너 메모리 한도의 60%까지만 쓴다. 메모리가 바닥나면 멈춘 채 남지 않고 종료해 재시작되게 한다.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
