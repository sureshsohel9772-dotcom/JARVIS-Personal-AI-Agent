import json
import tempfile
import unittest
from pathlib import Path

from jarvis_core.agent import JarvisAgent
from jarvis_core.planner import CommandPlanner


class TestPromptImport(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.agent = JarvisAgent(self.root)
        self.agent.create_project(
            "demo1",
            "पहला दृश्य।\n\nदूसरा दृश्य।",
        )
        self.agent.create_prompt_package("demo1")

    def tearDown(self):
        self.temp.cleanup()

    def make_json(self, data):
        path = self.root / "final_prompts.json"
        path.write_text(
            json.dumps(data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        return path

    def test_import_saves_final_prompts(self):
        path = self.make_json({
            "project_id": "demo1",
            "scenes": [{
                "scene_number": 1,
                "image_prompt": "Final image",
                "animation_prompt": "Final animation",
            }],
        })

        result = self.agent.import_final_prompts("demo1", path)
        self.assertEqual(result["imported_scene_count"], 1)

        saved = self.agent.projects.load("demo1")
        scene = saved.prompt_package["scenes"][0]
        self.assertEqual(scene["image_prompt"], "Final image")
        self.assertEqual(scene["animation_prompt"], "Final animation")
        self.assertTrue(scene["final_prompts_saved"])

    def test_command_handler_imports_one_scene_json(self):
        path = self.make_json({
            "project_id": "demo1",
            "scenes": [{
                "scene_number": 1,
                "image_prompt": "Image from command",
                "animation_prompt": "Animation from command",
            }],
        })
        result = self.agent.handle_command(
            "import prompts project demo1",
            json_file=path,
        )
        self.assertTrue(result["ok"])
        self.assertEqual(result["imported_scene_count"], 1)
        self.assertEqual(result["scene_number"], 1)

    def test_wrong_project_is_rejected(self):
        path = self.make_json({
            "project_id": "other",
            "scenes": [{
                "scene_number": 1,
                "image_prompt": "Image",
                "animation_prompt": "Animation",
            }],
        })
        with self.assertRaises(ValueError):
            self.agent.import_final_prompts("demo1", path)

    def test_invalid_scene_does_not_partially_update(self):
        path = self.make_json({
            "project_id": "demo1",
            "scenes": [
                {
                    "scene_number": 1,
                    "image_prompt": "Image",
                    "animation_prompt": "Animation",
                },
                {
                    "scene_number": 999,
                    "image_prompt": "Bad",
                    "animation_prompt": "Bad",
                },
            ],
        })
        with self.assertRaises(ValueError):
            self.agent.import_final_prompts("demo1", path)

        saved = self.agent.projects.load("demo1")
        self.assertNotIn(
            "image_prompt", saved.prompt_package["scenes"][0]
        )

    def test_planner_detects_import_command(self):
        plan = CommandPlanner().plan("import prompts project demo1")
        self.assertEqual(plan.intent, "import_final_prompts")
        self.assertEqual(plan.entities["project_id"], "demo1")


if __name__ == "__main__":
    unittest.main()
