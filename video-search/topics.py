"""Zero-shot topic selection from the same frame embeddings used by search."""
from functools import cached_property

import numpy as np


# Multiple descriptions per topic avoid relying on a single ambiguous label.
PROMPTS = {
    "Мемы": {"мем": "a funny internet meme with big text captions", "реакция": "a reaction meme with cutout faces and jokes in Russian"},
    "Люди": {"портрет": "a portrait of a person", "разговор": "a person speaking in an interview or a podcast"},
    "Места": {"природа": "a scenic outdoor landscape in nature", "город": "travel footage of streets and city architecture"},
    "Быт": {"дом": "household chores at home", "интерьер": "interior of a living room or bedroom"},
    "Еда": {"блюдо": "a close-up of a dish of food", "готовка": "cooking a meal in the kitchen"},
    "Игры": {"геймплей": "a video game gameplay screenshot", "игра": "playing a computer game on a screen"},
    "Животные": {"питомцы": "a cute pet cat or dog", "животное": "a close-up of a wild animal"},
    "Транспорт": {"авто": "a video of a car driving", "поездка": "a train or bus in motion"},
    "Спорт": {"матч": "a football or basketball match", "тренировка": "an athlete training at the gym"},
    "Музыка": {"концерт": "a singer performing live at a concert", "инструмент": "a musician playing a musical instrument"},
}

# Scene tags can be more informative than the main genre. Each prompt has a
# separate conservative threshold: raw similarities vary between prompts.
SCENES = {
    "школа": ("a school classroom with desks and a chalkboard", 0.238),
    "учёба": ("classmates during an exam in a classroom", 0.282),
    "быт": ("a person in a bedroom with a bed", 0.276),
    "магазин": ("a supermarket with shelves of products", 0.262),
    "транспорт": ("a meme about cars and driving on the road", 0.281),
    "спорт": ("a meme about soccer with a football", 0.278),
    "еда": ("a meme about eating food at the table", 0.289),
    "животные": ("a funny dog or cat meme", 0.266),
    "места": ("a person standing outside on a city street", 0.264),
    "зима": ("outside in the snow in winter", 0.244),
    "кино": ("a scene from a movie", 0.267),
    "лес": ("trees in a green forest", 0.233),
    "телефон": ("looking at a mobile phone in hand", 0.265),
}


class Topics:
    def __init__(self, encoder):
        self.encoder = encoder

    @cached_property
    def queries(self):
        return np.stack([self.encoder.query(q) for prompts in PROMPTS.values() for q in prompts.values()])

    @cached_property
    def scenes(self):
        return np.stack([self.encoder.query(q) for q, _ in SCENES.values()])

    def classify(self, frames):
        similarities = (frames @ self.queries.T).reshape(len(frames), len(PROMPTS), -1)
        votes = similarities.max(axis=2)
        scores = votes.mean(axis=0)
        best, second = np.argsort(-scores)[:2]
        score = float(scores[best])
        gap = float(scores[best] - scores[second])
        agreement = float(np.mean(votes.argmax(axis=1) == best))
        category = list(PROMPTS)[best]
        tag = list(PROMPTS[category])[int(similarities[:, best].mean(axis=0).argmax())]
        # Similarities are not probabilities. Reject weak, ambiguous and transient matches.
        certain = score >= 0.225 and gap >= 0.012 and agreement >= 0.6
        scene_scores = frames.mean(axis=0) @ self.scenes.T
        details = [name for (name, (_, threshold)), value in zip(SCENES.items(), scene_scores)
                   if value >= threshold]
        tags = list(dict.fromkeys([category.lower(), tag, *details]))
        return dict(category=category if certain else "Другое",
                    tags=", ".join(tags[:6]) if certain else "видео",
                    confidence=round(min(0.90, 0.45 + gap * 5), 3) if certain else 0.0,
                    score=round(score, 4), margin=round(gap, 4), agreement=round(agreement, 3))
