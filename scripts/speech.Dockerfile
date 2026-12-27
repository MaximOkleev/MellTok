# Build from stdin to avoid passing the project, credentials or media as context.
ARG BASE=melltok-telegram-importer:stage11
FROM ${BASE}
RUN python -m pip install --no-cache-dir --disable-pip-version-check vosk==0.3.45
ENV OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
WORKDIR /work
ENTRYPOINT ["python", "-B", "/bench.py"]
