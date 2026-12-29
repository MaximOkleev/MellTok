# Video search distribution

The image includes the installed Python package inventory in
`/app/python-packages.json` (pip inspect), with declared license metadata and
the location of each distribution. Keep the original package directories,
including native libraries and their notices, and the `.dist-info` files.

The service downloads model files separately at runtime. When exporting the
`/models` cache, include this entire directory (`/app/licenses`) with it.
The files are stored unchanged under the local names below. Source paths and
SHA-256 digests are recorded in [models.py](../models.py).

| Local files | Pinned model card | License |
| --- | --- | --- |
| `tokenizer.json`, `dense.safetensors`, `text.onnx` | [sentence-transformers/clip-ViT-B-32-multilingual-v1](https://huggingface.co/sentence-transformers/clip-ViT-B-32-multilingual-v1/blob/58edf8cada9e398793dca955574a48cbb7f18be2/README.md) | [Apache-2.0](Apache-2.0.txt) |
| `vision.onnx` | [Xenova/clip-vit-base-patch32](https://huggingface.co/Xenova/clip-vit-base-patch32/blob/6b7c523703ae26e39be4b03774966f8571c7f523/README.md) | MIT, based on OpenAI CLIP. [Upstream notice](OpenAI-CLIP-MIT.txt) |

License texts from [Apache](https://www.apache.org/licenses/LICENSE-2.0.txt)
and [OpenAI CLIP](https://github.com/openai/CLIP/blob/main/LICENSE).
Recheck the model cards and accompanying notices when updating the revisions.
