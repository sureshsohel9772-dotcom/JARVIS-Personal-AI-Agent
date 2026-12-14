import tempfile
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent
from jarvis_core.project_store import ProjectStore
from jarvis_core.workflow import get_workflow


class JarvisCoreTests(unittest.TestCase):

    def test_workflow_has_nine_steps(self):
        self.assertEqual(len(get_workflow()), 9)

    def test_project_creation_and_voiceover_hash(self):
        with tempfile.TemporaryDirectory() as temp:
            audio = Path(temp) / "voiceover.mp3"
            audio.write_bytes(b"test original voiceover")

            agent = JarvisAgent(temp)
            project = agent.create_project(
                "test-project",
                "यह मेरी हिंदी वीडियो स्क्रिप्ट है।",
                str(audio),
            )

            loaded = agent.projects.load("test-project")

            self.assertEqual(loaded.script, project.script)
            self.assertEqual(loaded.voiceover_path, str(audio))
            self.assertTrue(loaded.voiceover_sha256)

    def test_project_store_rejects_path_traversal_ids(self):
        with tempfile.TemporaryDirectory() as temp:
            store = ProjectStore(temp)
            with self.assertRaises(ValueError):
                store.load("../outside")
            with self.assertRaises(ValueError):
                store.load("folder/name")


if __name__ == "__main__":
    unittest.main()
