import tempfile
import unittest

from jarvis_core.agent import JarvisAgent
from jarvis_core.workflow import get_workflow


class JarvisCoreTests(unittest.TestCase):

    def test_workflow_has_nine_steps(self):
        self.assertEqual(len(get_workflow()), 9)

    def test_project_creation(self):
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project(
                "test-project",
                "यह मेरी हिंदी वीडियो स्क्रिप्ट है।",
                "voiceover.mp3",
            )

            loaded = agent.projects.load("test-project")

            self.assertEqual(loaded.script, project.script)
            self.assertEqual(loaded.voiceover_path, "voiceover.mp3")


if __name__ == "__main__":
    unittest.main()
