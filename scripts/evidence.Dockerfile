FROM melltok-asr:vosk-0.3.45
RUN apt-get update && apt-get install -y --no-install-recommends tesseract-ocr-rus tesseract-ocr-eng tesseract-ocr && rm -rf /var/lib/apt/lists/*
ENV OMP_THREAD_LIMIT=1
ENTRYPOINT ["python", "-B", "/bench/extract-evidence.py"]
