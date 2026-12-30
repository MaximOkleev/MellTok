import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import upload_check as scanner


@unittest.skipUnless(os.name == "posix", "Linux scanner")
class ScannerReadyTest(unittest.TestCase):
    def test_requires_both_databases_and_a_successful_scan(self):
        with tempfile.TemporaryDirectory() as root, patch.object(scanner, "DATABASE", Path(root)), \
                patch.object(scanner.subprocess, "run") as run:
            self.assertFalse(scanner.ready())
            (Path(root) / "main.cvd").touch()
            self.assertFalse(scanner.ready())
            run.assert_not_called()
            (Path(root) / "daily.cld").touch()
            for code, expected in ((2, False), (1, False), (0, True)):
                # clamscan returns 2 on stale signatures with the age flag.
                run.return_value.returncode = code
                self.assertEqual(scanner.ready(), expected)
                args, kwargs = run.call_args
                self.assertIn("--fail-if-cvd-older-than=7", args[0])
                self.assertEqual(65534, kwargs["user"])
                self.assertFalse(Path(args[0][-1]).exists())
            run.side_effect = subprocess.TimeoutExpired("clamscan", 100)
            self.assertFalse(scanner.ready())
