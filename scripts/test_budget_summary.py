"""Small offline regression cases for the stage 39 reporting conventions."""
import json
from pathlib import Path
import runpy
import tempfile
import unittest

report = runpy.run_path(str(Path(__file__).with_name("budget-summary.py")))


class BudgetSummaryTest(unittest.TestCase):
    def test_nearest_rank(self):
        self.assertEqual(report["stats"](range(1, 21))["p95"], 19)

    def test_attempts_and_gaps(self):
        with tempfile.TemporaryDirectory() as path:
            folder = Path(path)
            (folder / "http.csv").write_text(
                "epoch,phase,action,status,ms,bytes\n"
                "1,offline-1-5,scan_busy,400,200,100\n"
                "2,offline-1-5,upload,200,900,100\n"
                "22,offline-2-5,range,206,800,400\n"
                "24,online-3-5,job,200,100,100\n"
                "47,online-3-5,logout,204,10,0\n")
            (folder / "limits.json").write_text(json.dumps({
                "containers": {"backend": {"memory": 1024**2, "bytes": 100}}, "diskBudget": 5000}))
            (folder / "backend.tsv").write_text(
                "epoch\tcpu_us\tmem_bytes\tinactive_file\tpeak_bytes\toom_kill\n"
                "0\t0\t1048576\t524288\t1048576\t0\n"
                "2\t1000000\t524288\t0\t1048576\t0\n")
            result = report["summary"](folder)
            self.assertFalse(result["complete"])
            self.assertEqual(result["viewers5"]["errors"], 1)
            self.assertEqual(result["viewers5"]["requests"], 3)
            self.assertEqual(result["viewers5"]["seconds"], 2)
            self.assertEqual(result["phases"]["teardown"]["requests"], 1)
            self.assertEqual(result["workingMiB"]["max"], 0.5)
            self.assertEqual(result["cpuCores"]["mean"], 0.5)


if __name__ == "__main__":
    unittest.main()
