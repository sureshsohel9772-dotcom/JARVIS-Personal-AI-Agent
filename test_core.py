import tempfile
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent
from jarvis_core.models import TaskStatus


class CoreTests(unittest.TestCase):
    def test_project_preserves_script_and_audio_hash(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            audio = base / "my_voice.wav"
            audio.write_bytes(b"original voiceover bytes")
            agent = JarvisAgent(base / "jarvis")
            result = agent.create_youtube_project(
                "Demo", "यह मेरी असली स्क्रिप्ट है।", audio
            )
            self.assertEqual(result["verification"],
                             {"script": True, "voiceover_exists": True, "voiceover_hash": True})
            self.assertEqual(result["project"]["script_text"], "यह मेरी असली स्क्रिप्ट है।")
            self.assertEqual(result["task"]["status"], TaskStatus.QUEUED.value)
            self.assertEqual(len(result["task"]["steps"]), 9)

    def test_missing_adapter_waits_instead_of_claiming_success(self):
        with tempfile.TemporaryDirectory() as tmp:
            audio = Path(tmp) / "voice.wav"
            audio.write_bytes(b"voice")
            agent = JarvisAgent(Path(tmp) / "data")
            result = agent.create_youtube_project("Demo", "Script", audio)
            task_id = result["task"]["task_id"]
            after = agent.tasks.run_next()
            self.assertEqual(after["status"], TaskStatus.WAITING_USER.value)
            self.assertEqual(after["steps"][0]["status"], "WAITING_USER")


if __name__ == "__main__":
    unittest.main()
