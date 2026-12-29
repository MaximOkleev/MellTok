"""Offline tests. PostgreSQL execution is replaced by a recording stub."""
import importlib.util
import json
import ast
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("labels", Path(__file__).with_name("label-catalog.py"))
labels = importlib.util.module_from_spec(spec)
spec.loader.exec_module(labels)


def reviewed(n):
    return dict(storedFileName=f"tg_{n}.mp4", fileHash=f"{n:064x}",
                category="Мемы", tags="мемы, реакция", confidence=0.72)


class LabelsTest(unittest.TestCase):
    def test_topic_names_agree_across_services(self):
        root = Path(__file__).resolve().parents[1]

        def declaration(path, variable):
            tree = ast.parse((root / path).read_text(encoding="utf-8"))
            return next(node.value for node in tree.body if isinstance(node, ast.Assign)
                        and getattr(node.targets[0], "id", None) == variable)

        prompts = declaration("video-search/topics.py", "PROMPTS")
        self.assertEqual(labels.TOPICS, {key.value for key in prompts.keys})
        choices = declaration("telegram-importer/topic_inference.py", "CHOICES")
        self.assertEqual(labels.TOPICS | {"Другое"}, set(ast.literal_eval(choices.args[0].args[1])))
        ui = (root / "web/src/studio/categories.ts").read_text(encoding="utf-8")
        self.assertEqual(labels.TOPICS, set(re.findall("'([^']+)'", ui.split("interestTopics = [")[1].split("]")[0])))
        normalizer = (root / "backend/src/main/kotlin/com/melltok/service/MetadataNormalizer.kt").read_text(encoding="utf-8")
        names = normalizer.split("val categories = listOf(")[1].split(")")[0]
        self.assertEqual(labels.TOPICS | {"Другое"}, set(re.findall('"([^"]+)"', names)))

    def test_strict_input(self):
        labels.validate([reviewed(1)])
        for invalid in (dict(confidence=float("nan")), dict(confidence=.44), dict(confidence=True),
                        dict(storedFileName="../tg_1.mp4"), dict(tags="видео"), dict(category="Другое"),
                        dict(fileHash="hash"), dict(extra="x"), dict(tags="tags';drop table videos;--")):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                labels.validate([reviewed(1) | invalid])
        for key in ("storedFileName", "fileHash"):
            with self.assertRaises(ValueError):
                labels.validate([reviewed(1), reviewed(2) | {key: reviewed(1)[key]}])

    def test_retry_after_transport_failure(self):
        with patch.object(subprocess, "check_output", side_effect=[subprocess.TimeoutExpired("docker", 45), b"1\n"]) as call:
            with patch.object(labels.time, "sleep"):
                self.assertEqual([1], labels.postgres("SELECT 1", retries=1))
            self.assertEqual(call.call_args_list[0], call.call_args_list[1])

    def test_dry_run_resume_and_rollback_only_touch_matching_rows(self):
        batches = []
        with tempfile.TemporaryDirectory() as work, patch.object(labels, "BACKUPS", Path(work)):
            path = Path(work) / "input.json"
            path.write_bytes(labels.encode([reviewed(i) for i in range(1, 13)]))

            def execute(cmd, cwd, input, timeout):
                sql = input.decode()
                self.assertIn("video_ai_jobs", sql)
                self.assertIn("processing_status = 'READY'", sql)
                if "BEGIN READ ONLY" in sql:
                    self.assertNotIn("UPDATE videos", sql)
                    if "clock_timestamp()" in sql:
                        return b"\n".join(labels.encode({"id": i}) for i in range(1, 13))
                    eligible = range(6, 13) if "xmin" in sql else range(1, 6)
                    return b"\n".join(labels.encode(i) for i in eligible)
                self.assertIn("UPDATE videos", sql)
                self.assertTrue(list(Path(work).glob("labels-*")), "journal must precede writes")
                rows = json.loads(bytes.fromhex(sql.split("decode('")[1].split("'")[0]))
                batches.append([r["id"] for r in rows])
                return b"\n".join(labels.encode(r["id"]) for r in rows)

            def invoke(*args):
                with patch.object(sys, "argv", ["labels", *map(str, args), "--pause", "0"]):
                    labels.main()

            with patch.object(subprocess, "check_output", side_effect=execute):
                invoke(path)
                self.assertFalse(batches)
                self.assertFalse(list(Path(work).glob("labels-*")))
                invoke(path, "--apply", "--max-batches", 1)
                self.assertEqual([[1, 2, 3, 4, 5]], batches)
                journal = next(Path(work).glob("labels-*"))
                invoke("--resume", journal, "--apply")
                self.assertEqual([[6, 7, 8, 9, 10], [11, 12]], batches[1:])
                invoke("--rollback", journal)
                self.assertEqual(3, len(batches))
                invoke("--rollback", journal, "--apply")
                self.assertEqual([[1, 2, 3, 4, 5]], batches[3:])
                journal.write_text('{"rows":[],"sha256":"wrong"}')
                with self.assertRaises(ValueError):
                    invoke("--resume", journal, "--apply")


if __name__ == "__main__":
    unittest.main()
