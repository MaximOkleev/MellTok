"""Zero-shot topic selection from the same frame embeddings used by search."""
from functools import cached_property

import numpy as np
from evidence import topic_sources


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
    "люди": ("a close up of a person speaking to camera", 0.263),
    "игры": ("a screenshot of a video game with a HUD", 0.262),
    "питомцы": ("a close up of a pet cat or dog indoors", 0.257),
    "город": ("buildings on a city street in daylight", 0.248),
    "природа": ("an outdoor landscape with trees and sky", 0.24),
    "кухня": ("preparing food in a kitchen", 0.25),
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

    def calibrate(self, clips):
        # Normalize prompts independently: e.g. "person" is common in meme edits.
        if len(clips) < 100:
            self.thresholds = None
            self.genre_limits = None
            return
        means = np.stack([frames.mean(axis=0) for frames in clips])
        scores = means @ self.scenes.T
        self.thresholds = np.maximum(0.20, scores.mean(axis=0) + 2.4 * np.maximum(0.01, scores.std(axis=0)))
        # A recognizable setting can be present even when the main genre is comedy.
        genres = (means @ self.queries.T).reshape(len(means), len(PROMPTS), -1).max(axis=2)
        self.genre_limits = np.maximum(0.21, genres.mean(axis=0) + 2.0 * np.maximum(0.01, genres.std(axis=0)))

    def classify(self, frames, parts=()):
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
        scene_votes = frames @ self.scenes.T
        # A scene may occupy just part of a clip. Require two strong frames
        # for transient scenes and retain the original full-clip threshold.
        details = [name for i, (name, (_, threshold)) in enumerate(SCENES.items())
                   if scene_votes[:, i].mean() >= threshold
                   or (scene_votes[:, i] >= threshold + 0.012).sum() >= 2]
        if getattr(self, "thresholds", None) is not None:
            extra = scene_votes.mean(axis=0) - self.thresholds
            details.extend(list(SCENES)[i] for i in np.argsort(-extra)[:2] if extra[i] > 0)
        if getattr(self, "genre_limits", None) is not None:
            strength = similarities.mean(axis=0).max(axis=1) - self.genre_limits
            details.extend(list(PROMPTS)[i].lower() for i in np.argsort(-strength)[:2]
                           if strength[i] > 0 and list(PROMPTS)[i] != "Мемы")
        groups = {"город": "места", "природа": "места", "питомцы": "животные", "кухня": "еда"}
        details.extend(groups[x] for x in tuple(details) if x in groups)
        sources = topic_sources(details, parts)
        support = {tag: sum(tag in labels for labels in sources.values())
                   for labels in sources.values() for tag in labels}
        secondary = sorted(support, key=support.get, reverse=True)
        tags = list(dict.fromkeys([category.lower(), tag, *secondary]))
        return dict(category=category if certain else "Другое",
                    tagSources=sources, reviewNeeded=not certain or gap < 0.035,
                    tags=", ".join(tags[:8]) if certain else ", ".join(["видео", *secondary[:3]]), sceneTags=secondary[:6],
                    confidence=round(min(0.90, 0.45 + gap * 5), 3) if certain else 0.0,
                    score=round(score, 4), margin=round(gap, 4), agreement=round(agreement, 3))
