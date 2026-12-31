from pathlib import Path
from tempfile import TemporaryDirectory
import os
import unittest
from unittest.mock import patch

import importer

class IntegrityCleanupTest(unittest.TestCase):
    def test_only_unreserved_protocol_partials_are_removed(self):
        with TemporaryDirectory() as tmp:
            root=Path(tmp)
            old=root/".0123456789abcdef0123456789abcdef.part"
            reserved=root/".abcdef0123456789abcdef0123456789.part"
            unknown=root/"original.mp4.tmp"
            for path in (old,reserved,unknown):
                path.write_bytes(b"synthetic")
                os.utime(path,(1,1))
            (root/(reserved.name+".reserve-32")).touch()
            with patch.object(importer,"VIDEO_DIR",root):
                self.assertEqual(importer.cleanup_temporary_files(),1)
            self.assertFalse(old.exists())
            self.assertTrue(reserved.exists())
            self.assertTrue(unknown.exists())

if __name__=="__main__":
    unittest.main()
