"""Fetch only pinned model artifacts, verify before use and publish atomically."""
from hashlib import file_digest
from pathlib import Path
from shutil import copyfileobj
from urllib.request import urlopen

TEXT = "https://huggingface.co/sentence-transformers/clip-ViT-B-32-multilingual-v1/resolve/58edf8cada9e398793dca955574a48cbb7f18be2"
VISION = "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/6b7c523703ae26e39be4b03774966f8571c7f523"
FILES = {
    "tokenizer.json": (TEXT + "/tokenizer.json", "5b4e1a8171c81dfd666ae40265b9530c6e0b3d53923fe8ac493dcc84229adf81"),
    "dense.safetensors": (TEXT + "/2_Dense/model.safetensors", "d12568dc7300970a4d3dbb49068ad16cd89b99840b74b026f8e48071e9414f74"),
    "text.onnx": (TEXT + "/onnx/model_quint8_avx2.onnx", "fbc8fbeaa5237d96bd1bf430057c70d34de8334a463e933a5faa305f6caeed9c"),
    "vision.onnx": (VISION + "/onnx/vision_model.onnx", "fd6e1402a588279d1723c7534d4bcba5bc0b14b47dfab0e46f8c47b8270d7d40"),
}


def valid(path, digest):
    if not path.is_file():
        return False
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest() == digest


def prepare(folder=Path("/models"), *, with_vision=True):
    for name, (url, digest) in FILES.items():
        if name == "vision.onnx" and not with_vision:
            continue
        path = folder / name
        if valid(path, digest):
            continue
        temp = path.with_suffix(".part")
        with urlopen(url, timeout=90) as response, temp.open("wb") as stream:
            copyfileobj(response, stream)
        if not valid(temp, digest):
            raise ValueError(f"Invalid digest for {name}")
        temp.replace(path)
