FROM python:3.12.16-slim

WORKDIR /app

ENV PYTHONUNBUFFERED=1
ENV PIP_DEFAULT_TIMEOUT=120
ENV PIP_RETRIES=10
ENV PIP_DISABLE_PIP_VERSION_CHECK=1

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .

RUN python -m pip install --upgrade pip==26.3.1 setuptools wheel \
    --index-url https://pypi.org/simple \
    --timeout 120 \
    --retries 10

RUN python -m pip install --no-cache-dir \
    --index-url https://pypi.org/simple \
    --timeout 120 \
    --retries 10 \
    -r requirements.txt \
    && python -m pip inspect --local > /app/python-packages.json

COPY . .

RUN mkdir -p /app/sessions /app/data /videos

CMD ["gunicorn", "--bind", "0.0.0.0:8090", "--workers", "1", "--threads", "4", "--timeout", "900", "server:app"]
