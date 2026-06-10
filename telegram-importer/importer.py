import argparse
import asyncio
import base64
import subprocess
from pathlib import Path
import requests
from telethon.tl.types import MessageMediaDocument
from common import (
    BACKEND_URL,
    CHAT_ID,
    chat_ref,
    IMPORT_LIMIT_PER_RUN,
    IMPORT_STOP_AFTER_IMPORTED_HITS,
    IMPORT_TOKEN,
    VIDEO_DIR,
    client,
    db,
    is_imported,
    mark_imported,
    safe_file_name,
    OLLAMA_URL,
    OLLAMA_MODEL,
)

ALLOWED_CATEGORIES = {"Мемы", "Места", "Люди", "Быт", "Еда", "Другое"}
FALLBACK_TAGS = "мемы"


def normalize_category(value: str | None) -> str:
    if not value:
        return "Другое"

    clean = str(value).strip()
    if clean in ALLOWED_CATEGORIES:
        return clean

    lower = clean.lower()

    if any(word in lower for word in ["мем", "прикол", "смеш", "реакц", "коллаж", "нарез"]):
        return "Мемы"
    if any(word in lower for word in ["мурино", "мытищи", "платформа", "улица", "станция", "город", "мест"]):
        return "Места"
    if any(word in lower for word in ["человек", "люди", "парень", "девушка", "мужик", "мужчина", "женщина"]):
        return "Люди"
    if any(word in lower for word in ["еда", "молоко", "молочное", "напит", "кух", "бутыл"]):
        return "Еда"
    if any(word in lower for word in ["общага", "баня", "дом", "комната", "быт", "диван"]):
        return "Быт"

    return "Другое"


def normalize_tags(value: str | None) -> str:
    if not value:
        return FALLBACK_TAGS

    parts = [
        item.strip().lower()
        for item in str(value).replace(";", ",").split(",")
        if item.strip()
    ]

    result = []
    for tag in parts:
        if tag not in result:
            result.append(tag)

    return ", ".join(result[:8]) if result else FALLBACK_TAGS


def get_video_meta(message):
    if not message or not message.media:
        return None

    if message.video:
        duration = None
        try:
            duration = int(getattr(message.video, "duration", 0) or 0)
        except Exception:
            duration = None

        original_name = None
        try:
            original_name = message.file.name
        except Exception:
            pass

        return {
            "duration": duration,
            "original_name": original_name or f"telegram_{message.id}.mp4"
        }

    if isinstance(message.media, MessageMediaDocument):
        mime = getattr(message.file, "mime_type", "") or ""
        if mime.startswith("video/"):
            duration = None
            try:
                duration = int(getattr(message.file, "duration", 0) or 0)
            except Exception:
                duration = None

            original_name = getattr(message.file, "name", None) or f"telegram_{message.id}.mp4"
            return {
                "duration": duration,
                "original_name": original_name
            }

    return None


def make_preview(video_path: Path, message_id: int) -> str | None:
    if not video_path.exists() or video_path.stat().st_size <= 0:
        return None

    preview_name = f"preview_{message_id}.jpg"
    preview_path = VIDEO_DIR / preview_name

    if preview_path.exists() and preview_path.stat().st_size > 0:
        return preview_name

    cmd = [
        "ffmpeg", "-y",
        "-ss", "00:00:01",
        "-i", str(video_path),
        "-frames:v", "1",
        "-q:v", "3",
        str(preview_path),
    ]

    try:
        result = subprocess.run(
            cmd,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            text=True,
            timeout=30,
        )

        if result.returncode != 0:
            print(f"Preview failed for {video_path}: {result.stderr[-500:]}")
            return None

        return preview_name if preview_path.exists() and preview_path.stat().st_size > 0 else None

    except Exception as e:
        print(f"Preview exception for {video_path}: {type(e).__name__}: {e}")
        return None


def fallback_meta(message_id: int | str):
    return {
        "title": f"Видео #{message_id}",
        "category": "Мемы",
        "tags": FALLBACK_TAGS
    }


def clean_ai_description(value: str | None) -> str:
    if not value:
        return ""

    text = str(value).strip()
    text = text.replace("\n", " ")
    text = " ".join(text.split())

    # Иногда модель возвращает кавычки или куски инструкции.
    text = text.strip(" .\"'«»")

    forbidden_fragments = [
        "Мемы, Места, Люди, Быт, Еда, Другое",
        "category =",
        "Список из",
        "Верни строго",
        "JSON",
    ]

    if any(fragment.lower() in text.lower() for fragment in forbidden_fragments):
        return ""

    return text[:300]


def describe_preview(preview_path: Path, message_id: int | str) -> str:
    try:
        image_base64 = base64.b64encode(preview_path.read_bytes()).decode("utf-8")

        prompt = """
Опиши изображение коротко и конкретно.

Правила:
- Не возвращай JSON.
- Не перечисляй категории.
- Не повторяй инструкцию.
- Ответь одним предложением на русском языке.
- Максимум 25 слов.
- Опиши только то, что реально видно на изображении.
"""

        response = requests.post(
            f"{OLLAMA_URL}/api/generate",
            json={
                "model": OLLAMA_MODEL,
                "prompt": prompt,
                "images": [image_base64],
                "stream": False
            },
            timeout=120
        )
        response.raise_for_status()

        raw = response.json().get("response", "").strip()
        print("OLLAMA RAW RESPONSE:", raw[:1000])
        return clean_ai_description(raw)

    except Exception as e:
        print(f"AI description failed for {preview_path.name}: {type(e).__name__}: {e}")
        return ""


def contains_any(text: str, words: list[str]) -> bool:
    lower = text.lower()
    return any(word.lower() in lower for word in words)


def make_title_from_description(description: str, message_id: int | str) -> str:
    clean = clean_ai_description(description)

    if not clean:
        return f"Видео #{message_id}"

    lower = clean.lower()

    # Если модель ответила на английском, делаем короткое русское название.
    if any(marker in lower for marker in ["the image", "shows", "features", "man", "woman", "people", "couch", "room"]):
        if any(word in lower for word in ["couch", "sofa", "room", "curtains"]):
            return "Люди в комнате"
        if any(word in lower for word in ["station", "train", "platform"]):
            return "Сцена на платформе"
        if any(word in lower for word in ["collage", "text", "screenshot", "cartoon"]):
            return "Мемная нарезка"
        if any(word in lower for word in ["man", "woman", "people", "men"]):
            return "Видео с людьми"
        return f"Видео #{message_id}"

    clean = clean.strip(" .\"'«»")
    if len(clean) < 3:
        return f"Видео #{message_id}"

    if len(clean) > 60:
        clean = clean[:57].rstrip() + "..."

    return clean[0].upper() + clean[1:]


def classify_by_description(description: str, message_id: int | str):
    text = description.lower()

    tags = ["мемы"]
    category = "Мемы"

    rules = [
        {
            "category": "Места",
            "tags": ["платформа"],
            "words": ["платформа", "станция", "электричка", "поезд", "метро", "перрон", "рельсы", "вокзал"]
        },
        {
            "category": "Места",
            "tags": ["мурино"],
            "words": ["мурино"]
        },
        {
            "category": "Места",
            "tags": ["мытищи"],
            "words": ["мытищи"]
        },
        {
            "category": "Быт",
            "tags": ["общага"],
            "words": ["общага", "общежитие", "комната", "кровать", "диван", "кухня", "коридор", "шторы", "окно"]
        },
        {
            "category": "Быт",
            "tags": ["баня"],
            "words": ["баня", "сауна", "парилка", "полотенце"]
        },
        {
            "category": "Еда",
            "tags": ["молочное"],
            "words": ["молоко", "молочное", "кефир", "йогурт", "творог", "сыр", "еда", "напиток", "бутылка"]
        },
        {
            "category": "Люди",
            "tags": ["люди"],
            "words": ["человек", "люди", "парень", "мужчина", "девушка", "женщина", "двое", "сидят", "лицо"]
        },
        {
            "category": "Мемы",
            "tags": ["мем-нарезка"],
            "words": ["коллаж", "нарезка", "текст", "субтитры", "мем", "картинка", "скриншот", "маска", "костюм"]
        },
        {
            "category": "Мемы",
            "tags": ["плохое качество"],
            "words": ["размыто", "размытый", "пиксель", "плохое качество", "низкое качество", "темное", "зернистое"]
        },
    ]

    for rule in rules:
        if contains_any(text, rule["words"]):
            category = rule["category"]
            for tag in rule["tags"]:
                if tag not in tags:
                    tags.append(tag)

    english_rules = [
        ("couch", "Быт", "общага"),
        ("sofa", "Быт", "общага"),
        ("room", "Быт", "общага"),
        ("curtains", "Быт", "общага"),
        ("window", "Быт", "общага"),
        ("train", "Места", "платформа"),
        ("station", "Места", "платформа"),
        ("platform", "Места", "платформа"),
        ("bottle", "Еда", "молочное"),
        ("food", "Еда", "молочное"),
        ("milk", "Еда", "молочное"),
        ("man", "Люди", "люди"),
        ("men", "Люди", "люди"),
        ("woman", "Люди", "люди"),
        ("people", "Люди", "люди"),
        ("collage", "Мемы", "мем-нарезка"),
        ("text", "Мемы", "мем-нарезка"),
        ("screenshot", "Мемы", "мем-нарезка"),
        ("cartoon", "Мемы", "мем-нарезка"),
        ("mask", "Мемы", "мем-нарезка"),
        ("blurry", "Мемы", "плохое качество"),
    ]

    for word, cat, tag in english_rules:
        if word in text:
            category = cat
            if tag not in tags:
                tags.append(tag)

    return {
        "title": f"Видео #{message_id}",
        "category": normalize_category(category),
        "tags": normalize_tags(", ".join(tags))
    }


def analyze_preview(preview_file_name: str | None, message_id: int | str):
    if not preview_file_name:
        return fallback_meta(message_id)

    preview_path = VIDEO_DIR / preview_file_name
    if not preview_path.exists():
        return fallback_meta(message_id)

    description = describe_preview(preview_path, message_id)
    return classify_by_description(description, message_id)


def analyze_existing_items(items: list[dict]):
    result = []

    for item in items:
        video_id = item.get("id")
        preview_file_name = item.get("previewFileName")
        message_id = item.get("telegramMessageId") or video_id or "без id"

        try:
            ai_meta = analyze_preview(preview_file_name, message_id)
            result.append({
                "id": int(video_id),
                "caption": ai_meta["title"],
                "category": ai_meta["category"],
                "tags": ai_meta["tags"],
            })
        except Exception as e:
            print(f"Existing AI analysis failed for {video_id}: {type(e).__name__}: {e}")

    return {"status": "done", "analyzed": len(result), "videos": result}


def send_to_backend(
        message_id,
        stored_file_name,
        original_name,
        source_chat_id,
        size_bytes,
        duration,
        preview_file_name,
        title,
        category,
        tags,
):
    url = f"{BACKEND_URL}/internal"
    payload = {
        "telegramMessageId": int(message_id),
        "storedFileName": stored_file_name,
        "originalFileName": original_name,
        "sourceChatId": str(source_chat_id),
        "sizeBytes": int(size_bytes or 0),
        "durationSec": duration,
        "previewFileName": preview_file_name,
        "caption": title,
        "category": category,
        "tags": tags,
    }
    headers = {"X-Import-Token": IMPORT_TOKEN}
    r = requests.post(url, json=payload, headers=headers, timeout=60)
    r.raise_for_status()
    return r.json()


async def run_import(limit=None, mode="incremental"):
    entity_ref = chat_ref()
    max_limit = int(limit or IMPORT_LIMIT_PER_RUN)
    conn = db()
    c = client()

    downloaded = 0
    skipped = 0
    registered = 0
    imported_hits_in_row = 0
    previewed = 0
    errors = []

    async with c:
        entity = await c.get_entity(entity_ref)
        async for msg in c.iter_messages(entity, limit=max_limit):
            meta = get_video_meta(msg)
            if not meta:
                continue

            if is_imported(conn, msg.id):
                skipped += 1
                imported_hits_in_row += 1
                if mode == "incremental" and imported_hits_in_row >= IMPORT_STOP_AFTER_IMPORTED_HITS:
                    break
                continue

            imported_hits_in_row = 0
            stored_name = safe_file_name(msg.id, meta["original_name"])
            file_path = VIDEO_DIR / stored_name

            try:
                if not file_path.exists() or file_path.stat().st_size <= 0:
                    print(f"Downloading Telegram message {msg.id} -> {file_path}")
                    await msg.download_media(file=str(file_path))
                    downloaded += 1
                else:
                    print(f"File already exists: {file_path}")

                preview_name = make_preview(file_path, msg.id)
                if preview_name:
                    previewed += 1

                ai_meta = analyze_preview(preview_name, msg.id)
                size = file_path.stat().st_size if file_path.exists() else 0

                result = send_to_backend(
                    message_id=msg.id,
                    stored_file_name=stored_name,
                    original_name=meta["original_name"],
                    source_chat_id=CHAT_ID,
                    size_bytes=size,
                    duration=meta["duration"],
                    preview_file_name=preview_name,
                    title=ai_meta["title"],
                    category=ai_meta["category"],
                    tags=ai_meta["tags"],
                )

                mark_imported(conn, msg.id, stored_name)
                registered += 1
                print(f"Registered {msg.id}: {result}")

            except Exception as e:
                err = f"message {msg.id}: {type(e).__name__}: {e}"
                print("ERROR", err)
                errors.append(err)

    return {
        "status": "done",
        "mode": mode,
        "limit": max_limit,
        "downloaded": downloaded,
        "registered": registered,
        "skipped": skipped,
        "previewed": previewed,
        "errors": errors[:20],
        "errorsCount": len(errors),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=None)
    parser.add_argument("--mode", choices=["incremental", "full"], default="incremental")
    args = parser.parse_args()
    result = asyncio.run(run_import(args.limit, args.mode))
    print(result)


if __name__ == "__main__":
    main()
