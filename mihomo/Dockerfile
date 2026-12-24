FROM metacubex/mihomo@sha256:7f176a7a6d3f7b6a96aef3c3c811962c58e95e2508f30f6d5fc4a1d9f5936c40 AS engine
FROM python:3.15.3-slim-bookworm@sha256:d774b04182cb28e408cc2857045ca7de23fcd4e813e901ea7c7038c0f43c8017 AS core
COPY --from=engine /mihomo /usr/local/bin/mihomo
RUN install -d -m 0700 -o 10001 -g 10001 /data
COPY --from=engine --chown=10001:10001 /root/.config/mihomo/ /data/
ENV HOME=/data SAFE_PATHS=/opt/dashboard PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
COPY manager.py /app/manager.py
COPY web/ /app/web/
USER 10001:10001
ENTRYPOINT ["python", "/app/manager.py"]

FROM core AS dashboard
USER root
ADD --checksum=sha256:fc9da9bdeebfad817584379cb955d38188417a961e3ba2f0a345de1cdf9b0b1e https://github.com/MetaCubeX/metacubexd/releases/download/v1.281.1/compressed-dist.tgz /tmp/metacubexd.tgz
RUN mkdir -p /opt/dashboard && tar -xzf /tmp/metacubexd.tgz -C /opt/dashboard \
    && printf '%s\n' 'window.__METACUBEXD_CONFIG__ = { defaultBackendURL: window.location.origin, githubToken: "" };' > /opt/dashboard/config.js \
    && test -s /opt/dashboard/index.html && chmod -R a+rX /opt/dashboard && rm /tmp/metacubexd.tgz
USER 10001:10001
