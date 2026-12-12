import hashlib
import tempfile
import unittest
from pathlib import Path

from jarvis_core.voiceover import (
    calculate_sha256,
    verify_voiceover,
)


class VoiceoverTests(unittest.TestCase):

    def test_sha256_calculation(self):
        with tempfile.TemporaryDirectory() as temp:
            audio = Path(temp) / "voiceover.mp3"
            audio.write_bytes(b"original voiceover")

            expected = hashlib.sha256(
                b"original voiceover"
            ).hexdigest()

            self.assertEqual(calculate_sha256(audio), expected)

    def test_voiceover_verification(self):
        with tempfile.TemporaryDirectory() as temp:
            audio = Path(temp) / "voiceover.mp3"
            audio.write_bytes(b"original voiceover")

            expected = calculate_sha256(audio)

            self.assertTrue(verify_voiceover(audio, expected))
            self.assertFalse(verify_voiceover(audio, "wrong-hash"))


if __name__ == "__main__":
    unittest.main()
