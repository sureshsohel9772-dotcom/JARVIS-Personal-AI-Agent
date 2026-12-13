import tempfile
import unittest

from jarvis_core.agent import JarvisAgent
from jarvis_core.script_analyzer import HindiScriptAnalyzer


class PromptEngineTests(unittest.TestCase):
    def test_builds_separate_requests_for_each_scene(self):
        scenes = HindiScriptAnalyzer().analyze(
            "सूर्य ऊर्जा देता है।\n\nपृथ्वी घूमती है।"
        )
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project(
                "prompt-test",
                "सूर्य ऊर्जा देता है।\n\nपृथ्वी घूमती है।",
            )
            package = agent.create_prompt_package(project.project_id)

            self.assertEqual(package["scene_count"], 2)
            self.assertEqual(len(package["scenes"]), 2)
            self.assertEqual(
                package["scenes"][0]["original_text"],
                scenes[0].text,
            )
            self.assertIn(
                "EXACT HINDI SCENE",
                package["scenes"][0]["image_prompt_request"],
            )
            self.assertIn(
                "4, 6 or 8 seconds",
                package["scenes"][0]["animation_prompt_request"],
            )

    def test_prompt_package_is_saved_and_reloaded(self):
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project(
                "saved-prompt",
                "पहला दृश्य। दूसरा दृश्य।",
            )
            agent.create_prompt_package(project.project_id)

            loaded = agent.projects.load(project.project_id)
            self.assertEqual(
                loaded.prompt_package["status"],
                "READY_FOR_CHATGPT",
            )
            self.assertEqual(loaded.prompt_package["scene_count"], 2)


if __name__ == "__main__":
    unittest.main()
