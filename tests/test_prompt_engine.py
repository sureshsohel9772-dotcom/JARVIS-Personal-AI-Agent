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
                "SCENE NUMBER: 1",
                package["scenes"][0]["image_prompt_request"],
            )
            self.assertIn(
                "ONLY the single scene below",
                package["scenes"][0]["image_prompt_request"],
            )
            image_request = package["scenes"][0]["image_prompt_request"]
            animation_request = package["scenes"][0]["animation_prompt_request"]
            self.assertIn("4, 6 or 8 seconds", animation_request)
            self.assertIn("16:9 aspect ratio, 4K", image_request)
            self.assertIn('"scene_number":1', image_request)
            self.assertIn('"duration_seconds":4', animation_request)
            self.assertIn("only an example placeholder", animation_request)
            self.assertIn("NOT a default or recommendation", animation_request)
            self.assertIn("6 for a moderately complex scene", animation_request)
            self.assertIn("8 only for a complex scene", animation_request)
            self.assertIn("Never use 5, 7 or 9 seconds", animation_request)
            self.assertIn("second-by-second", animation_request)

    def test_export_returns_only_one_scene_and_advances_after_save(self):
        script = "पहला दृश्य।\n\nदूसरा दृश्य।"
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project("one-at-a-time", script)
            agent.create_prompt_package(project.project_id)

            first_path = agent.export_chatgpt_requests(project.project_id)
            first_text = first_path.read_text(encoding="utf-8")
            self.assertIn("## Scene 1", first_text)
            self.assertNotIn("## Scene 2", first_text)
            self.assertEqual(first_path.name, "scene_0001_chatgpt.md")

            agent.save_final_prompts(
                project.project_id, 1, "पहली image prompt", "पहली animation prompt"
            )
            second_path = agent.export_chatgpt_requests(project.project_id)
            second_text = second_path.read_text(encoding="utf-8")
            self.assertIn("## Scene 2", second_text)
            self.assertNotIn("## Scene 1", second_text)
            self.assertEqual(second_path.name, "scene_0002_chatgpt.md")

            agent.save_final_prompts(
                project.project_id, 2, "दूसरी image prompt", "दूसरी animation prompt"
            )
            loaded = agent.projects.load(project.project_id)
            self.assertEqual(loaded.prompt_package["status"], "COMPLETED")
            self.assertIsNone(loaded.prompt_package["next_scene_number"])
            with self.assertRaises(ValueError):
                agent.export_chatgpt_requests(project.project_id)

    def test_recreating_package_for_same_script_preserves_saved_prompts(self):
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project("preserve-prompts", "पहला दृश्य।")
            agent.create_prompt_package(project.project_id)
            agent.save_final_prompts(
                project.project_id, 1, "Final image", "Final animation"
            )

            package = agent.create_prompt_package(project.project_id)

            self.assertTrue(package["scenes"][0]["final_prompts_saved"])
            self.assertEqual(package["scenes"][0]["image_prompt"], "Final image")

    def test_script_change_invalidates_old_prompt_package(self):
        with tempfile.TemporaryDirectory() as temp:
            agent = JarvisAgent(temp)
            project = agent.create_project("changed-script", "पुराना दृश्य।")
            agent.create_prompt_package(project.project_id)
            agent.save_final_prompts(
                project.project_id, 1, "Old image", "Old animation"
            )

            changed = agent.projects.load(project.project_id)
            changed.script = "नया दृश्य।"
            agent.projects.save(changed)
            agent.analyze_project_script(project.project_id)

            refreshed = agent.projects.load(project.project_id)
            self.assertIsNone(refreshed.prompt_package)
            package = agent.create_prompt_package(project.project_id)
            self.assertEqual(package["scenes"][0]["original_text"], "नया दृश्य।")
            self.assertFalse(package["scenes"][0]["final_prompts_saved"])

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
            self.assertEqual(loaded.prompt_package["version"], 2)


if __name__ == "__main__":
    unittest.main()
