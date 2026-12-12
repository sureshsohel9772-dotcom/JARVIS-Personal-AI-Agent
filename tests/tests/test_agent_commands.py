
import tempfile
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent


class TestAgentCommands(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.agent = JarvisAgent(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def test_help_command(self):
        result = self.agent.handle_command("मदद")
        self.assertTrue(result["ok"])

    def test_pause_command(self):
        result = self.agent.handle_command("काम रोक दो")
        self.assertTrue(result["ok"])
        self.assertTrue(self.agent.tasks._paused)

    def test_resume_command(self):
        self.agent.pause()
        result = self.agent.handle_command("काम फिर शुरू करो")
        self.assertTrue(result["ok"])
        self.assertFalse(self.agent.tasks._paused)

    def test_status_command(self):
        result = self.agent.handle_command("स्थिति")
        self.assertTrue(result["ok"])
        self.assertIn("tasks", result)

    def test_create_project_command(self):
        audio = Path(self.temp.name) / "voiceover.mp3"
        audio.write_bytes(b"original voiceover")

        result = self.agent.handle_command(
            "नया प्रोजेक्ट project demo1",
            script="यह मेरी हिंदी स्क्रिप्ट है।",
            voiceover_path=str(audio),
        )

        self.assertTrue(result["ok"])
        self.assertEqual(result["project_id"], "demo1")

    def test_start_workflow_command(self):
        audio = Path(self.temp.name) / "voiceover.mp3"
        audio.write_bytes(b"original voiceover")

        self.agent.create_project(
            "demo1",
            "मेरी वीडियो स्क्रिप्ट",
            str(audio),
        )

        result = self.agent.handle_command(
            "यूट्यूब वीडियो project demo1"
        )

        self.assertTrue(result["ok"])
        self.assertIn("task_id", result)

    def test_cancel_without_task_id(self):
        result = self.agent.handle_command("काम रद्द करो")
        self.assertFalse(result["ok"])


if __name__ == "__main__":
    unittest.main()
  
