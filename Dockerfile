FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY lib/ lib/
COPY backend/src/ backend/src/
RUN javac -encoding UTF-8 -cp "lib/*" -d out backend/src/helix/*.java

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/out/ out/
COPY --from=build /app/lib/ lib/
COPY database/ database/
COPY frontend/ frontend/
ENV HELIX_HOST=0.0.0.0 HELIX_AI_ADAPTER=helix.LlmStudyAi
EXPOSE 10000
CMD ["sh", "-c", "exec java -cp 'out:.:lib/*' helix.Main \"${PORT:-10000}\" data frontend"]
