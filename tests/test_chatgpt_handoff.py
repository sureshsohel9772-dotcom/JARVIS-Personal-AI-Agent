import tempfile
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent


class TestChatGPTHandoff(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.agent = JarvisAgent(self.temp.name)
        self.agent.create_project(
            "demo1",
            "पहला दृश्य।\n\nदूसरा दृश्य।",
        )
        self.agent.create_prompt_package("demo1")

    def tearDown(self):
        self.temp.cleanup()

    def test_export_creates_a_single_scene_chatgpt_markdown_file(self):
        result = self.agent.handle_command(
            "export prompts project demo1"
        )
        self.assertTrue(result["ok"])
        path = Path(result["export_path"])
        self.assertTrue(path.is_file())
        self.assertEqual(path.name, "scene_0001_chatgpt.md")

        content = path.read_text(encoding="utf-8")
        self.assertIn("Scene 1", content)
        self.assertNotIn("Scene 2", content)
        self.assertIn("पहला दृश्य।", content)
        self.assertNotIn("दूसरा दृश्य।", content)

    def test_next_export_is_not_available_until_current_scene_is_saved(self):
        first_path = self.agent.export_chatgpt_requests("demo1")
        self.assertTrue(first_path.is_file())
        with self.assertRaises(ValueError):
            self.agent.export_chatgpt_requests("demo1", scene_number=2)

        self.agent.save_final_prompts(
            "demo1", 1, "Final image prompt 1", "Final animation prompt 1"
        )
        second_path = self.agent.export_chatgpt_requests("demo1")
        self.assertEqual(second_path.name, "scene_0002_chatgpt.md")

    def test_final_prompts_are_saved_to_project(self):
        self.agent.save_final_prompts(
            "demo1",
            1,
            "Final image prompt",
            "Final animation prompt",
        )

        saved = self.agent.projects.load("demo1")
        scene = saved.prompt_package["scenes"][0]
        self.assertEqual(scene["image_prompt"], "Final image prompt")
        self.assertEqual(
            scene["animation_prompt"], "Final animation prompt"
        )
        self.assertTrue(scene["final_prompts_saved"])
        self.assertEqual(saved.prompt_package["status"], "IN_PROGRESS")

    def test_unknown_scene_number_is_rejected(self):
        with self.assertRaises(ValueError):
            self.agent.save_final_prompts(
                "demo1", 999, "Image", "Animation"
            )


if __name__ == "__main__":
    unittest.main()
