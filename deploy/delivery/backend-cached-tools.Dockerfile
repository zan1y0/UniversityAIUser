# Extract installed runtime tools from a locally built project backend image.
# The previous application and its filesystem layers stay in the build stage.
FROM university-ai-backend:cdn-ready AS tools
USER root
RUN mkdir -p /runtime \
    && cp --parents /usr/bin/curl /usr/bin/ffmpeg /usr/bin/ffprobe /runtime \
    && ldd /usr/bin/curl /usr/bin/ffmpeg /usr/bin/ffprobe \
        | awk '$2 == "=>" && $3 ~ /^\// { print $3 }' | sort -u \
        | xargs -r cp -L --parents -t /runtime

FROM eclipse-temurin:17-jre-jammy
RUN --mount=type=bind,from=tools,source=/runtime,target=/runtime \
    set -e; cp /runtime/usr/bin/* /usr/bin/ \
    && for path in /runtime/lib/x86_64-linux-gnu /runtime/usr/lib/x86_64-linux-gnu; do \
         if [ -d "$path" ]; then cp -an "$path"/. /usr/lib/x86_64-linux-gnu/; fi; \
       done \
    && curl --version && ffmpeg -version && ffprobe -version \
    && groupadd --gid 10001 app && useradd --uid 10001 --gid app app \
    && mkdir -p /app/private-files && chown -R app:app /app
WORKDIR /app
COPY app.jar app.jar
USER app
ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]
