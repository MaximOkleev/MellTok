FROM python:3.12.16-slim
WORKDIR /app
ENV PYTHONUNBUFFERED=1 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 TOKENIZERS_PARALLELISM=false
COPY requirements.txt .
RUN python -m pip install --no-cache-dir --upgrade pip==26.3.1 \
    && python -m pip install --no-cache-dir -r requirements.txt \
    && python -m pip inspect --local > /app/python-packages.json
COPY licenses/ ./licenses/
COPY *.py ./
CMD ["gunicorn", "-b", "0.0.0.0:8091", "--workers", "1", "--threads", "3", "--timeout", "180", "server:app"]
