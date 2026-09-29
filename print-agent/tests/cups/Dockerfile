# A throwaway cupsd for the print agent's tests (label printers plan, decided question 20): two
# raw queues on stub backends, listening on 127.0.0.1:$CUPS_PORT only. Never shipped. Built once
# per build host under one tag (taldro-test-cups:local) and reused: the layers are cached, and
# every run's container is removed when it ends.
FROM debian:trixie-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends cups-daemon cups-client \
 && rm -rf /var/lib/apt/lists/*
COPY backend/taldro-ok backend/taldro-fail /usr/lib/cups/backend/
RUN chmod 0755 /usr/lib/cups/backend/taldro-ok /usr/lib/cups/backend/taldro-fail
COPY entrypoint.sh /entrypoint.sh
RUN chmod 0755 /entrypoint.sh
ENTRYPOINT ["/entrypoint.sh"]
